-- Where the user was around each payment, and labelled stays: place labels and a coarse
-- "about N km DIR of home" area only, worked out on the phone. Never coordinates.
ALTER TABLE txn ADD COLUMN near TEXT;
ALTER TABLE txn ADD COLUMN near_min INTEGER;
CREATE TABLE IF NOT EXISTS place_stay (start INTEGER PRIMARY KEY, "end" INTEGER, local_date TEXT, label TEXT, area TEXT);
CREATE INDEX IF NOT EXISTS place_stay_date ON place_stay(local_date);
