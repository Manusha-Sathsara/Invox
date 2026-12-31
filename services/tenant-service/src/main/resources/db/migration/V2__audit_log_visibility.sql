ALTER TABLE tenant.audit_logs
    ADD COLUMN IF NOT EXISTS visibility VARCHAR(24) NOT NULL DEFAULT 'WORKSPACE';

CREATE INDEX IF NOT EXISTS idx_audit_logs_visibility_created_at
    ON tenant.audit_logs (visibility, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_audit_logs_tenant_visibility_created_at
    ON tenant.audit_logs (tenant_id, visibility, created_at DESC);
