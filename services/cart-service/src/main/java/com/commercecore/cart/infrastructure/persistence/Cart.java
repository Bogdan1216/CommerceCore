package com.commercecore.cart.infrastructure.persistence;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.commercecore.cart.domain.CartConsumptionConflictException;
import com.commercecore.cart.domain.CartItemNotFoundException;
import com.commercecore.cart.domain.CartItemLimitExceededException;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

@Entity
@Table(name = "carts", schema = "cart")
public class Cart {
    private static final int MAX_ITEMS = 100;

    @Column(name = "owner_user_id", nullable = false, updatable = false)
    private UUID ownerUserId;

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @OneToMany(mappedBy = "cart", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<CartItem> items = new ArrayList<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Cart() {
        // Required for JPA field-based hydration.
    }

    public Cart(UUID ownerUserId, UUID id, Instant createdAt, Instant updatedAt) {
        this.ownerUserId = Objects.requireNonNull(ownerUserId, "Customer identity is required");
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    public void addItem(UUID productId, int quantity) {
        Objects.requireNonNull(productId, "productId must not be null");
        CartItem existing = items.stream().filter(item -> item.getProductId().equals(productId)).findFirst().orElse(null);
        if (existing == null) {
            if (items.size() >= MAX_ITEMS) {
                throw new CartItemLimitExceededException(MAX_ITEMS);
            }
            Instant now = Instant.now();
            items.add(new CartItem(UUID.randomUUID(), this, productId, quantity, now, now));
        } else {
            existing.increaseQuantity(quantity);
        }
        updatedAt = Instant.now();
    }

    public void changeItemQuantity(UUID productId, int quantity) {
        requireItem(productId).changeQuantity(quantity);
        updatedAt = Instant.now();
    }

    public void removeItem(UUID productId) {
        items.remove(requireItem(productId));
        updatedAt = Instant.now();
    }

    public void consumePurchasedQuantity(UUID productId, int quantity, UUID revision) {
        CartItem item = items.stream().filter(line -> line.getProductId().equals(productId)).findFirst()
                .orElse(null);
        // Edited lines represent newer customer intent. Legacy snapshots cannot prove lineage either.
        if (item == null || revision == null || !revision.equals(item.getRevision())) {
            return;
        }
        if (quantity <= 0 || item.getQuantity() < quantity) {
            throw new CartConsumptionConflictException();
        }
        if (item.getQuantity() == quantity) {
            items.remove(item);
        } else {
            item.changeQuantity(item.getQuantity() - quantity);
        }
        updatedAt = Instant.now();
    }

    private CartItem requireItem(UUID productId) {
        return items.stream().filter(item -> item.getProductId().equals(productId)).findFirst()
                .orElseThrow(() -> new CartItemNotFoundException(id, productId));
    }

    public UUID getOwnerUserId() {
        return ownerUserId;
    }

    public UUID getId() {
        return id;
    }

    public List<CartItem> getItems() {
        return items.stream().sorted(Comparator.comparing(CartItem::getCreatedAt)
                .thenComparing(item -> item.getId().toString())).toList();
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
