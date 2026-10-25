package com.commercecore.inventory.application;

import java.util.UUID;

public record InitializeInventoryItemCommand(UUID productId, int initialOnHandQuantity) {
}
