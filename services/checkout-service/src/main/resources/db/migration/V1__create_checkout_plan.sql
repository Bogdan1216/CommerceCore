CREATE SCHEMA checkout;

CREATE TABLE checkout.checkout_sessions (
    id UUID CONSTRAINT pk_checkout_sessions PRIMARY KEY,
    idempotency_key VARCHAR(128) NOT NULL CONSTRAINT uq_checkout_key UNIQUE,
    cart_id UUID NOT NULL,
    status VARCHAR(32) NOT NULL,
    amount NUMERIC(19,4),
    currency CHAR(3),
    order_id UUID CONSTRAINT uq_checkout_order UNIQUE,
    payment_attempt_id UUID CONSTRAINT uq_checkout_payment UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_checkout_status CHECK (status IN
        ('CREATED', 'PLANNED', 'INVENTORY_RESERVED', 'ORDER_CREATED', 'PAYMENT_PENDING',
         'FAILED', 'COMPENSATION_REQUIRED')),
    CONSTRAINT ck_checkout_amount CHECK (amount > 0),
    CONSTRAINT ck_checkout_currency CHECK (currency COLLATE "C" ~ '^[A-Z]{3}$'),
    CONSTRAINT ck_checkout_plan_complete CHECK (
        (amount IS NULL AND currency IS NULL AND order_id IS NULL AND payment_attempt_id IS NULL
            AND status IN ('CREATED', 'FAILED'))
        OR (amount IS NOT NULL AND currency IS NOT NULL AND order_id IS NOT NULL AND payment_attempt_id IS NOT NULL))
);

CREATE TABLE checkout.checkout_lines (
    id UUID CONSTRAINT pk_checkout_lines PRIMARY KEY,
    checkout_id UUID NOT NULL,
    product_id UUID NOT NULL,
    product_name VARCHAR(180) NOT NULL,
    unit_price NUMERIC(19,4) NOT NULL,
    quantity INTEGER NOT NULL,
    reservation_id UUID NOT NULL CONSTRAINT uq_checkout_line_reservation UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_checkout_lines_session FOREIGN KEY (checkout_id) REFERENCES checkout.checkout_sessions(id),
    CONSTRAINT uq_checkout_line_product UNIQUE (checkout_id, product_id),
    CONSTRAINT ck_checkout_line_price CHECK (unit_price >= 0),
    CONSTRAINT ck_checkout_line_quantity CHECK (quantity > 0),
    CONSTRAINT ck_checkout_line_name CHECK (btrim(product_name) <> '')
);
