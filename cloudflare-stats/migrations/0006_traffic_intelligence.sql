ALTER TABLE web_sessions ADD COLUMN source_type TEXT NOT NULL DEFAULT 'unknown';
ALTER TABLE web_sessions ADD COLUMN referrer_host TEXT;
ALTER TABLE web_events ADD COLUMN source_type TEXT NOT NULL DEFAULT 'unknown';
ALTER TABLE web_events ADD COLUMN referrer_host TEXT;
CREATE INDEX IF NOT EXISTS idx_web_events_source_created ON web_events(source_type, created_at);
CREATE INDEX IF NOT EXISTS idx_web_sessions_page_last_seen ON web_sessions(domain, page_path, last_seen_at);
