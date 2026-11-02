package com.commercecore.catalog.application;

public class ShoppingAssistantException extends RuntimeException {
    public enum Reason { INVALID_INPUT, UNAVAILABLE, CATALOG_UNAVAILABLE, STALE_CONTEXT, TIMEOUT, INVALID_OUTPUT, BUSY }

    private final Reason reason;

    public ShoppingAssistantException(Reason reason) {
        this(reason, null);
    }

    public ShoppingAssistantException(Reason reason, Throwable cause) {
        super("Shopping assistant request could not be completed.", cause);
        this.reason = reason;
    }

    public Reason getReason() { return reason; }

    public static ShoppingAssistantException invalidInput() {
        return new ShoppingAssistantException(Reason.INVALID_INPUT);
    }
}
