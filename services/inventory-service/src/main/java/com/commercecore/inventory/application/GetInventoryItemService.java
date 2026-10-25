package com.commercecore.inventory.application;

import java.util.UUID;

import com.commercecore.inventory.infrastructure.persistence.InventoryItem;
import com.commercecore.inventory.infrastructure.persistence.InventoryItemRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GetInventoryItemService {

    private final InventoryItemRepository inventoryItemRepository;

    public GetInventoryItemService(InventoryItemRepository inventoryItemRepository) {
        this.inventoryItemRepository = inventoryItemRepository;
    }

    @Transactional(readOnly = true)
    public InventoryItem get(UUID productId) {
        if (productId == null) {
            throw new InvalidInventoryInputException("Product ID is required");
        }
        return inventoryItemRepository.findByProductId(productId)
                .orElseThrow(() -> new InventoryItemNotFoundException(productId));
    }
}
