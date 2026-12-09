ALTER TABLE install_registry ADD COLUMN distribution TEXT NOT NULL DEFAULT 'unknown';
ALTER TABLE app_events ADD COLUMN distribution TEXT NOT NULL DEFAULT 'unknown';

CREATE INDEX IF NOT EXISTS idx_install_registry_distribution
  ON install_registry(distribution);

CREATE INDEX IF NOT EXISTS idx_app_events_day_distribution
  ON app_events(utc_day, distribution);
