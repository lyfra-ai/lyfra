-- Food & drink logged from Claude chats (photos → estimates). The only table Claude can write to.
CREATE TABLE IF NOT EXISTS intake (
  id TEXT PRIMARY KEY, ts INTEGER NOT NULL, local_date TEXT NOT NULL, kind TEXT NOT NULL, name TEXT NOT NULL,
  kcal REAL, water_ml REAL, protein_g REAL, carbs_g REAL, fat_g REAL, sugar_g REAL, caffeine_mg REAL, alcohol_units REAL,
  notes TEXT, source TEXT, updated_at INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS intake_date ON intake(local_date);
CREATE INDEX IF NOT EXISTS intake_updated ON intake(updated_at);
