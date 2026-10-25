ALTER TABLE payment.payment_attempts
    ADD COLUMN stripe_payment_intent_id VARCHAR(255),
    ADD CONSTRAINT uq_payment_attempts_stripe_intent UNIQUE (stripe_payment_intent_id),
    ADD CONSTRAINT ck_payment_attempts_stripe_intent_not_blank
        CHECK (stripe_payment_intent_id IS NULL OR btrim(stripe_payment_intent_id) <> '');
