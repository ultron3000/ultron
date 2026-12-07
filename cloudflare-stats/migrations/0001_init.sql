CREATE TABLE IF NOT EXISTS active_installs (
  install_hash TEXT PRIMARY KEY,
  first_seen_at INTEGER NOT NULL,
  last_seen_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_active_installs_last_seen
  ON active_installs(last_seen_at);

CREATE TABLE IF NOT EXISTS download_events (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  created_at INTEGER NOT NULL,
  utc_day TEXT NOT NULL,
  event_type TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_download_events_day_type
  ON download_events(utc_day, event_type);
