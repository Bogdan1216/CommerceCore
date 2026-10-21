package com.commercecore.catalog.application;

public class InvalidCategoryInputException extends RuntimeException {

    public InvalidCategoryInputException(String message) {
        super(message);
    }
}
