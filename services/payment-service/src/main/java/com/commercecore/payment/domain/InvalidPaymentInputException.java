package com.commercecore.payment.domain;

public class InvalidPaymentInputException extends RuntimeException {

    public InvalidPaymentInputException(String message) {
        super(message);
    }

    public InvalidPaymentInputException(String message, Throwable cause) {
        super(message, cause);
    }
}
