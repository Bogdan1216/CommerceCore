CREATE TABLE payment.payment_outbox (
    id UUID CONSTRAINT pk_payment_outbox PRIMARY KEY,
    event_key VARCHAR(80) NOT NULL CONSTRAINT uq_payment_outbox_key UNIQUE,
    event_type VARCHAR(32) NOT NULL,
    checkout_id UUID NOT NULL,
    payment_attempt_id UUID NOT NULL CONSTRAINT uq_payment_outbox_attempt UNIQUE,
    order_id UUID NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    claim_token UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    delivered_at TIMESTAMPTZ,
    last_error VARCHAR(160),
    CONSTRAINT ck_payment_outbox_type CHECK (event_type = 'PAYMENT_SUCCEEDED'),
    CONSTRAINT ck_payment_outbox_status CHECK (status IN ('PENDING', 'DELIVERED', 'FAILED')),
    CONSTRAINT ck_payment_outbox_attempts CHECK (attempt_count BETWEEN 0 AND 10),
    CONSTRAINT ck_payment_outbox_delivery CHECK ((status = 'DELIVERED') = (delivered_at IS NOT NULL)),
    CONSTRAINT ck_payment_outbox_claim CHECK (status = 'PENDING' OR claim_token IS NULL)
);

CREATE INDEX ix_payment_outbox_due ON payment.payment_outbox(next_attempt_at, id) WHERE status = 'PENDING';

-- Deployment must also recover checkout-linked successes committed before the outbox existed.
INSERT INTO payment.payment_outbox(id, event_key, event_type, checkout_id, payment_attempt_id, order_id)
SELECT id, 'payment-succeeded-' || id, 'PAYMENT_SUCCEEDED', checkout_id, id, order_id
FROM payment.payment_attempts WHERE status = 'SUCCEEDED' AND checkout_id IS NOT NULL;
