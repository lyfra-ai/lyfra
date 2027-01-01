-- "Nag until done" tasks: re-notify every N minutes, limited snoozes, and counts the coach can see.
ALTER TABLE todo ADD COLUMN nag_every_min INTEGER;
ALTER TABLE todo ADD COLUMN max_snoozes INTEGER;
ALTER TABLE todo ADD COLUMN nags INTEGER NOT NULL DEFAULT 0;
ALTER TABLE todo ADD COLUMN snoozes INTEGER NOT NULL DEFAULT 0;
ALTER TABLE todo ADD COLUMN dismissals INTEGER NOT NULL DEFAULT 0;
