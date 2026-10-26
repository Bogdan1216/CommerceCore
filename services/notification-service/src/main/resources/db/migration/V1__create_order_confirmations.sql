CREATE SCHEMA notification;

CREATE TABLE notification.order_confirmations (
    id UUID CONSTRAINT pk_order_confirmations PRIMARY KEY,
    checkout_id UUID NOT NULL CONSTRAINT uq_order_confirmation_checkout UNIQUE,
    order_id UUID NOT NULL,
    customer_id UUID NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    status VARCHAR(8) NOT NULL DEFAULT 'PENDING',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    claim_token UUID,
    last_error VARCHAR(160),
    sent_at TIMESTAMPTZ,
    CONSTRAINT ck_order_confirmation_status CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    CONSTRAINT ck_order_confirmation_attempts CHECK (attempt_count BETWEEN 0 AND 10),
    CONSTRAINT ck_order_confirmation_sent CHECK (status <> 'SENT' OR sent_at IS NOT NULL),
    CONSTRAINT ck_order_confirmation_claim CHECK (status = 'PENDING' OR claim_token IS NULL)
);

CREATE INDEX idx_order_confirmation_due ON notification.order_confirmations(next_attempt_at, id)
    WHERE status = 'PENDING';
