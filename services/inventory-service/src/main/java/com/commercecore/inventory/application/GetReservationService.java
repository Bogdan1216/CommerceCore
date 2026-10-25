package com.commercecore.inventory.application;

import java.util.UUID;

import com.commercecore.inventory.infrastructure.persistence.InventoryReservation;
import com.commercecore.inventory.infrastructure.persistence.InventoryReservationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GetReservationService {

    private final InventoryReservationRepository reservationRepository;

    public GetReservationService(InventoryReservationRepository reservationRepository) {
        this.reservationRepository = reservationRepository;
    }

    @Transactional(readOnly = true)
    public InventoryReservation get(UUID reservationId) {
        if (reservationId == null) {
            throw new InvalidInventoryInputException("Reservation ID is required");
        }
        return reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ReservationNotFoundException(reservationId));
    }
}
