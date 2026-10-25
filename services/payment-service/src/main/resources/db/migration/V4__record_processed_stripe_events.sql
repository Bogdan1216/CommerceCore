CREATE TABLE payment.stripe_webhook_events (
    event_id VARCHAR(255) NOT NULL,
    event_type VARCHAR(255) NOT NULL,
    payment_attempt_id UUID NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT pk_stripe_webhook_events PRIMARY KEY (event_id),
    CONSTRAINT fk_stripe_webhook_events_attempt FOREIGN KEY (payment_attempt_id)
        REFERENCES payment.payment_attempts(id)
);
