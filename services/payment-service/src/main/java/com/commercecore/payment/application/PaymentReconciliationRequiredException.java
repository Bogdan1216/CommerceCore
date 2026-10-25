package com.commercecore.payment.application;

public class PaymentReconciliationRequiredException extends RuntimeException {
    public PaymentReconciliationRequiredException() {
        super("An old unlinked payment attempt requires provider reconciliation before retry");
    }
}
