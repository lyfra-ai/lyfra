import type { Db } from "./db.ts";

/** Columns accepted per table; anything else in the payload is ignored. */
export const TABLES: Record<string, { cols: string[]; key: string[]; newerWins?: boolean }> = {
  health_daily: { cols: ["local_date", "steps", "active_min", "calories", "resting_hr", "hr_min", "hr_max", "hrv_ms", "spo2_avg", "weight_kg", "source"], key: ["local_date"] },
  sleep_session: { cols: ["id", "start", "end", "local_date", "duration_min", "deep_min", "light_min", "rem_min", "awake_min", "efficiency", "source"], key: ["id"] },
  heart_hourly: { cols: ["hour_start", "local_date", "min", "avg", "max"], key: ["hour_start"] },
  exercise_session: { cols: ["id", "type", "title", "start", "end", "local_date", "calories", "avg_hr", "source"], key: ["id"] },
  txn: { cols: ["source_ref", "ts", "local_date", "amount_paise", "direction", "merchant_norm", "vpa", "category", "account_last4", "channel", "balance_paise", "source", "bank", "near", "near_min"], key: ["source_ref"] },
  calendar_event: { cols: ["id", "start", "end", "local_date", "title", "all_day", "attendee_count", "location", "busy", "calendar_name", "self_status"], key: ["id"] },
  app_usage_hourly: { cols: ["hour_start", "package", "app_label", "local_date", "fg_seconds", "launches"], key: ["hour_start", "package"] },
  screen_session: { cols: ["start", "end", "local_date", "unlocks"], key: ["start"] },
  notification_event: { cols: ["id", "ts", "local_date", "package", "app_label", "title", "text", "category", "parsed_type", "parsed_json"], key: ["id"] },
  place: { cols: ["name_norm", "type", "first_seen", "last_seen", "visit_count", "source"], key: ["name_norm", "type"] },
  insight: { cols: ["id", "ts", "local_date", "rule_id", "title", "body", "data_json", "user_action"], key: ["id"] },
  call_daily: { cols: ["local_date", "incoming", "outgoing", "missed", "total_min", "rejected", "blocked"], key: ["local_date"] },
  app_self_cost: { cols: ["date", "cpu_ms", "wakeups", "events", "net_bytes", "est_battery_pct"], key: ["date"] },
  collector_state: { cols: ["collector", "last_run", "last_success", "last_error", "rows_last_run"], key: ["collector"] },
  battery_status: { cols: ["id", "ts", "level", "plugged", "forecast", "empty_at", "at15", "screen_on_rate", "screen_off_rate"], key: ["id"] },
  location_daily: { cols: ["local_date", "home_min", "office_min", "elsewhere_min", "unknown_min", "km", "places_visited", "office_day"], key: ["local_date"] },
  trip: { cols: ["start", "end", "local_date", "source", "km"], key: ["start"] },
  place_stay: { cols: ["start", "end", "local_date", "label", "area"], key: ["start"] },
  phone_daily: { cols: ["local_date", "mobile_mb", "wifi_mb", "photos", "media_min", "headphone_min", "alarm_at", "bedtime_mode_at"], key: ["local_date"] },
  goal: { cols: ["id", "metric", "category", "target", "active", "updated_at", "source"], key: ["id"], newerWins: true },
  subscription: { cols: ["merchant", "amount_paise", "category", "last_paid", "next_due", "months"], key: ["merchant"] },
  recovery_daily: { cols: ["local_date", "score", "hrv_ms", "hrv_base", "resting_hr", "rhr_base", "sleep_min", "need_min", "debt_7d_min", "bedtime_target"], key: ["local_date"] },
  mood_daily: { cols: ["local_date", "mood", "ts"], key: ["local_date"] },
  weather_daily: { cols: ["local_date", "t_max", "t_min", "precip_mm", "code"], key: ["local_date"] },
  rhythm_night: { cols: ["local_date", "sleep_start", "sleep_end", "last_use", "first_pickup", "plug_in"], key: ["local_date"] },
};

