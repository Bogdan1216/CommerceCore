package com.commercecore.order.infrastructure.persistence;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.commercecore.order.domain.InvalidOrderInputException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "order_items", schema = "orders")
public class OrderItem {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, updatable = false)
    private Order order;

    @Column(name = "product_id", nullable = false, updatable = false)
    private UUID productId;

    @Column(name = "product_name", nullable = false, length = 180, updatable = false)
    private String productName;

    @Column(name = "unit_price", nullable = false, precision = 19, scale = 4, updatable = false)
    private BigDecimal unitPrice;

    @Column(name = "quantity", nullable = false, updatable = false)
    private int quantity;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected OrderItem() {
        // Required for JPA field-based hydration.
    }

    public OrderItem(UUID id, UUID productId, String productName, BigDecimal unitPrice, int quantity, Instant createdAt) {
        if (productId == null || productName == null || productName.isBlank() || productName.length() > 180) {
            throw new InvalidOrderInputException("Product ID and a nonblank product name of at most 180 characters are required");
        }
        if (quantity <= 0) {
            throw new InvalidOrderInputException("Order item quantity must be positive");
        }
        requireExactUnitPrice(unitPrice);
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.productId = productId;
        this.productName = productName;
        this.unitPrice = unitPrice;
        this.quantity = quantity;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    private void requireExactUnitPrice(BigDecimal price) {
        if (price == null || price.compareTo(BigDecimal.ZERO) < 0) {
            throw new InvalidOrderInputException("Unit price must be present and nonnegative");
        }
        try {
            if (price.setScale(4, RoundingMode.UNNECESSARY).precision() > 19) {
                throw new InvalidOrderInputException("Unit price must fit NUMERIC(19,4) exactly");
            }
        } catch (ArithmeticException exception) {
            throw new InvalidOrderInputException("Unit price must fit NUMERIC(19,4) without rounding", exception);
        }
    }

    void attachTo(Order order) {
        if (this.order != null) {
            throw new InvalidOrderInputException("An order item snapshot cannot be shared between orders");
        }
        this.order = Objects.requireNonNull(order, "order must not be null");
    }

    public BigDecimal getLineTotal() {
        return unitPrice.multiply(BigDecimal.valueOf(quantity));
    }

    public UUID getId() {
        return id;
    }

    public UUID getProductId() {
        return productId;
    }

    public String getProductName() {
        return productName;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }

    public int getQuantity() {
        return quantity;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
