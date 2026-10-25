package com.commercecore.payment.application.stripe;

public class StripeIntegrityException extends RuntimeException {

    public StripeIntegrityException() {
        super("Stripe PaymentIntent does not match the authoritative payment attempt");
    }
}
