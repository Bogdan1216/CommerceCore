package com.commercecore.notification.application;

import java.time.Instant;
import java.util.UUID;

public record CheckoutCompletedEvent(UUID eventId, UUID checkoutId, UUID orderId, UUID customerId, Instant occurredAt) {
    public CheckoutCompletedEvent {
        // PostgreSQL timestamps have microsecond precision; reject lossy immutable payloads.
        if (eventId == null || checkoutId == null || orderId == null || customerId == null || occurredAt == null
                || occurredAt.getNano() % 1000 != 0) {
            throw new InvalidNotificationEventException();
        }
    }
}
