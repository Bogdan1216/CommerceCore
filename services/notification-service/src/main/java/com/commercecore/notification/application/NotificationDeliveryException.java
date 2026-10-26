package com.commercecore.notification.application;

public class NotificationDeliveryException extends RuntimeException {
    public enum Kind { RETRYABLE, PERMANENT }
    private final Kind kind;

    public NotificationDeliveryException(Kind kind, String safeDiagnostic, Throwable cause) {
        super(safeDiagnostic, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
