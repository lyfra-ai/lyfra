-- Goals say which way they point ("at most 70 g fat"); time at the gym is learned like home and office.
ALTER TABLE goal ADD COLUMN direction TEXT;
ALTER TABLE location_daily ADD COLUMN gym_min INTEGER;
