ALTER TABLE payment.payment_attempts
    ADD COLUMN checkout_id UUID,
    ADD CONSTRAINT uq_payment_attempts_checkout UNIQUE (checkout_id);
