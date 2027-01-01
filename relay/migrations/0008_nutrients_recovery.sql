-- Fiber, sodium and vitamins/minerals on food entries; daily recovery computed on the phone.
ALTER TABLE intake ADD COLUMN fiber_g REAL;
ALTER TABLE intake ADD COLUMN sodium_mg REAL;
ALTER TABLE intake ADD COLUMN micros_json TEXT;
CREATE TABLE IF NOT EXISTS recovery_daily (local_date TEXT PRIMARY KEY, score INTEGER, hrv_ms REAL, hrv_base REAL, resting_hr REAL, rhr_base REAL, sleep_min INTEGER, need_min INTEGER, debt_7d_min INTEGER, bedtime_target TEXT);
