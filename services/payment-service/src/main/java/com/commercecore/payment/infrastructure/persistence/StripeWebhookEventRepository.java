package com.commercecore.payment.infrastructure.persistence;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StripeWebhookEventRepository extends JpaRepository<StripeWebhookEvent, String> {

    @Modifying
    @Query(value = """
            INSERT INTO payment.stripe_webhook_events (event_id, event_type, payment_attempt_id, processed_at)
            VALUES (:id, :type, :paymentId, :processedAt)
            """, nativeQuery = true)
    void insertProcessedEvent(@Param("id") String id, @Param("type") String type,
                              @Param("paymentId") UUID paymentId, @Param("processedAt") Instant processedAt);
}
