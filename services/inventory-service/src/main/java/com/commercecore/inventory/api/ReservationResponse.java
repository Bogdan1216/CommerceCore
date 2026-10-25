package com.commercecore.inventory.api;

import java.time.Instant;
import java.util.UUID;

import com.commercecore.inventory.domain.ReservationStatus;

public record ReservationResponse(UUID id, UUID productId, int quantity, ReservationStatus status,
                                  Instant createdAt, Instant updatedAt) {
}
