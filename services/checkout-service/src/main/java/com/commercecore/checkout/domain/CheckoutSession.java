package com.commercecore.checkout.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CheckoutSession(UUID id, UUID cartId, CheckoutStatus status, BigDecimal amount, String currency,
                              UUID orderId, UUID paymentAttemptId, Instant createdAt, Instant updatedAt,
                              List<CheckoutLine> lines) {
    public CheckoutSession {
        lines = List.copyOf(lines);
    }
}
