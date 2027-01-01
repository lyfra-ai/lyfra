-- Idempotent writes (client_id), estimate confidence, and health tags (coconut, fried, sugar…).
ALTER TABLE intake ADD COLUMN client_id TEXT;
ALTER TABLE intake ADD COLUMN confidence REAL;
ALTER TABLE intake ADD COLUMN tags TEXT;
CREATE UNIQUE INDEX IF NOT EXISTS intake_client_id ON intake(client_id) WHERE client_id IS NOT NULL;
