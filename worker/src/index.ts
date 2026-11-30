/**
 * Receives uploads from the UsageTracker app and stores them in D1.
 *
 * POST /ingest  (Authorization: Bearer <INGEST_TOKEN>, body: JSON, optionally gzip-encoded)
 *
 * The phone sends every row for days >= from_day. Those days are replaced wholesale, so rows
 * that disappeared on the phone (e.g. a merged screen session) disappear here too, and sending
 * the same upload twice changes nothing. from_day must be a real day (never a wildcard), so an
 * upload can only replace days the phone still holds.
 */

export interface Env {
  DB: D1Database;
  INGEST_TOKEN: string;
}

interface Payload {
  device_id: string;
  from_day: string;
  app_usage: { day: string; pkg: string; label: string; fg_ms: number; launches: number; last_used: number }[];
  screen_sessions: { day: string; start: number; end: number }[];
  unlocks: { day: string; count: number }[];
  battery_samples: {
    ts: number; level: number; charging: boolean; plug: number; temp_c: number;
    voltage_mv: number; current_ua: number | null; charge_uah: number | null;
  }[];
  app_battery: { day: string; pkg: string; source: string; amount: number; unit: string }[];
}

const MAX_BODY = 20 * 1024 * 1024;
const CHUNK = 400;

export default {
  async fetch(req: Request, env: Env): Promise<Response> {
    const url = new URL(req.url);
    if (url.pathname !== "/ingest") return new Response("Not found", { status: 404 });
    if (req.method !== "POST") return new Response("Method not allowed", { status: 405 });
    if (!env.INGEST_TOKEN || !timingSafeEqual(req.headers.get("Authorization") ?? "", `Bearer ${env.INGEST_TOKEN}`)) {
      return new Response("Unauthorized", { status: 401 });
    }

    let p: Payload;
    try {
      p = await readJson(req);
    } catch (e) {
      return new Response(`Bad body: ${(e as Error).message}`, { status: 400 });
    }
    const problem = validate(p);
    if (problem) return new Response(problem, { status: 400 });

    const d = p.device_id;
    const day = p.from_day;
    const stmts: D1PreparedStatement[] = [
      env.DB.prepare("DELETE FROM app_usage WHERE device_id = ? AND day >= ?").bind(d, day),
      env.DB.prepare("DELETE FROM screen_session WHERE device_id = ? AND day >= ?").bind(d, day),
      env.DB.prepare("DELETE FROM unlocks WHERE device_id = ? AND day >= ?").bind(d, day),
      env.DB.prepare("DELETE FROM app_battery WHERE device_id = ? AND day >= ?").bind(d, day),
    ];
    const usage = env.DB.prepare(
      "INSERT OR REPLACE INTO app_usage (device_id, day, pkg, label, fg_ms, launches, last_used) VALUES (?, ?, ?, ?, ?, ?, ?)",
    );
    for (const r of p.app_usage) stmts.push(usage.bind(d, r.day, r.pkg, r.label, r.fg_ms, r.launches, r.last_used));
    const session = env.DB.prepare('INSERT OR REPLACE INTO screen_session (device_id, day, start, "end") VALUES (?, ?, ?, ?)');
    for (const r of p.screen_sessions) stmts.push(session.bind(d, r.day, r.start, r.end));
    const unlock = env.DB.prepare("INSERT OR REPLACE INTO unlocks (device_id, day, count) VALUES (?, ?, ?)");
    for (const r of p.unlocks) stmts.push(unlock.bind(d, r.day, r.count));
    const sample = env.DB.prepare(
      "INSERT OR REPLACE INTO battery_sample (device_id, ts, level, charging, plug, temp_c, voltage_mv, current_ua, charge_uah) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
    );
    for (const r of p.battery_samples) {
      stmts.push(sample.bind(d, r.ts, r.level, r.charging ? 1 : 0, r.plug, r.temp_c, r.voltage_mv, r.current_ua, r.charge_uah));
    }
    const battery = env.DB.prepare(
      "INSERT OR REPLACE INTO app_battery (device_id, day, pkg, source, amount, unit) VALUES (?, ?, ?, ?, ?, ?)",
    );
    for (const r of p.app_battery) stmts.push(battery.bind(d, r.day, r.pkg, r.source, r.amount, r.unit));

    // Each batch is a transaction. The deletes go in the first one; if a later batch fails the
    // phone keeps its checkpoint and resends the same days, which repairs the gap.
    for (let i = 0; i < stmts.length; i += CHUNK) await env.DB.batch(stmts.slice(i, i + CHUNK));

    return Response.json({
      ok: true,
      rows: stmts.length - 4,
    });
  },
} satisfies ExportedHandler<Env>;

async function readJson(req: Request): Promise<Payload> {
  let stream = req.body;
  if (!stream) throw new Error("empty");
  if ((req.headers.get("Content-Encoding") ?? "").toLowerCase() === "gzip") {
    stream = stream.pipeThrough(new DecompressionStream("gzip"));
  }
  const reader = stream.getReader();
  const chunks: Uint8Array[] = [];
  let size = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    size += value.byteLength;
    if (size > MAX_BODY) throw new Error("too large");
    chunks.push(value);
  }
  const all = new Uint8Array(size);
  let at = 0;
  for (const c of chunks) { all.set(c, at); at += c.byteLength; }
  return JSON.parse(new TextDecoder().decode(all));
}

function validate(p: Payload): string | null {
  if (typeof p !== "object" || p === null) return "body must be an object";
  if (typeof p.device_id !== "string" || !/^[0-9a-f-]{36}$/.test(p.device_id)) return "bad device_id";
  if (typeof p.from_day !== "string" || !/^\d{4}-\d{2}-\d{2}$/.test(p.from_day)) return "bad from_day";
  for (const k of ["app_usage", "screen_sessions", "unlocks", "battery_samples", "app_battery"] as const) {
    if (!Array.isArray(p[k])) return `${k} must be an array`;
  }
  const dayOk = (d: unknown) => typeof d === "string" && /^\d{4}-\d{2}-\d{2}$/.test(d) && d >= p.from_day;
  if (![...p.app_usage, ...p.screen_sessions, ...p.unlocks, ...p.app_battery].every((r) => dayOk(r.day))) {
    return "row with a bad day, or a day before from_day";
  }
  if (!p.battery_samples.every((s) => Number.isFinite(s.ts) && Number.isFinite(s.level))) return "bad battery sample";
  return null;
}

function timingSafeEqual(a: string, b: string): boolean {
  const ea = new TextEncoder().encode(a);
  const eb = new TextEncoder().encode(b);
  if (ea.byteLength !== eb.byteLength) return false;
  return crypto.subtle.timingSafeEqual(ea, eb);
}
