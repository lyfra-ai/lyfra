-- End-of-day mood (1-5, entered by the user) and daily weather for the user's area.
CREATE TABLE IF NOT EXISTS mood_daily (local_date TEXT PRIMARY KEY, mood INTEGER NOT NULL, ts INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS weather_daily (local_date TEXT PRIMARY KEY, t_max REAL, t_min REAL, precip_mm REAL, code INTEGER);
