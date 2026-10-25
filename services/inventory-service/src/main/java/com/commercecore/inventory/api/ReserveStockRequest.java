package com.commercecore.inventory.api;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record ReserveStockRequest(@NotNull UUID productId, @NotNull @Positive Integer quantity) {
}
