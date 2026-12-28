CREATE SCHEMA IF NOT EXISTS notification;

CREATE TABLE IF NOT EXISTS notification.pdf_jobs (
    id                    UUID PRIMARY KEY,
    tenant_id             UUID NOT NULL,
    invoice_id            UUID NOT NULL,
    invoice_version       BIGINT NOT NULL,
    invoice_snapshot_json TEXT NOT NULL,
    status                VARCHAR(24) NOT NULL,
    attempts              INT NOT NULL DEFAULT 0,
    max_attempts          INT NOT NULL DEFAULT 3,
    locked_by             VARCHAR(64),
    locked_until          TIMESTAMP WITH TIME ZONE,
    next_run_at           TIMESTAMP WITH TIME ZONE NOT NULL,
    artifact_key          VARCHAR(255),
    etag                  VARCHAR(64),
    size_bytes            BIGINT,
    last_error            VARCHAR(1000),
    requested_by_sub      VARCHAR(128) NOT NULL,
    created_at            TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at            TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT chk_pdf_jobs_tenant_not_nil CHECK (tenant_id <> '00000000-0000-0000-0000-000000000000'),
    CONSTRAINT chk_pdf_jobs_status CHECK (status IN ('PENDING', 'PROCESSING', 'READY', 'FAILED', 'DEAD_LETTER')),
    CONSTRAINT chk_pdf_jobs_attempts_non_neg CHECK (attempts >= 0),
    CONSTRAINT chk_pdf_jobs_max_attempts_pos CHECK (max_attempts > 0),
    CONSTRAINT chk_pdf_jobs_version_non_neg CHECK (invoice_version >= 0),
    CONSTRAINT uq_pdf_jobs_tenant_invoice_version UNIQUE (tenant_id, invoice_id, invoice_version)
);

CREATE INDEX IF NOT EXISTS idx_pdf_jobs_status_next_run
    ON notification.pdf_jobs (status, next_run_at);

CREATE INDEX IF NOT EXISTS idx_pdf_jobs_tenant_status
    ON notification.pdf_jobs (tenant_id, status);

CREATE TABLE IF NOT EXISTS notification.pdf_artifacts (
    artifact_key VARCHAR(255) PRIMARY KEY,
    tenant_id    UUID NOT NULL,
    content      BYTEA NOT NULL,
    etag         VARCHAR(64) NOT NULL,
    expires_at   TIMESTAMP WITH TIME ZONE,
    created_at   TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT chk_pdf_artifacts_tenant_not_nil CHECK (tenant_id <> '00000000-0000-0000-0000-000000000000')
);

CREATE INDEX IF NOT EXISTS idx_pdf_artifacts_tenant_expires
    ON notification.pdf_artifacts (tenant_id, expires_at);

CREATE TABLE IF NOT EXISTS notification.email_outbox (
    id              UUID PRIMARY KEY,
    tenant_id       UUID NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    recipient_email VARCHAR(255) NOT NULL,
    subject         VARCHAR(255) NOT NULL,
    body_html       TEXT NOT NULL,
    invoice_id      UUID,
    status          VARCHAR(24) NOT NULL,
    attempts        INT NOT NULL DEFAULT 0,
    max_attempts    INT NOT NULL DEFAULT 3,
    locked_by       VARCHAR(64),
    locked_until    TIMESTAMP WITH TIME ZONE,
    next_run_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    last_error      VARCHAR(1000),
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT chk_email_outbox_tenant_not_nil CHECK (tenant_id <> '00000000-0000-0000-0000-000000000000'),
    CONSTRAINT chk_email_outbox_status CHECK (status IN ('PENDING', 'PROCESSING', 'SENT', 'DEAD_LETTER')),
    CONSTRAINT chk_email_outbox_attempts_non_neg CHECK (attempts >= 0),
    CONSTRAINT chk_email_outbox_max_attempts_pos CHECK (max_attempts > 0),
    CONSTRAINT uq_email_outbox_tenant_idempotency_key UNIQUE (tenant_id, idempotency_key)
);

CREATE INDEX IF NOT EXISTS idx_email_outbox_status_next_run
    ON notification.email_outbox (status, next_run_at);

CREATE INDEX IF NOT EXISTS idx_email_outbox_tenant_created
    ON notification.email_outbox (tenant_id, created_at DESC);
