package com.commercecore.inventory.application;

import java.time.Instant;
import java.util.UUID;

import com.commercecore.inventory.infrastructure.persistence.InventoryItem;
import com.commercecore.inventory.infrastructure.persistence.InventoryItemRepository;
import com.commercecore.inventory.infrastructure.persistence.InventoryReservation;
import com.commercecore.inventory.infrastructure.persistence.InventoryReservationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReserveStockService {

    private final InventoryItemRepository inventoryItemRepository;
    private final InventoryReservationRepository reservationRepository;

    public ReserveStockService(InventoryItemRepository inventoryItemRepository,
                               InventoryReservationRepository reservationRepository) {
        this.inventoryItemRepository = inventoryItemRepository;
        this.reservationRepository = reservationRepository;
    }

    @Transactional
    public InventoryReservation reserve(ReserveStockCommand command) {
        if (command == null || command.productId() == null || command.quantity() <= 0) {
            throw new InvalidInventoryInputException("Product ID and a positive reservation quantity are required");
        }
        InventoryItem item = inventoryItemRepository.findByProductIdForUpdate(command.productId())
                .orElseThrow(() -> new InventoryItemNotFoundException(command.productId()));
        item.reserve(command.quantity());
        Instant now = Instant.now();
        inventoryItemRepository.save(item);
        return reservationRepository.saveAndFlush(new InventoryReservation(UUID.randomUUID(), command.productId(),
                command.quantity(), now, now));
    }
}
