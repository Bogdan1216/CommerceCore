package com.commercecore.catalog.application;

public class InvalidProductInputException extends RuntimeException {

    public InvalidProductInputException(String message) {
        super(message);
    }
}
