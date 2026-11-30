-- D1 schema for UsageTracker. Every table is keyed by device so several phones can share one database.
-- Days are local dates (yyyy-MM-dd) on the phone; times are epoch milliseconds.

CREATE TABLE IF NOT EXISTS app_usage (
  device_id TEXT NOT NULL,
  day TEXT NOT NULL,
  pkg TEXT NOT NULL,
  label TEXT,
  fg_ms INTEGER NOT NULL,
  launches INTEGER NOT NULL,
  last_used INTEGER,
  PRIMARY KEY (device_id, day, pkg)
);

CREATE TABLE IF NOT EXISTS screen_session (
  device_id TEXT NOT NULL,
  day TEXT NOT NULL,
  start INTEGER NOT NULL,
  "end" INTEGER NOT NULL,
  PRIMARY KEY (device_id, day, start)
);

CREATE TABLE IF NOT EXISTS unlocks (
  device_id TEXT NOT NULL,
  day TEXT NOT NULL,
  count INTEGER NOT NULL,
  PRIMARY KEY (device_id, day)
);

CREATE TABLE IF NOT EXISTS battery_sample (
  device_id TEXT NOT NULL,
  ts INTEGER NOT NULL,
  level REAL NOT NULL,
  charging INTEGER NOT NULL,
  plug INTEGER,
  temp_c REAL,
  voltage_mv INTEGER,
  current_ua INTEGER,
  charge_uah INTEGER,
  PRIMARY KEY (device_id, ts)
);

-- unit is 'pct' (estimate, battery percentage points) or 'mah' (system figure since last full charge).
CREATE TABLE IF NOT EXISTS app_battery (
  device_id TEXT NOT NULL,
  day TEXT NOT NULL,
  pkg TEXT NOT NULL,
  source TEXT NOT NULL,
  amount REAL NOT NULL,
  unit TEXT NOT NULL,
  PRIMARY KEY (device_id, day, pkg, source)
);
