-- Lyfra relay schema: a compact mirror of the phone's tables (aggregates and parsed events only).
CREATE TABLE IF NOT EXISTS health_daily (local_date TEXT PRIMARY KEY, steps INTEGER, active_min INTEGER, calories REAL, resting_hr REAL, hr_min INTEGER, hr_max INTEGER, hrv_ms REAL, spo2_avg REAL, weight_kg REAL, source TEXT);
CREATE TABLE IF NOT EXISTS sleep_session (id TEXT PRIMARY KEY, start INTEGER, "end" INTEGER, local_date TEXT, duration_min INTEGER, deep_min INTEGER, light_min INTEGER, rem_min INTEGER, awake_min INTEGER, efficiency REAL, source TEXT);
CREATE INDEX IF NOT EXISTS sleep_date ON sleep_session(local_date);
CREATE TABLE IF NOT EXISTS heart_hourly (hour_start INTEGER PRIMARY KEY, local_date TEXT, min INTEGER, avg INTEGER, max INTEGER);
CREATE TABLE IF NOT EXISTS exercise_session (id TEXT PRIMARY KEY, type TEXT, title TEXT, start INTEGER, "end" INTEGER, local_date TEXT, calories REAL, avg_hr INTEGER, source TEXT);
CREATE TABLE IF NOT EXISTS txn (source_ref TEXT PRIMARY KEY, ts INTEGER, local_date TEXT, amount_paise INTEGER, direction TEXT, merchant_norm TEXT, vpa TEXT, category TEXT, account_last4 TEXT, channel TEXT, balance_paise INTEGER, source TEXT, bank TEXT);
CREATE INDEX IF NOT EXISTS txn_ts ON txn(ts);
CREATE TABLE IF NOT EXISTS calendar_event (id TEXT PRIMARY KEY, start INTEGER, "end" INTEGER, local_date TEXT, title TEXT, all_day INTEGER, attendee_count INTEGER, location TEXT, busy INTEGER, calendar_name TEXT, self_status TEXT);
CREATE INDEX IF NOT EXISTS cal_start ON calendar_event(start);
CREATE TABLE IF NOT EXISTS app_usage_hourly (hour_start INTEGER, package TEXT, app_label TEXT, local_date TEXT, fg_seconds INTEGER, launches INTEGER, PRIMARY KEY (hour_start, package));
CREATE INDEX IF NOT EXISTS usage_date ON app_usage_hourly(local_date);
CREATE TABLE IF NOT EXISTS screen_session (start INTEGER PRIMARY KEY, "end" INTEGER, local_date TEXT, unlocks INTEGER);
CREATE TABLE IF NOT EXISTS notification_event (id INTEGER PRIMARY KEY, ts INTEGER, local_date TEXT, package TEXT, app_label TEXT, title TEXT, text TEXT, category TEXT, parsed_type TEXT, parsed_json TEXT);
CREATE INDEX IF NOT EXISTS notif_ts ON notification_event(ts);
CREATE TABLE IF NOT EXISTS place (name_norm TEXT, type TEXT, first_seen INTEGER, last_seen INTEGER, visit_count INTEGER, source TEXT, PRIMARY KEY (name_norm, type));
CREATE TABLE IF NOT EXISTS insight (id INTEGER PRIMARY KEY, ts INTEGER, local_date TEXT, rule_id TEXT, title TEXT, body TEXT, data_json TEXT, user_action TEXT);
CREATE TABLE IF NOT EXISTS call_daily (local_date TEXT PRIMARY KEY, incoming INTEGER, outgoing INTEGER, missed INTEGER, total_min INTEGER);
CREATE TABLE IF NOT EXISTS app_self_cost (date TEXT PRIMARY KEY, cpu_ms INTEGER, wakeups INTEGER, events INTEGER, net_bytes INTEGER, est_battery_pct REAL);
CREATE TABLE IF NOT EXISTS collector_state (collector TEXT PRIMARY KEY, last_run INTEGER, last_success INTEGER, last_error TEXT, rows_last_run INTEGER);
-- One row: current phone battery + forecast, computed on the phone.
CREATE TABLE IF NOT EXISTS battery_status (id INTEGER PRIMARY KEY CHECK (id = 1), ts INTEGER, level INTEGER, plugged TEXT, forecast TEXT, empty_at INTEGER, at15 INTEGER, screen_on_rate REAL, screen_off_rate REAL);
-- Per-night rhythm learned on the phone (Fitbit sleep, last phone use, night charging).
CREATE TABLE IF NOT EXISTS rhythm_night (local_date TEXT PRIMARY KEY, sleep_start INTEGER, sleep_end INTEGER, last_use INTEGER, first_pickup INTEGER, plug_in INTEGER);
CREATE TABLE IF NOT EXISTS sync_log (ts INTEGER PRIMARY KEY, device TEXT, rows INTEGER, bytes INTEGER);
