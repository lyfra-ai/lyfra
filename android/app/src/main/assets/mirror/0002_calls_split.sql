-- Rejected (incl. Truecaller auto-reject) and blocked calls, kept apart from missed.
ALTER TABLE call_daily ADD COLUMN rejected INTEGER DEFAULT 0;
ALTER TABLE call_daily ADD COLUMN blocked INTEGER DEFAULT 0;
