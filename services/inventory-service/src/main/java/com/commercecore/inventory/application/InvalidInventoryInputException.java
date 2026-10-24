package com.commercecore.inventory.application;

public class InvalidInventoryInputException extends RuntimeException {

    public InvalidInventoryInputException(String message) {
        super(message);
    }
}
