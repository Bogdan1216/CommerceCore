package com.commercecore.order.infrastructure.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.commercecore.order.domain.InvalidOrderInputException;
import com.commercecore.order.domain.InvalidOrderStateException;
import com.commercecore.order.domain.OrderStatus;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

@Entity
@Table(name = "orders", schema = "orders")
public class Order {

    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "checkout_id", updatable = false, unique = true)
    private UUID checkoutId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private OrderStatus status;

    @Column(name = "currency", nullable = false, length = 3, columnDefinition = "char(3)", updatable = false)
    private String currency;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL)
    private List<OrderItem> items = new ArrayList<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Order() {
        // Required for JPA field-based hydration.
    }

    public Order(UUID customerId, UUID id, String currency, List<OrderItem> items, Instant createdAt, Instant updatedAt) {
        this(customerId, id, null, currency, items, createdAt, updatedAt);
    }

    public Order(UUID customerId, UUID id, UUID checkoutId, String currency, List<OrderItem> items, Instant createdAt, Instant updatedAt) {
        if (currency == null || !currency.matches("[A-Z]{3}")) {
            throw new InvalidOrderInputException("Currency must contain exactly three uppercase ASCII letters");
        }
        if (items == null || items.isEmpty()) {
            throw new InvalidOrderInputException("An order must contain at least one item snapshot");
        }
        Set<UUID> productIds = new HashSet<>();
        for (OrderItem item : items) {
            if (item == null || !productIds.add(item.getProductId())) {
                throw new InvalidOrderInputException("Order items must be present and product IDs must be unique");
            }
        }
        this.customerId = Objects.requireNonNull(customerId, "Customer identity is required");
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.checkoutId = checkoutId;
        this.status = OrderStatus.CREATED;
        this.currency = currency;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        this.items = new ArrayList<>(items);
        this.items.forEach(item -> item.attachTo(this));
    }

    public void cancel() {
        if (checkoutId != null) {
            throw new InvalidOrderStateException("Checkout orders require coordinated cancellation");
        }
        if (status != OrderStatus.CREATED) {
            throw new InvalidOrderStateException("Only a created order can be cancelled");
        }
        status = OrderStatus.CANCELLED;
        updatedAt = Instant.now();
    }

    public void markPaid() {
        if (status != OrderStatus.CREATED) {
            throw new InvalidOrderStateException("Only a created order can become paid");
        }
        status = OrderStatus.PAID;
        updatedAt = Instant.now();
    }

    public BigDecimal getTotalAmount() {
        return items.stream().map(OrderItem::getLineTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public UUID getId() {
        return id;
    }

    public UUID getCheckoutId() {
        return checkoutId;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public String getCurrency() {
        return currency;
    }

    public List<OrderItem> getItems() {
        return items.stream().sorted(Comparator.comparing(OrderItem::getCreatedAt)
                .thenComparing(item -> item.getId().toString())).toList();
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
