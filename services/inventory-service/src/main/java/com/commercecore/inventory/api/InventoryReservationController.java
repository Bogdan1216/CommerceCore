package com.commercecore.inventory.api;

import java.net.URI;
import java.util.UUID;

import com.commercecore.inventory.application.CommitReservationService;
import com.commercecore.inventory.application.GetReservationService;
import com.commercecore.inventory.application.ReleaseReservationService;
import com.commercecore.inventory.application.ReserveStockCommand;
import com.commercecore.inventory.application.ReserveStockService;
import com.commercecore.inventory.infrastructure.persistence.InventoryReservation;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/inventory-reservations")
public class InventoryReservationController {

    private final ReserveStockService reserveStockService;
    private final ReleaseReservationService releaseReservationService;
    private final CommitReservationService commitReservationService;
    private final GetReservationService getReservationService;

    public InventoryReservationController(ReserveStockService reserveStockService,
                                          ReleaseReservationService releaseReservationService,
                                          CommitReservationService commitReservationService,
                                          GetReservationService getReservationService) {
        this.reserveStockService = reserveStockService;
        this.releaseReservationService = releaseReservationService;
        this.commitReservationService = commitReservationService;
        this.getReservationService = getReservationService;
    }

    @PostMapping
    public ResponseEntity<ReservationResponse> reserve(@Valid @RequestBody ReserveStockRequest request) {
        InventoryReservation reservation = reserveStockService.reserve(
                new ReserveStockCommand(request.productId(), request.quantity()));
        return ResponseEntity.created(URI.create("/api/v1/inventory-reservations/" + reservation.getId()))
                .body(toResponse(reservation));
    }

    @GetMapping("/{reservationId}")
    public ReservationResponse get(@PathVariable("reservationId") UUID reservationId) {
        return toResponse(getReservationService.get(reservationId));
    }

    @PostMapping("/{reservationId}/release")
    public ReservationResponse release(@PathVariable("reservationId") UUID reservationId) {
        return toResponse(releaseReservationService.release(reservationId));
    }

    @PostMapping("/{reservationId}/commit")
    public ReservationResponse commit(@PathVariable("reservationId") UUID reservationId) {
        return toResponse(commitReservationService.commit(reservationId));
    }

    private ReservationResponse toResponse(InventoryReservation reservation) {
        return new ReservationResponse(reservation.getId(), reservation.getProductId(), reservation.getQuantity(),
                reservation.getStatus(), reservation.getCreatedAt(), reservation.getUpdatedAt());
    }
}
