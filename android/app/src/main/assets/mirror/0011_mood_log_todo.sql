-- Every mood pick through the day (mood_daily keeps the day's average), and the Notes tab's notes / to-dos.
CREATE TABLE IF NOT EXISTS mood_log (ts INTEGER PRIMARY KEY, local_date TEXT NOT NULL, mood INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS mood_log_date ON mood_log(local_date);
CREATE TABLE IF NOT EXISTS todo (id TEXT PRIMARY KEY, title TEXT NOT NULL, description TEXT, status TEXT NOT NULL DEFAULT 'todo', due_date TEXT, priority INTEGER, remind_at TEXT, tags TEXT, "repeat" TEXT, checklist_json TEXT, link_kind TEXT, link_id TEXT, created_at INTEGER NOT NULL, completed_at INTEGER, deleted INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL);
-- The Sunday report card, computed on the phone (same numbers the app shows).
CREATE TABLE IF NOT EXISTS weekly_report (week_start TEXT PRIMARY KEY, json TEXT NOT NULL, updated_at INTEGER NOT NULL);
