package com.commercecore.payment.application;

import java.util.UUID;

public class PaymentAttemptNotFoundException extends RuntimeException {

    public PaymentAttemptNotFoundException(UUID paymentId) {
        super("Payment attempt not found: " + paymentId);
    }
}
