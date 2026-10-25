package com.commercecore.payment.application.outbox;

public class PaymentDeliveryException extends RuntimeException {
    public enum Kind { RETRYABLE, PERMANENT }
    private final Kind kind;

    public PaymentDeliveryException(Kind kind, String safeDiagnostic, Throwable cause) {
        super(safeDiagnostic, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
