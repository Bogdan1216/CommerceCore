package com.commercecore.inventory.application;

import java.time.Instant;
import java.util.UUID;

import com.commercecore.inventory.domain.ReservationStatus;
import com.commercecore.inventory.infrastructure.persistence.InventoryItem;
import com.commercecore.inventory.infrastructure.persistence.InventoryItemRepository;
import com.commercecore.inventory.infrastructure.persistence.InventoryReservation;
import com.commercecore.inventory.infrastructure.persistence.InventoryReservationRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EnsureReservationService {
    private final JdbcTemplate jdbc;
    private final InventoryReservationRepository reservations;
    private final InventoryItemRepository items;

    public EnsureReservationService(JdbcTemplate jdbc, InventoryReservationRepository reservations,
            InventoryItemRepository items) {
        this.jdbc = jdbc;
        this.reservations = reservations;
        this.items = items;
    }

    @Transactional
    public InventoryReservation ensure(UUID reservationId, ReserveStockCommand command) {
        if (reservationId == null || command == null || command.productId() == null || command.quantity() <= 0) {
            throw new InvalidInventoryInputException("Reservation ID, product ID and positive quantity are required");
        }
        lockIdentity(reservationId);
        if (jdbc.queryForObject("SELECT count(*) FROM inventory.cancelled_reservation_ids WHERE reservation_id = ?",
                Long.class, reservationId) != 0) {
            throw new ReservationIdentityConflictException();
        }
        InventoryReservation existing = reservations.findByIdForUpdate(reservationId).orElse(null);
        if (existing != null) {
            if (!existing.getProductId().equals(command.productId()) || existing.getQuantity() != command.quantity()) {
                throw new ReservationIdentityConflictException();
            }
            return existing;
        }
        InventoryItem item = items.findByProductIdForUpdate(command.productId())
                .orElseThrow(() -> new InventoryItemNotFoundException(command.productId()));
        item.reserve(command.quantity());
        Instant now = Instant.now();
        return reservations.saveAndFlush(new InventoryReservation(reservationId, command.productId(),
                command.quantity(), now, now));
    }

    @Transactional
    public void release(UUID reservationId) {
        if (reservationId == null) {
            throw new InvalidInventoryInputException("Reservation ID is required");
        }
        lockIdentity(reservationId);
        InventoryReservation reservation = reservations.findByIdForUpdate(reservationId).orElse(null);
        if (reservation == null) {
            jdbc.update("INSERT INTO inventory.cancelled_reservation_ids(reservation_id) VALUES (?) ON CONFLICT DO NOTHING",
                    reservationId);
            return;
        }
        if (reservation.getStatus() == ReservationStatus.RELEASED) {
            return;
        }
        InventoryItem item = items.findByProductIdForUpdate(reservation.getProductId())
                .orElseThrow(() -> new InventoryItemNotFoundException(reservation.getProductId()));
        reservation.release();
        item.release(reservation.getQuantity());
        reservations.saveAndFlush(reservation);
    }

    @Transactional
    public InventoryReservation commit(UUID reservationId, ReserveStockCommand expected) {
        if (reservationId == null || expected == null || expected.productId() == null || expected.quantity() <= 0) {
            throw new InvalidInventoryInputException("Reservation ID and expected product/quantity are required");
        }
        lockIdentity(reservationId);
        InventoryReservation reservation = reservations.findByIdForUpdate(reservationId)
                .orElseThrow(() -> new ReservationNotFoundException(reservationId));
        if (!reservation.getProductId().equals(expected.productId())
                || reservation.getQuantity() != expected.quantity()) {
            throw new ReservationIdentityConflictException();
        }
        if (reservation.getStatus() == ReservationStatus.COMMITTED) {
            return reservation;
        }
        InventoryItem item = items.findByProductIdForUpdate(reservation.getProductId())
                .orElseThrow(() -> new InventoryItemNotFoundException(reservation.getProductId()));
        reservation.commit();
        item.commitReserved(reservation.getQuantity());
        return reservations.saveAndFlush(reservation);
    }

    private void lockIdentity(UUID reservationId) {
        // An absent reservation cannot be row-locked. This transaction-only identity lock also fences cancellation.
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                row -> { }, reservationId.toString());
    }
}
