package com.commercecore.checkout.application;

public class FulfillmentIntegrityException extends CheckoutConflictException {
    public FulfillmentIntegrityException(String message) {
        super(message);
    }

    public FulfillmentIntegrityException(String message, Throwable cause) {
        super(message, cause);
    }
}
