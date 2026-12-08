CREATE TABLE IF NOT EXISTS web_sessions (
  session_hash TEXT PRIMARY KEY,
  domain TEXT NOT NULL,
  page_path TEXT NOT NULL,
  page_title TEXT,
  first_seen_at INTEGER NOT NULL,
  last_seen_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_web_sessions_last_seen
  ON web_sessions(last_seen_at);

CREATE INDEX IF NOT EXISTS idx_web_sessions_domain_last_seen
  ON web_sessions(domain, last_seen_at);

CREATE TABLE IF NOT EXISTS web_events (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  session_hash TEXT NOT NULL,
  domain TEXT NOT NULL,
  page_path TEXT NOT NULL,
  event_type TEXT NOT NULL,
  event_label TEXT,
  created_at INTEGER NOT NULL,
  utc_day TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_web_events_created_type
  ON web_events(created_at, event_type);

CREATE INDEX IF NOT EXISTS idx_web_events_page_created
  ON web_events(domain, page_path, created_at);

CREATE INDEX IF NOT EXISTS idx_web_events_session_created
  ON web_events(session_hash, created_at);
