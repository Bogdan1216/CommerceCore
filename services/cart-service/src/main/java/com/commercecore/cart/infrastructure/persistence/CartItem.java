package com.commercecore.cart.infrastructure.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.commercecore.cart.domain.InvalidCartQuantityException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "cart_items", schema = "cart")
public class CartItem {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "cart_id", nullable = false, updatable = false)
    private Cart cart;

    @Column(name = "product_id", nullable = false, updatable = false)
    private UUID productId;

    @Column(name = "quantity", nullable = false)
    private int quantity;

    @Column(name = "revision", nullable = false)
    private UUID revision;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CartItem() {
        // Required for JPA field-based hydration.
    }

    CartItem(UUID id, Cart cart, UUID productId, int quantity, Instant createdAt, Instant updatedAt) {
        requirePositiveQuantity(quantity);
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.cart = Objects.requireNonNull(cart, "cart must not be null");
        this.productId = Objects.requireNonNull(productId, "productId must not be null");
        this.quantity = quantity;
        this.revision = UUID.randomUUID();
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    void increaseQuantity(int quantity) {
        requirePositiveQuantity(quantity);
        int increasedQuantity;
        try {
            increasedQuantity = Math.addExact(this.quantity, quantity);
        } catch (ArithmeticException exception) {
            throw new InvalidCartQuantityException("Cart item quantity exceeds the integer range", exception);
        }
        changeQuantity(increasedQuantity);
    }

    void changeQuantity(int quantity) {
        requirePositiveQuantity(quantity);
        this.quantity = quantity;
        this.revision = UUID.randomUUID();
        this.updatedAt = Instant.now();
    }

    private void requirePositiveQuantity(int quantity) {
        if (quantity <= 0) {
            throw new InvalidCartQuantityException("Cart item quantity must be positive");
        }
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

    public UUID getRevision() {
        return revision;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
