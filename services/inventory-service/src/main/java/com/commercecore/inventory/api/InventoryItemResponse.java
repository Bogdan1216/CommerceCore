package com.commercecore.inventory.api;

import java.time.Instant;
import java.util.UUID;

public record InventoryItemResponse(UUID id, UUID productId, int onHandQuantity, int reservedQuantity,
                                    int availableQuantity, Instant createdAt, Instant updatedAt) {
}