export interface IngestTable {
  name: string;
  rows: Record<string, unknown>[];
  /** Delete rows where `column >= from` before inserting, so deletions on the phone propagate. */
  replace?: { column: string; from: number | string };
  /** Rows removed on the phone, by primary key (change-only sync). */
  deletes?: Record<string, unknown>[];
}
export interface IngestPayload { device?: string; sent_at?: number; tables: IngestTable[] }

const q = (c: string) => `"${c}"`;

export async function ingest(db: Db, payload: IngestPayload, bytes = 0): Promise<{ rows: number; tables: Record<string, number> }> {
  const statements: { sql: string; params: unknown[] }[] = [];
  const counts: Record<string, number> = {};
  for (const t of payload.tables ?? []) {
    const spec = TABLES[t.name];
    if (!spec) continue;
    if (t.replace && spec.cols.includes(t.replace.column)) {
      statements.push({ sql: `DELETE FROM ${t.name} WHERE ${q(t.replace.column)} >= ?`, params: [t.replace.from] });
    }
    for (const key of t.deletes ?? []) {
      if (!spec.key.every((k) => key[k] !== undefined && key[k] !== null)) continue;
      statements.push({ sql: `DELETE FROM ${t.name} WHERE ${spec.key.map((k) => `${q(k)} = ?`).join(" AND ")}`, params: spec.key.map((k) => key[k]) });
    }
    for (const row of t.rows ?? []) {
      const cols = spec.cols.filter((c) => c in row);
      if (!spec.key.every((k) => row[k] !== undefined && row[k] !== null)) continue;
      statements.push({
        // newerWins: Claude may have edited the same row since the phone last pulled; keep the newest.
        sql: spec.newerWins && cols.includes("updated_at")
          ? `INSERT INTO ${t.name} (${cols.map(q).join(",")}) VALUES (${cols.map(() => "?").join(",")}) ON CONFLICT(${spec.key.map(q).join(",")}) DO UPDATE SET ${cols.map((c) => `${q(c)} = excluded.${q(c)}`).join(", ")} WHERE excluded.updated_at > ${t.name}.updated_at`
          : `INSERT OR REPLACE INTO ${t.name} (${cols.map(q).join(",")}) VALUES (${cols.map(() => "?").join(",")})`,
        params: cols.map((c) => (typeof row[c] === "boolean" ? (row[c] ? 1 : 0) : row[c] ?? null)),
      });
    }
    counts[t.name] = (counts[t.name] ?? 0) + (t.rows?.length ?? 0);
  }
  const rows = Object.values(counts).reduce((a, b) => a + b, 0);
  // One sync_log row per day (not per sync) to save writes.
  statements.push({ sql: "DELETE FROM sync_log WHERE ts < ?", params: [Date.now() - 2 * 86_400_000] });
  statements.push({ sql: "INSERT OR REPLACE INTO sync_log (ts, device, rows, bytes) VALUES (?, ?, ?, ?)", params: [Date.now(), payload.device ?? "phone", rows, bytes] });
  await db.batch(statements);
  return { rows, tables: counts };
}

/** 180 days of detail on the relay; daily summaries (health_daily, call_daily, insight) are kept. */
export async function retention(db: Db, now = Date.now()) {
  const cutoff = now - 180 * 86_400_000;
  await db.batch([
    { sql: "DELETE FROM notification_event WHERE ts < ?", params: [cutoff] },
    { sql: "DELETE FROM app_usage_hourly WHERE hour_start < ?", params: [cutoff] },
    { sql: "DELETE FROM heart_hourly WHERE hour_start < ?", params: [cutoff] },
    { sql: "DELETE FROM screen_session WHERE start < ?", params: [cutoff] },
    { sql: "DELETE FROM sync_log WHERE ts < ?", params: [cutoff] },
  ]);
}

export async function wipe(db: Db) {
  await db.batch([...Object.keys(TABLES), "sync_log", "note"].map((t) => ({ sql: `DELETE FROM ${t}`, params: [] })));
}

