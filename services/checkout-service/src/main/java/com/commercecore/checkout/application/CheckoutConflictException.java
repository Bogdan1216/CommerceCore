package com.commercecore.checkout.application;

import java.util.UUID;

public class CheckoutConflictException extends RuntimeException {
    private UUID checkoutId;

    public UUID getCheckoutId() {
        return checkoutId;
    }

    public CheckoutConflictException forCheckout(UUID id) {
        checkoutId = id;
        return this;
    }

    public CheckoutConflictException(String message) {
        super(message);
    }

    public CheckoutConflictException(String message, Throwable cause) {
        super(message, cause);
    }
}
