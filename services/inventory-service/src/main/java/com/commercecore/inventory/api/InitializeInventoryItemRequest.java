package com.commercecore.inventory.api;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public record InitializeInventoryItemRequest(@NotNull UUID productId,
                                            @NotNull @PositiveOrZero Integer initialOnHandQuantity) {
}
