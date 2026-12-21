# Usage Tracker

An Android app that records screen time, app usage, unlocks and battery behaviour with very little battery cost, shows it as charts, and uploads it to Cloudflare D1 while the phone charges.

## How it stays light on battery

- **No background service and no live tracking.** Android already keeps a history of app and screen events. The app reads that history after the fact through `UsageStatsManager`.
- **One battery reading every 30 minutes or so.** An alarm that can fire in Doze reads the state the system already holds. It wakes the phone for a moment each time.
- **One small recurring job.** WorkManager also takes a reading about every 30 minutes, later in Doze. Every 3 hours that job also rebuilds the usage tables. The job uses no network.
- **Uploads only while charging and online.** One gzipped POST is sent at most every 6 hours. "Sync now" in Settings uploads immediately without waiting for a charger.

## What it records

| Data | Source |
|---|---|
| Foreground time and opens per app, per day | Usage events (activity resumed/paused) |
| Screen-on sessions, hourly screen time | Usage events (screen interactive/non-interactive) |
| Unlocks per day | Usage events (keyguard hidden) |
| Battery level, charging, plug type, temperature, voltage, current, charge counter | Cached battery state and `BatteryManager` |
| Battery used per app | Estimate, plus system figures where available (see below) |

**Battery per app.** Ordinary apps can't read Android's own per-app battery figures, so the app estimates them:
- Each drop in battery level while unplugged is split between screen-on and screen-off time. A screen-off minute counts as 0.25 of a screen-on minute.
- The screen-on share is divided among apps by their foreground time.
- The screen-off share is shown as "Screen off / background".

If you grant `BATTERY_STATS` over adb, the app also tries to read the system's real per-app figures (mAh since the last full charge). These come from hidden platform APIs, so some Android versions refuse them even with the grant; the estimate is used then.

## Setup on the phone

1. Build and install: `./gradlew installDebug`.
2. Open the app and tap **Allow**, then turn on **Usage access** for Usage Tracker.
3. Optional, for the system battery figures: `adb shell pm grant com.chris.usagetracker android.permission.BATTERY_STATS`.
4. Before building, add `ingest.url=<Worker URL>` and `ingest.token=<INGEST_TOKEN>` to `local.properties` (not committed). They are compiled into the app; Settings only shows the target and a Sync now button.

The charts fill in as data builds up. Battery charts need a few readings, which means an hour or two of normal use.

## Cloudflare Worker + D1 (`worker/`)

```sh
cd worker
npm install
npx wrangler d1 create usage           # copy the database_id into wrangler.toml
npm run schema:remote                  # create the tables
npx wrangler secret put INGEST_TOKEN   # any long random string; enter the same in the app
npm run deploy                         # prints the Worker URL for the app
```

The phone holds only the Worker URL and token, never D1 credentials.

`POST /ingest` takes the upload and works like this:
- It replaces every row for days on or after the upload's `from_day`, so repeating an upload is harmless.
- It adds new battery samples.
- Every table is keyed by `device_id`, so several phones can share one database.

Example query:

```sh
npx wrangler d1 execute usage --remote --command \
  "SELECT day, label, fg_ms/60000 AS minutes FROM app_usage ORDER BY day DESC, fg_ms DESC LIMIT 20"
```

Local testing:
1. Run `npm run schema:local`.
2. Run `npx wrangler dev --var INGEST_TOKEN:test`.
3. Point the app at the dev URL. On an emulator, that's `http://10.0.2.2:8787` (cleartext HTTP needs a debug network config) or a `wrangler dev --remote` URL.

## Look and feel

- Light and dark themes, picked under **Settings › Theme** (until then the app follows the system).
- Colours are semantic and keep their meaning in both themes: orange is screen on, green is battery, red is temperature and errors, and each of the period's top five apps keeps one colour on every screen. The palettes are in `ui/Theme.kt`.
- Fonts: Inter Tight for text and figures, JetBrains Mono for captions and numbers, bundled in `res/font/` under the SIL Open Font License (`docs/fonts/`).

## Development

- `./gradlew assembleDebug testDebugUnitTest lintDebug`
- Event-to-timeline logic and the battery estimate: `app/src/main/java/com/chris/usagetracker/collect/`, tests in `app/src/test/`.
- Force the background jobs: `adb shell cmd jobscheduler run -f com.chris.usagetracker <job id>` (job ids: `adb shell dumpsys jobscheduler | grep usagetracker`).
- Simulate unplugging to test the charging-only upload: `adb shell dumpsys battery unplug`, then `adb shell dumpsys battery reset`.
