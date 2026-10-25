package com.commercecore.inventory.application;

import com.commercecore.inventory.infrastructure.persistence.InventoryItem;
import com.commercecore.inventory.infrastructure.persistence.InventoryItemRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdjustStockService {

    private final InventoryItemRepository inventoryItemRepository;

    public AdjustStockService(InventoryItemRepository inventoryItemRepository) {
        this.inventoryItemRepository = inventoryItemRepository;
    }

    @Transactional
    public InventoryItem adjust(AdjustStockCommand command) {
        if (command == null || command.productId() == null) {
            throw new InvalidInventoryInputException("Adjust stock command and product ID are required");
        }
        if (command.quantityDelta() == 0) {
            throw new InvalidInventoryInputException("Quantity delta must not be zero");
        }
        InventoryItem item = inventoryItemRepository.findByProductIdForUpdate(command.productId())
                .orElseThrow(() -> new InventoryItemNotFoundException(command.productId()));
        item.adjustOnHandQuantity(command.quantityDelta());
        return inventoryItemRepository.saveAndFlush(item);
    }
}
