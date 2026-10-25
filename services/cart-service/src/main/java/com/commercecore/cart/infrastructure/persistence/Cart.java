package com.commercecore.cart.infrastructure.persistence;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.commercecore.cart.domain.CartItemNotFoundException;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

@Entity
@Table(name = "carts", schema = "cart")
public class Cart {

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

    public Cart(UUID id, Instant createdAt, Instant updatedAt) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    public void addItem(UUID productId, int quantity) {
        Objects.requireNonNull(productId, "productId must not be null");
        CartItem existing = items.stream().filter(item -> item.getProductId().equals(productId)).findFirst().orElse(null);
        if (existing == null) {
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

    private CartItem requireItem(UUID productId) {
        return items.stream().filter(item -> item.getProductId().equals(productId)).findFirst()
                .orElseThrow(() -> new CartItemNotFoundException(id, productId));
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
