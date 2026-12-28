CREATE SCHEMA IF NOT EXISTS invoice;

CREATE TABLE IF NOT EXISTS invoice.tenant_invoice_sequences (
    tenant_id UUID NOT NULL,
    seq_year  INT NOT NULL,
    next_val  BIGINT NOT NULL DEFAULT 1,
    PRIMARY KEY (tenant_id, seq_year),
    CONSTRAINT chk_tenant_invoice_seq_tenant_not_nil CHECK (tenant_id <> '00000000-0000-0000-0000-000000000000'),
    CONSTRAINT chk_tenant_invoice_seq_next_val_pos CHECK (next_val >= 1)
);

CREATE TABLE IF NOT EXISTS invoice.invoices (
    id                   UUID PRIMARY KEY,
    tenant_id            UUID NOT NULL,
    invoice_number       VARCHAR(40),
    customer_id          UUID NOT NULL,
    customer_name        VARCHAR(160) NOT NULL,
    customer_email       VARCHAR(255),
    customer_address     VARCHAR(500),
    currency             VARCHAR(3) NOT NULL,
    status               VARCHAR(24) NOT NULL,
    issue_date           DATE NOT NULL,
    due_date             DATE NOT NULL,
    subtotal             NUMERIC(14,2) NOT NULL,
    discount_amount      NUMERIC(14,2) NOT NULL DEFAULT 0.00,
    tax_total            NUMERIC(14,2) NOT NULL,
    total_amount         NUMERIC(14,2) NOT NULL,
    amount_paid          NUMERIC(14,2) NOT NULL DEFAULT 0.00,
    notes                VARCHAR(1500),
    payment_instructions VARCHAR(1000),
    version              BIGINT NOT NULL DEFAULT 0,
    issued_at            TIMESTAMP WITH TIME ZONE,
    voided_at            TIMESTAMP WITH TIME ZONE,
    created_by_sub       VARCHAR(128) NOT NULL,
    created_at           TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at           TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT chk_invoices_tenant_not_nil CHECK (tenant_id <> '00000000-0000-0000-0000-000000000000'),
    CONSTRAINT chk_invoices_status CHECK (status IN ('DRAFT', 'SENT', 'PARTIAL', 'PAID', 'OVERDUE', 'VOID')),
    CONSTRAINT chk_invoices_dates CHECK (due_date >= issue_date),
    CONSTRAINT chk_invoices_amounts CHECK (
        subtotal >= 0
        AND discount_amount >= 0
        AND discount_amount <= subtotal
        AND tax_total >= 0
        AND total_amount >= 0
        AND amount_paid >= 0
        AND amount_paid <= total_amount
    ),
    CONSTRAINT uq_invoices_tenant_number UNIQUE (tenant_id, invoice_number)
);

CREATE INDEX IF NOT EXISTS idx_invoices_tenant_status_due
    ON invoice.invoices (tenant_id, status, due_date);

CREATE INDEX IF NOT EXISTS idx_invoices_tenant_issue_date
    ON invoice.invoices (tenant_id, issue_date DESC);

CREATE INDEX IF NOT EXISTS idx_invoices_tenant_customer
    ON invoice.invoices (tenant_id, customer_id);

CREATE TABLE IF NOT EXISTS invoice.invoice_items (
    id            UUID PRIMARY KEY,
    tenant_id     UUID NOT NULL,
    invoice_id    UUID NOT NULL REFERENCES invoice.invoices(id) ON DELETE CASCADE,
    product_id    UUID,
    sku           VARCHAR(64),
    description   VARCHAR(300) NOT NULL,
    unit          VARCHAR(32),
    quantity      NUMERIC(12,3) NOT NULL,
    unit_price    NUMERIC(14,2) NOT NULL,
    tax_rate      NUMERIC(5,2) NOT NULL,
    line_subtotal NUMERIC(14,2) NOT NULL,
    line_tax      NUMERIC(14,2) NOT NULL,
    line_total    NUMERIC(14,2) NOT NULL,
    sort_order    INT NOT NULL,
    CONSTRAINT chk_invoice_items_tenant_not_nil CHECK (tenant_id <> '00000000-0000-0000-0000-000000000000'),
    CONSTRAINT chk_invoice_items_values CHECK (
        quantity > 0
        AND unit_price >= 0
        AND tax_rate >= 0
        AND tax_rate <= 100
        AND line_subtotal >= 0
        AND line_tax >= 0
        AND line_total >= 0
    )
);

CREATE INDEX IF NOT EXISTS idx_invoice_items_tenant_invoice
    ON invoice.invoice_items (tenant_id, invoice_id, sort_order);

CREATE TABLE IF NOT EXISTS invoice.idempotency_keys (
    tenant_id       UUID NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_hash    VARCHAR(64) NOT NULL,
    response_json   TEXT NOT NULL,
    status_code     INT NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (tenant_id, idempotency_key),
    CONSTRAINT chk_idempotency_keys_tenant_not_nil CHECK (tenant_id <> '00000000-0000-0000-0000-000000000000')
);
