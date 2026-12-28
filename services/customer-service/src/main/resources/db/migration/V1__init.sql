CREATE SCHEMA IF NOT EXISTS customer;

CREATE TABLE IF NOT EXISTS customer.customers (
    id             UUID PRIMARY KEY,
    tenant_id      UUID NOT NULL,
    name           VARCHAR(160) NOT NULL,
    email          VARCHAR(255) NOT NULL,
    phone          VARCHAR(48),
    contact_person VARCHAR(120),
    country        VARCHAR(80),
    address_line1  VARCHAR(200),
    address_line2  VARCHAR(200),
    city           VARCHAR(100),
    state          VARCHAR(100),
    postal_code    VARCHAR(32),
    tax_id         VARCHAR(64),
    notes          VARCHAR(1000),
    active         BOOLEAN NOT NULL DEFAULT TRUE,
    version        BIGINT NOT NULL DEFAULT 0,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at     TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_customers_tenant_active_name
    ON customer.customers (tenant_id, active, name);

CREATE INDEX IF NOT EXISTS idx_customers_tenant_email
    ON customer.customers (tenant_id, email);
