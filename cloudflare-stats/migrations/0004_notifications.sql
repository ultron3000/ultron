CREATE TABLE IF NOT EXISTS notification_campaigns (
  campaign_id TEXT PRIMARY KEY,
  title TEXT NOT NULL,
  body TEXT NOT NULL,
  destination TEXT NOT NULL,
  tracking_url TEXT NOT NULL,
  image_url TEXT,
  content_id TEXT,
  status TEXT NOT NULL,
  topic TEXT NOT NULL DEFAULT 'cloudtv_all',
  created_at INTEGER NOT NULL,
  created_by TEXT NOT NULL,
  sent_at INTEGER,
  message_id TEXT,
  error TEXT,
  click_count INTEGER NOT NULL DEFAULT 0,
  unique_click_count INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_notification_campaigns_created
  ON notification_campaigns(created_at DESC);

CREATE TABLE IF NOT EXISTS notification_visitors (
  campaign_id TEXT NOT NULL,
  visitor_hash TEXT NOT NULL,
  first_seen_at INTEGER NOT NULL,
  PRIMARY KEY (campaign_id, visitor_hash),
  FOREIGN KEY (campaign_id) REFERENCES notification_campaigns(campaign_id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_notification_visitors_campaign
  ON notification_visitors(campaign_id);
