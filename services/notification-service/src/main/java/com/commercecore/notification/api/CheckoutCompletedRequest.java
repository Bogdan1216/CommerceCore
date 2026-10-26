package com.commercecore.notification.api;

import java.time.Instant;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record CheckoutCompletedRequest(@NotNull UUID checkoutId, @NotNull UUID orderId,
                                       @NotNull UUID customerId, @NotNull Instant occurredAt) { }
