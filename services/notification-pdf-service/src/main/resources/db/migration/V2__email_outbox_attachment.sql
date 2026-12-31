ALTER TABLE notification.email_outbox ADD COLUMN IF NOT EXISTS invoice_snapshot_json TEXT;
ALTER TABLE notification.email_outbox ADD COLUMN IF NOT EXISTS attachment_filename VARCHAR(128);
