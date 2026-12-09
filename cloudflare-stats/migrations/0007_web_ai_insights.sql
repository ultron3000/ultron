CREATE TABLE IF NOT EXISTS web_ai_insights (
  utc_day TEXT PRIMARY KEY,
  summary TEXT NOT NULL,
  model TEXT NOT NULL,
  created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_web_ai_insights_created ON web_ai_insights(created_at);
