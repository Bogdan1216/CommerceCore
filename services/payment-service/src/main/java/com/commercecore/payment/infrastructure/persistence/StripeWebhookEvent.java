package com.commercecore.payment.infrastructure.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "stripe_webhook_events", schema = "payment")
public class StripeWebhookEvent {

    @Id
    @Column(name = "event_id", length = 255, updatable = false)
    private String id;

    @Column(name = "event_type", nullable = false, length = 255, updatable = false)
    private String type;

    @Column(name = "payment_attempt_id", nullable = false, updatable = false)
    private UUID paymentAttemptId;

    @Column(name = "processed_at", nullable = false, updatable = false)
    private Instant processedAt;

    protected StripeWebhookEvent() {
        // Required for JPA field-based hydration.
    }

    public String getType() {
        return type;
    }

    public UUID getPaymentAttemptId() {
        return paymentAttemptId;
    }
}
