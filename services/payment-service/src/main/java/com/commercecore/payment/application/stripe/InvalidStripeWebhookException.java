package com.commercecore.payment.application.stripe;

public class InvalidStripeWebhookException extends RuntimeException {

    public InvalidStripeWebhookException() {
        super("The Stripe webhook could not be verified or interpreted");
    }

    public InvalidStripeWebhookException(Throwable cause) {
        super("The Stripe webhook could not be verified or interpreted", cause);
    }
}
