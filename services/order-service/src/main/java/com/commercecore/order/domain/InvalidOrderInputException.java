package com.commercecore.order.domain;

public class InvalidOrderInputException extends RuntimeException {

    public InvalidOrderInputException(String message) {
        super(message);
    }

    public InvalidOrderInputException(String message, Throwable cause) {
        super(message, cause);
    }
}