/**
 * Tables added after the first deploy (migration 0007), created if missing. Runs from the cron just
 * after D1's daily write limit resets, so a deploy on a day the limit was hit still finishes itself.
 */
const SCHEMA_0007 = [
  "CREATE TABLE IF NOT EXISTS goal (id TEXT PRIMARY KEY, metric TEXT NOT NULL, category TEXT, target REAL NOT NULL, active INTEGER NOT NULL DEFAULT 1, updated_at INTEGER NOT NULL, source TEXT)",
  "CREATE TABLE IF NOT EXISTS note (id TEXT PRIMARY KEY, ts INTEGER NOT NULL, local_date TEXT NOT NULL, text TEXT NOT NULL, tags TEXT, deleted INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL)",
  "CREATE INDEX IF NOT EXISTS note_date ON note(local_date)",
  "CREATE TABLE IF NOT EXISTS subscription (merchant TEXT PRIMARY KEY, amount_paise INTEGER NOT NULL, category TEXT, last_paid TEXT, next_due TEXT, months INTEGER)",
  "CREATE TABLE IF NOT EXISTS spend_label (id TEXT PRIMARY KEY, match TEXT NOT NULL, label TEXT NOT NULL, active INTEGER NOT NULL DEFAULT 1, updated_at INTEGER NOT NULL)",
  "CREATE TABLE IF NOT EXISTS workout_log (id TEXT PRIMARY KEY, ts INTEGER NOT NULL, local_date TEXT NOT NULL, title TEXT NOT NULL, exercises_json TEXT NOT NULL, felt INTEGER, felt_text TEXT, duration_min INTEGER, notes TEXT, deleted INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL)",
  "CREATE INDEX IF NOT EXISTS workout_log_date ON workout_log(local_date)",
  "CREATE TABLE IF NOT EXISTS manual_spend (id TEXT PRIMARY KEY, ts INTEGER NOT NULL, local_date TEXT NOT NULL, amount_paise INTEGER NOT NULL, merchant TEXT, category TEXT NOT NULL, note TEXT, deleted INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL)",
  "CREATE TABLE IF NOT EXISTS txn_edit (id TEXT PRIMARY KEY, local_date TEXT NOT NULL, amount_paise INTEGER NOT NULL, match TEXT, category TEXT, exclude INTEGER NOT NULL DEFAULT 0, note TEXT, deleted INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL)",
  "CREATE TABLE IF NOT EXISTS body_log (id TEXT PRIMARY KEY, ts INTEGER NOT NULL, local_date TEXT NOT NULL, weight_kg REAL, body_fat_pct REAL, waist_cm REAL, chest_cm REAL, arm_cm REAL, hip_cm REAL, thigh_cm REAL, note TEXT, deleted INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL)",
];

const SCHEMA_0008 = [
  "ALTER TABLE intake ADD COLUMN fiber_g REAL",
  "ALTER TABLE intake ADD COLUMN sodium_mg REAL",
  "ALTER TABLE intake ADD COLUMN micros_json TEXT",
  "CREATE TABLE IF NOT EXISTS reminder (id TEXT PRIMARY KEY, title TEXT NOT NULL, body TEXT, time TEXT NOT NULL, every_min INTEGER, end_time TEXT, days TEXT, date TEXT, skip_if TEXT, active INTEGER NOT NULL DEFAULT 1, created_by TEXT, updated_at INTEGER NOT NULL)",
  "CREATE TABLE IF NOT EXISTS recovery_daily (local_date TEXT PRIMARY KEY, score INTEGER, hrv_ms REAL, hrv_base REAL, resting_hr REAL, rhr_base REAL, sleep_min INTEGER, need_min INTEGER, debt_7d_min INTEGER, bedtime_target TEXT)",
];

export async function ensureSchema(d1: D1Database) {
  for (const s of [...SCHEMA_0007, ...SCHEMA_0008]) {
    try { await d1.prepare(s).run(); } catch { /* already there (ALTER on an existing column) */ }
  }
}
