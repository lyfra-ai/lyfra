-- Reminders live on the phone; this table exists so the phone's mirror (same schema) can answer list_reminders.
CREATE TABLE IF NOT EXISTS reminder (id TEXT PRIMARY KEY, title TEXT NOT NULL, body TEXT, time TEXT NOT NULL, every_min INTEGER, end_time TEXT, days TEXT, date TEXT, skip_if TEXT, active INTEGER NOT NULL DEFAULT 1, created_by TEXT, updated_at INTEGER NOT NULL);
