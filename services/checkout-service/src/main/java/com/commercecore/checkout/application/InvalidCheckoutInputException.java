package com.commercecore.checkout.application;

public class InvalidCheckoutInputException extends RuntimeException {
    public InvalidCheckoutInputException(String message) {
        super(message);
    }
}
