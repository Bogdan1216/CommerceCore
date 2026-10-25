package com.commercecore.cart.application;

public class InvalidCartInputException extends RuntimeException {

    public InvalidCartInputException(String message) {
        super(message);
    }
}
