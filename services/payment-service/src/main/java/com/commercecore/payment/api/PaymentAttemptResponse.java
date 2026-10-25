package com.commercecore.payment.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.commercecore.payment.domain.PaymentStatus;

public record PaymentAttemptResponse(UUID id, UUID orderId, BigDecimal amount, String currency,
                                     PaymentStatus status, Instant createdAt, Instant updatedAt) {
}
