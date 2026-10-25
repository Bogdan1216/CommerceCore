package com.commercecore.checkout.application;

public class CheckoutConflictException extends RuntimeException {
    public CheckoutConflictException(String message) {
        super(message);
    }

    public CheckoutConflictException(String message, Throwable cause) {
        super(message, cause);
    }
}
