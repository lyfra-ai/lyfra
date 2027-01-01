-- Location as labels only (no coordinates), drives, and small daily phone signals.
CREATE TABLE IF NOT EXISTS location_daily (local_date TEXT PRIMARY KEY, home_min INTEGER, office_min INTEGER, elsewhere_min INTEGER, unknown_min INTEGER, km REAL, places_visited INTEGER, office_day INTEGER);
CREATE TABLE IF NOT EXISTS trip (start INTEGER PRIMARY KEY, "end" INTEGER, local_date TEXT, source TEXT, km REAL);
CREATE TABLE IF NOT EXISTS phone_daily (local_date TEXT PRIMARY KEY, mobile_mb REAL, wifi_mb REAL, photos INTEGER, media_min INTEGER, headphone_min INTEGER, alarm_at INTEGER, bedtime_mode_at INTEGER);
