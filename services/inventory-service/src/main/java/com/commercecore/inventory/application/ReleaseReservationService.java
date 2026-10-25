package com.commercecore.inventory.application;

import java.util.UUID;

import com.commercecore.inventory.infrastructure.persistence.InventoryItem;
import com.commercecore.inventory.infrastructure.persistence.InventoryItemRepository;
import com.commercecore.inventory.infrastructure.persistence.InventoryReservation;
import com.commercecore.inventory.infrastructure.persistence.InventoryReservationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReleaseReservationService {

    private final InventoryItemRepository inventoryItemRepository;
    private final InventoryReservationRepository reservationRepository;

    public ReleaseReservationService(InventoryItemRepository inventoryItemRepository,
                                    InventoryReservationRepository reservationRepository) {
        this.inventoryItemRepository = inventoryItemRepository;
        this.reservationRepository = reservationRepository;
    }

    @Transactional
    public InventoryReservation release(UUID reservationId) {
        if (reservationId == null) {
            throw new InvalidInventoryInputException("Reservation ID is required");
        }
        InventoryReservation reservation = reservationRepository.findByIdForUpdate(reservationId)
                .orElseThrow(() -> new ReservationNotFoundException(reservationId));
        InventoryItem item = inventoryItemRepository.findByProductIdForUpdate(reservation.getProductId())
                .orElseThrow(() -> new InventoryItemNotFoundException(reservation.getProductId()));
        reservation.release();
        item.release(reservation.getQuantity());
        inventoryItemRepository.save(item);
        return reservationRepository.saveAndFlush(reservation);
    }
}
