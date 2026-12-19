ALTER TABLE web_sessions ADD COLUMN country_code TEXT;
ALTER TABLE web_sessions ADD COLUMN region_name TEXT;
CREATE INDEX IF NOT EXISTS idx_web_sessions_geo_last_seen ON web_sessions(country_code, region_name, last_seen_at);
