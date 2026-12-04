package com.commercecore.payment.infrastructure.persistence;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.commercecore.payment.domain.InvalidPaymentInputException;
import com.commercecore.payment.domain.InvalidPaymentStateException;
import com.commercecore.payment.domain.PaymentStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "payment_attempts", schema = "payment")
public class PaymentAttempt {

    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "checkout_id", updatable = false, unique = true)
    private UUID checkoutId;

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "amount", nullable = false, precision = 19, scale = 4, updatable = false)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, length = 3, columnDefinition = "char(3)", updatable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private PaymentStatus status;

    @Column(name = "stripe_payment_intent_id", length = 255, unique = true)
    private String stripePaymentIntentId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PaymentAttempt() {
        // Required for JPA field-based hydration.
    }

    public PaymentAttempt(UUID customerId, UUID id, UUID orderId, BigDecimal amount, String currency, Instant createdAt, Instant updatedAt) {
        this(customerId, id, null, orderId, amount, currency, createdAt, updatedAt);
    }

    public PaymentAttempt(UUID customerId, UUID id, UUID checkoutId, UUID orderId, BigDecimal amount, String currency,
            Instant createdAt, Instant updatedAt) {
        if (orderId == null) {
            throw new InvalidPaymentInputException("Order ID is required");
        }
        if (currency == null || !currency.matches("[A-Z]{3}")) {
            throw new InvalidPaymentInputException("Currency must contain exactly three uppercase ASCII letters");
        }
        requireExactPositiveAmount(amount);
        this.customerId = Objects.requireNonNull(customerId, "Customer identity is required");
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.checkoutId = checkoutId;
        this.orderId = orderId;
        this.amount = amount;
        this.currency = currency;
        this.status = PaymentStatus.PENDING;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    private void requireExactPositiveAmount(BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidPaymentInputException("Payment amount must be present and strictly positive");
        }
        try {
            if (amount.setScale(4, RoundingMode.UNNECESSARY).precision() > 19) {
                throw new InvalidPaymentInputException("Payment amount must fit NUMERIC(19,4) exactly");
            }
        } catch (ArithmeticException exception) {
            throw new InvalidPaymentInputException("Payment amount must fit NUMERIC(19,4) without rounding", exception);
        }
    }

    public void markSucceeded() {
        requirePending();
        status = PaymentStatus.SUCCEEDED;
        updatedAt = Instant.now();
    }

    public void recordVerifiedStripeSuccess() {
        if (status != PaymentStatus.SUCCEEDED) {
            status = PaymentStatus.SUCCEEDED;
            updatedAt = Instant.now();
        }
    }

    public void recordVerifiedStripeFailure() {
        // A decline is retryable on the same Intent; delayed failures cannot undo collected funds.
        if (status == PaymentStatus.PENDING) {
            markFailed();
        }
    }

    public void attachStripePaymentIntent(String paymentIntentId) {
        if (paymentIntentId == null || paymentIntentId.isBlank() || paymentIntentId.length() > 255) {
            throw new InvalidPaymentInputException("A nonblank Stripe PaymentIntent ID of at most 255 characters is required");
        }
        if (stripePaymentIntentId != null && !stripePaymentIntentId.equals(paymentIntentId)) {
            throw new InvalidPaymentStateException("Payment attempt is already linked to a different Stripe PaymentIntent");
        }
        if (stripePaymentIntentId == null) {
            stripePaymentIntentId = paymentIntentId;
            updatedAt = Instant.now();
        }
    }

    public String getStripePaymentIntentId() {
        return stripePaymentIntentId;
    }

    public void markFailed() {
        requirePending();
        status = PaymentStatus.FAILED;
        updatedAt = Instant.now();
    }

    private void requirePending() {
        if (status != PaymentStatus.PENDING) {
            throw new InvalidPaymentStateException("Only a pending payment attempt can transition to a terminal state");
        }
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public UUID getId() {
        return id;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public UUID getCheckoutId() {
        return checkoutId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public PaymentStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
