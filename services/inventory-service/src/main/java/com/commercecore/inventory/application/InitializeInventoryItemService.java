package com.commercecore.inventory.application;

import java.time.Instant;
import java.util.UUID;

import com.commercecore.inventory.infrastructure.persistence.InventoryItem;
import com.commercecore.inventory.infrastructure.persistence.InventoryItemRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InitializeInventoryItemService {

    private final InventoryItemRepository inventoryItemRepository;

    public InitializeInventoryItemService(InventoryItemRepository inventoryItemRepository) {
        this.inventoryItemRepository = inventoryItemRepository;
    }

    @Transactional
    public InventoryItem initialize(InitializeInventoryItemCommand command) {
        if (command == null || command.productId() == null) {
            throw new InvalidInventoryInputException("Initialization command and product ID are required");
        }
        if (command.initialOnHandQuantity() < 0) {
            throw new InvalidInventoryInputException("Initial on-hand quantity must be nonnegative");
        }
        if (inventoryItemRepository.findByProductId(command.productId()).isPresent()) {
            throw new InventoryItemAlreadyExistsException(command.productId());
        }
        Instant now = Instant.now();
        return inventoryItemRepository.saveAndFlush(new InventoryItem(UUID.randomUUID(), command.productId(),
                command.initialOnHandQuantity(), 0, now, now));
    }
}
