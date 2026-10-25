package com.commercecore.inventory.api;

import java.util.UUID;

import com.commercecore.inventory.application.EnsureReservationService;
import com.commercecore.inventory.application.ReserveStockCommand;
import com.commercecore.inventory.infrastructure.persistence.InventoryReservation;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1/inventory-reservations")
public class InternalReservationController {
    private final EnsureReservationService service;

    public InternalReservationController(EnsureReservationService service) {
        this.service = service;
    }

    @PutMapping("/{reservationId}")
    public ReservationResponse ensure(@PathVariable UUID reservationId, @Valid @RequestBody ReserveStockRequest request) {
        InventoryReservation reservation = service.ensure(reservationId,
                new ReserveStockCommand(request.productId(), request.quantity()));
        return new ReservationResponse(reservation.getId(), reservation.getProductId(), reservation.getQuantity(),
                reservation.getStatus(), reservation.getCreatedAt(), reservation.getUpdatedAt());
    }

    @PutMapping("/{reservationId}/release")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void release(@PathVariable UUID reservationId) {
        service.release(reservationId);
    }

    @PutMapping("/{reservationId}/commit")
    public ReservationResponse commit(@PathVariable UUID reservationId, @Valid @RequestBody ReserveStockRequest request) {
        InventoryReservation reservation = service.commit(reservationId,
                new ReserveStockCommand(request.productId(), request.quantity()));
        return new ReservationResponse(reservation.getId(), reservation.getProductId(), reservation.getQuantity(),
                reservation.getStatus(), reservation.getCreatedAt(), reservation.getUpdatedAt());
    }
}
