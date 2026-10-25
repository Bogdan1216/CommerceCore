package com.commercecore.inventory.infrastructure.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.commercecore.inventory.domain.InvalidReservationStateException;
import com.commercecore.inventory.domain.InvalidStockReservationException;
import com.commercecore.inventory.domain.ReservationStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "inventory_reservations", schema = "inventory")
public class InventoryReservation {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "product_id", nullable = false, updatable = false)
    private UUID productId;

    @Column(name = "quantity", nullable = false, updatable = false)
    private int quantity;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private ReservationStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected InventoryReservation() {
        // Required for JPA field-based hydration.
    }

    public InventoryReservation(UUID id, UUID productId, int quantity, Instant createdAt, Instant updatedAt) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.productId = Objects.requireNonNull(productId, "productId must not be null");
        if (quantity <= 0) {
            throw new InvalidStockReservationException("Reservation quantity must be positive");
        }
        this.quantity = quantity;
        this.status = ReservationStatus.ACTIVE;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    public void release() {
        transitionTo(ReservationStatus.RELEASED);
    }

    public void commit() {
        transitionTo(ReservationStatus.COMMITTED);
    }

    private void transitionTo(ReservationStatus nextStatus) {
        if (status != ReservationStatus.ACTIVE) {
            throw new InvalidReservationStateException("Only an ACTIVE reservation can be released or committed");
        }
        status = nextStatus;
        updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getProductId() {
        return productId;
    }

    public int getQuantity() {
        return quantity;
    }

    public ReservationStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
