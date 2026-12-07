CREATE TABLE IF NOT EXISTS ai_insights (
  utc_day TEXT PRIMARY KEY,
  summary TEXT NOT NULL,
  model TEXT NOT NULL,
  created_at INTEGER NOT NULL
);
