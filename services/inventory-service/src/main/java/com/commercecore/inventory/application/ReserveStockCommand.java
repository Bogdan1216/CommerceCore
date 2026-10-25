package com.commercecore.inventory.application;

import java.util.UUID;

public record ReserveStockCommand(UUID productId, int quantity) {
}
