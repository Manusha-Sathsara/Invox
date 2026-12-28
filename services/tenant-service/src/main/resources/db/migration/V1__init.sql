CREATE SCHEMA IF NOT EXISTS tenant;

CREATE TABLE IF NOT EXISTS tenant.tenants (
    id                 UUID PRIMARY KEY,
    name               VARCHAR(160) NOT NULL,
    slug               VARCHAR(64) NOT NULL UNIQUE,
    status             VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    currency           VARCHAR(3) NOT NULL DEFAULT 'USD',
    has_issued_invoice BOOLEAN NOT NULL DEFAULT FALSE,
    default_tax_rate   NUMERIC(5,2) NOT NULL DEFAULT 0.00,
    invoice_prefix     VARCHAR(16) NOT NULL DEFAULT 'INV',
    payment_terms_days INT NOT NULL DEFAULT 30,
    tax_id             VARCHAR(64),
    address            VARCHAR(500),
    logo_url           VARCHAR(500),
    bank_instructions  VARCHAR(1000),
    version            BIGINT NOT NULL DEFAULT 0,
    created_at         TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at         TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE IF NOT EXISTS tenant.memberships (
    id             UUID PRIMARY KEY,
    tenant_id      UUID NOT NULL REFERENCES tenant.tenants(id),
    user_sub       VARCHAR(128) NOT NULL,
    email          VARCHAR(255) NOT NULL,
    display_name   VARCHAR(160),
    role           VARCHAR(24) NOT NULL,
    status         VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    membership_ver BIGINT NOT NULL DEFAULT 1,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_memberships_tenant_user_sub UNIQUE (tenant_id, user_sub)
);

CREATE INDEX IF NOT EXISTS idx_memberships_user_sub_status
    ON tenant.memberships (user_sub, status);
CREATE INDEX IF NOT EXISTS idx_memberships_tenant_status_role
    ON tenant.memberships (tenant_id, status, role);

CREATE TABLE IF NOT EXISTS tenant.invitations (
    id             UUID PRIMARY KEY,
    tenant_id      UUID NOT NULL REFERENCES tenant.tenants(id),
    email          VARCHAR(255) NOT NULL,
    role           VARCHAR(24) NOT NULL,
    token_hash     VARCHAR(64) NOT NULL UNIQUE,
    invited_by_sub VARCHAR(128) NOT NULL,
    status         VARCHAR(24) NOT NULL DEFAULT 'INVITED',
    expires_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at     TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_invitations_email_status
    ON tenant.invitations (email, status);
CREATE INDEX IF NOT EXISTS idx_invitations_tenant_status
    ON tenant.invitations (tenant_id, status);

CREATE TABLE IF NOT EXISTS tenant.audit_logs (
    id             UUID PRIMARY KEY,
    tenant_id      UUID NOT NULL REFERENCES tenant.tenants(id),
    actor_sub      VARCHAR(128) NOT NULL,
    actor_email    VARCHAR(255),
    action         VARCHAR(64) NOT NULL,
    target_type    VARCHAR(48) NOT NULL,
    target_id      VARCHAR(128),
    before_json    TEXT,
    after_json     TEXT,
    correlation_id VARCHAR(64),
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_audit_logs_tenant_created_at
    ON tenant.audit_logs (tenant_id, created_at DESC);
