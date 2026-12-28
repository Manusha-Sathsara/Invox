CREATE SCHEMA IF NOT EXISTS payment;

CREATE TABLE IF NOT EXISTS payment.payments (
    id              UUID PRIMARY KEY,
    tenant_id       UUID NOT NULL,
    invoice_id      UUID NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_hash    VARCHAR(64) NOT NULL,
    amount          NUMERIC(14,2) NOT NULL,
    method          VARCHAR(32) NOT NULL,
    reference       VARCHAR(128),
    payment_date    DATE NOT NULL,
    notes           VARCHAR(1000),
    status          VARCHAR(24) NOT NULL,
    sync_attempts   INT NOT NULL DEFAULT 0,
    last_sync_error VARCHAR(500),
    created_by_sub  VARCHAR(128) NOT NULL,
    version         BIGINT NOT NULL DEFAULT 0,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT chk_payments_tenant_not_nil CHECK (tenant_id <> '00000000-0000-0000-0000-000000000000'),
    CONSTRAINT chk_payments_amount_pos CHECK (amount > 0),
    CONSTRAINT chk_payments_method CHECK (method IN ('BANK_TRANSFER', 'CARD', 'CASH', 'CHECK', 'OTHER')),
    CONSTRAINT chk_payments_status CHECK (status IN ('APPLIED', 'PENDING_SYNC', 'FAILED')),
    CONSTRAINT chk_payments_sync_attempts_non_neg CHECK (sync_attempts >= 0),
    CONSTRAINT uq_payments_tenant_idempotency_key UNIQUE (tenant_id, idempotency_key)
);

CREATE INDEX IF NOT EXISTS idx_payments_tenant_invoice
    ON payment.payments (tenant_id, invoice_id);

CREATE INDEX IF NOT EXISTS idx_payments_status_updated
    ON payment.payments (status, updated_at);
