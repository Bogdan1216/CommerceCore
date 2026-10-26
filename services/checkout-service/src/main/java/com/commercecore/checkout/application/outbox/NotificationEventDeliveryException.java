package com.commercecore.checkout.application.outbox;

public class NotificationEventDeliveryException extends RuntimeException {
    public enum Kind { RETRYABLE, PERMANENT }
    private final Kind kind;

    public NotificationEventDeliveryException(Kind kind, String safeDiagnostic, Throwable cause) {
        super(safeDiagnostic, cause);
        this.kind = kind;
    }

    public Kind kind() { return kind; }
}
