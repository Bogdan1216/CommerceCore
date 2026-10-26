CREATE TABLE checkout.notification_outbox (
    id UUID CONSTRAINT pk_checkout_notification_outbox PRIMARY KEY,
    checkout_id UUID NOT NULL CONSTRAINT uq_checkout_notification_checkout UNIQUE,
    order_id UUID NOT NULL,
    customer_id UUID NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    status VARCHAR(12) NOT NULL DEFAULT 'PENDING',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    claim_token UUID,
    last_error VARCHAR(160),
    delivered_at TIMESTAMPTZ,
    CONSTRAINT fk_checkout_notification_session FOREIGN KEY (checkout_id) REFERENCES checkout.checkout_sessions(id),
    CONSTRAINT ck_checkout_notification_status CHECK (status IN ('PENDING', 'DELIVERED', 'FAILED')),
    CONSTRAINT ck_checkout_notification_attempts CHECK (attempt_count BETWEEN 0 AND 10),
    CONSTRAINT ck_checkout_notification_delivery CHECK (status <> 'DELIVERED' OR delivered_at IS NOT NULL),
    CONSTRAINT ck_checkout_notification_claim CHECK (status = 'PENDING' OR claim_token IS NULL)
);

CREATE INDEX idx_checkout_notification_due ON checkout.notification_outbox(next_attempt_at, id)
    WHERE status = 'PENDING';
