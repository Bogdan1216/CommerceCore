package com.commercecore.inventory.application;

import java.util.UUID;

public record AdjustStockCommand(UUID productId, int quantityDelta) {
}
