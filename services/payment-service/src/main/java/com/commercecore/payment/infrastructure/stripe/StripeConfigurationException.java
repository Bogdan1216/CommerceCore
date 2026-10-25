package com.commercecore.payment.infrastructure.stripe;

public class StripeConfigurationException extends RuntimeException {

    public StripeConfigurationException(String message) {
        super(message);
    }
}
