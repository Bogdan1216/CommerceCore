package com.commercecore.inventory.application;

import java.util.UUID;

public class InventoryItemAlreadyExistsException extends RuntimeException {

    public InventoryItemAlreadyExistsException(UUID productId) {
        super("Inventory item already exists for product: " + productId);
    }
}
