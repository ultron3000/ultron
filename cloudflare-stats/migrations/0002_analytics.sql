ALTER TABLE download_events ADD COLUMN source TEXT NOT NULL DEFAULT 'legacy';

CREATE TABLE IF NOT EXISTS install_registry (
  install_hash TEXT PRIMARY KEY,
  first_seen_at INTEGER NOT NULL,
  last_seen_at INTEGER NOT NULL,
  app_version TEXT,
  app_version_code INTEGER,
  android_sdk INTEGER
);

CREATE INDEX IF NOT EXISTS idx_install_registry_last_seen
  ON install_registry(last_seen_at);

CREATE TABLE IF NOT EXISTS app_events (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  install_hash TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  utc_day TEXT NOT NULL,
  event_type TEXT NOT NULL,
  app_version TEXT,
  app_version_code INTEGER,
  duration_ms INTEGER
);

CREATE INDEX IF NOT EXISTS idx_app_events_day_type
  ON app_events(utc_day, event_type);

CREATE INDEX IF NOT EXISTS idx_app_events_install_created
  ON app_events(install_hash, created_at);
