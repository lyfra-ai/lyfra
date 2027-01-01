-- Goals and budgets (set on the phone or by Claude; newest edit wins), journal notes written through
-- Claude, and recurring payments detected on the phone.
CREATE TABLE IF NOT EXISTS goal (id TEXT PRIMARY KEY, metric TEXT NOT NULL, category TEXT, target REAL NOT NULL, active INTEGER NOT NULL DEFAULT 1, updated_at INTEGER NOT NULL, source TEXT);
CREATE TABLE IF NOT EXISTS note (id TEXT PRIMARY KEY, ts INTEGER NOT NULL, local_date TEXT NOT NULL, text TEXT NOT NULL, tags TEXT, deleted INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS note_date ON note(local_date);
CREATE TABLE IF NOT EXISTS subscription (merchant TEXT PRIMARY KEY, amount_paise INTEGER NOT NULL, category TEXT, last_paid TEXT, next_due TEXT, months INTEGER);
-- Labels the user gives Claude for spends ("payments to Fresh Catch are fish"): applied on the phone to past and future matches.
CREATE TABLE IF NOT EXISTS spend_label (id TEXT PRIMARY KEY, match TEXT NOT NULL, label TEXT NOT NULL, active INTEGER NOT NULL DEFAULT 1, updated_at INTEGER NOT NULL);
-- Strength/cardio workouts the user describes to Claude: exercises (name, muscle, sets, reps, weight) and how it felt.
CREATE TABLE IF NOT EXISTS workout_log (id TEXT PRIMARY KEY, ts INTEGER NOT NULL, local_date TEXT NOT NULL, title TEXT NOT NULL, exercises_json TEXT NOT NULL, felt INTEGER, felt_text TEXT, duration_min INTEGER, notes TEXT, deleted INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS workout_log_date ON workout_log(local_date);
-- Spends the user tells Claude about (cash etc.), fixes to one transaction, and body measurements.
CREATE TABLE IF NOT EXISTS manual_spend (id TEXT PRIMARY KEY, ts INTEGER NOT NULL, local_date TEXT NOT NULL, amount_paise INTEGER NOT NULL, merchant TEXT, category TEXT NOT NULL, note TEXT, deleted INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS txn_edit (id TEXT PRIMARY KEY, local_date TEXT NOT NULL, amount_paise INTEGER NOT NULL, match TEXT, category TEXT, exclude INTEGER NOT NULL DEFAULT 0, note TEXT, deleted INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS body_log (id TEXT PRIMARY KEY, ts INTEGER NOT NULL, local_date TEXT NOT NULL, weight_kg REAL, body_fat_pct REAL, waist_cm REAL, chest_cm REAL, arm_cm REAL, hip_cm REAL, thigh_cm REAL, note TEXT, deleted INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL);
