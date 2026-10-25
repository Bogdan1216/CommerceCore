package com.commercecore.inventory.infrastructure.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.commercecore.inventory.domain.InvalidStockAdjustmentException;
import com.commercecore.inventory.domain.InvalidStockReservationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "inventory_items", schema = "inventory")
public class InventoryItem {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "product_id", nullable = false, unique = true)
    private UUID productId;

    @Column(name = "on_hand_quantity", nullable = false)
    private int onHandQuantity;

    @Column(name = "reserved_quantity", nullable = false)
    private int reservedQuantity;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected InventoryItem() {
        // Required for JPA field-based hydration.
    }

    public InventoryItem(UUID id, UUID productId, int onHandQuantity, int reservedQuantity,
                         Instant createdAt, Instant updatedAt) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.productId = Objects.requireNonNull(productId, "productId must not be null");
        if (onHandQuantity < 0 || reservedQuantity < 0 || reservedQuantity > onHandQuantity) {
            throw new IllegalArgumentException("Quantities must satisfy 0 <= reservedQuantity <= onHandQuantity");
        }
        this.onHandQuantity = onHandQuantity;
        this.reservedQuantity = reservedQuantity;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    public void adjustOnHandQuantity(int quantityDelta) {
        int newOnHandQuantity;
        try {
            newOnHandQuantity = Math.addExact(onHandQuantity, quantityDelta);
        } catch (ArithmeticException exception) {
            throw new InvalidStockAdjustmentException("Adjusted on-hand quantity exceeds the integer range", exception);
        }
        if (newOnHandQuantity < 0 || newOnHandQuantity < reservedQuantity) {
            throw new InvalidStockAdjustmentException(
                    "Adjusted on-hand quantity must be nonnegative and cover reserved stock");
        }
        onHandQuantity = newOnHandQuantity;
        updatedAt = Instant.now();
    }

    public void reserve(int quantity) {
        requirePositiveQuantity(quantity);
        if (quantity > onHandQuantity - reservedQuantity) {
            throw new InvalidStockReservationException("Insufficient available stock for reservation");
        }
        reservedQuantity = Math.addExact(reservedQuantity, quantity);
        updatedAt = Instant.now();
    }

    public void release(int quantity) {
        requireReservedQuantity(quantity);
        reservedQuantity = Math.subtractExact(reservedQuantity, quantity);
        updatedAt = Instant.now();
    }

    public void commitReserved(int quantity) {
        requireReservedQuantity(quantity);
        reservedQuantity = Math.subtractExact(reservedQuantity, quantity);
        onHandQuantity = Math.subtractExact(onHandQuantity, quantity);
        updatedAt = Instant.now();
    }

    private void requireReservedQuantity(int quantity) {
        requirePositiveQuantity(quantity);
        if (quantity > reservedQuantity) {
            throw new InvalidStockReservationException("Quantity exceeds currently reserved stock");
        }
    }

    private void requirePositiveQuantity(int quantity) {
        if (quantity <= 0) {
            throw new InvalidStockReservationException("Reservation quantity must be positive");
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getProductId() {
        return productId;
    }

    public int getOnHandQuantity() {
        return onHandQuantity;
    }

    public int getReservedQuantity() {
        return reservedQuantity;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
