package com.commercecore.checkout.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record CheckoutSession(UUID customerId, UUID id, UUID cartId, CheckoutStatus status, BigDecimal amount, String currency,
                              UUID orderId, UUID paymentAttemptId, Instant createdAt, Instant updatedAt,
                              List<CheckoutLine> lines) {
    public CheckoutSession {
        Objects.requireNonNull(customerId, "Customer identity is required");
        lines = List.copyOf(lines);
    }
}
