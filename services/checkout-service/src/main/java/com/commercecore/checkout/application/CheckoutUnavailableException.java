package com.commercecore.checkout.application;

public class CheckoutUnavailableException extends RuntimeException {
    public CheckoutUnavailableException(String message) {
        super(message);
    }

    public CheckoutUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
