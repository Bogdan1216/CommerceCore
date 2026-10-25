package com.commercecore.cart.domain;

public class InvalidCartQuantityException extends RuntimeException {

    public InvalidCartQuantityException(String message) {
        super(message);
    }

    public InvalidCartQuantityException(String message, Throwable cause) {
        super(message, cause);
    }
}
