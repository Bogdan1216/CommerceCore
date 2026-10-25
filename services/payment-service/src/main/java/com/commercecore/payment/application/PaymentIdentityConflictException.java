package com.commercecore.payment.application;

public class PaymentIdentityConflictException extends RuntimeException {
    public PaymentIdentityConflictException() {
        super("Payment identity conflicts with immutable checkout data");
    }
}
