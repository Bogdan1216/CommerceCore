package com.commercecore.payment.infrastructure.stripe;

public class StripeGatewayException extends RuntimeException {

    public StripeGatewayException(Throwable cause) {
        super("The Stripe API operation could not be completed", cause);
    }
}
