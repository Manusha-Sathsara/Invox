CREATE SCHEMA IF NOT EXISTS product;

CREATE TABLE IF NOT EXISTS product.products (
    id          UUID PRIMARY KEY,
    tenant_id   UUID NOT NULL,
    sku         VARCHAR(64),
    name        VARCHAR(160) NOT NULL,
    description VARCHAR(1000),
    unit_price  NUMERIC(14,2) NOT NULL,
    unit        VARCHAR(32) NOT NULL DEFAULT 'unit',
    tax_rate    NUMERIC(5,2) NOT NULL DEFAULT 0.00,
    active      BOOLEAN NOT NULL DEFAULT TRUE,
    version     BIGINT NOT NULL DEFAULT 0,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT chk_products_tenant_not_nil CHECK (tenant_id <> '00000000-0000-0000-0000-000000000000'),
    CONSTRAINT chk_products_unit_price_non_negative CHECK (unit_price >= 0),
    CONSTRAINT chk_products_tax_rate_range CHECK (tax_rate >= 0 AND tax_rate <= 100),
    CONSTRAINT uq_products_tenant_sku UNIQUE (tenant_id, sku)
);

CREATE INDEX IF NOT EXISTS idx_products_tenant_active_name
    ON product.products (tenant_id, active, name);
