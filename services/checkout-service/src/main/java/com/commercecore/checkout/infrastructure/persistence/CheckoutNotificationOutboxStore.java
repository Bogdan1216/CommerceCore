package com.commercecore.checkout.infrastructure.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class CheckoutNotificationOutboxStore {
    public record Claim(UUID eventId, UUID checkoutId, UUID orderId, UUID customerId, Instant occurredAt,
                        UUID token, int attemptCount) { }
    private static final int MAX_ATTEMPTS = 10;
    private final JdbcTemplate jdbc;

    public CheckoutNotificationOutboxStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueCompleted(UUID checkoutId) {
        // One current completion event per Checkout; its ID is stable across callback/delivery replay.
        int inserted = jdbc.update("""
                INSERT INTO checkout.notification_outbox(id, checkout_id, order_id, customer_id, occurred_at)
                SELECT id, id, order_id, customer_id, updated_at FROM checkout.checkout_sessions
                WHERE id = ? AND status = 'COMPLETED'
                """, checkoutId);
        if (inserted != 1) throw new IllegalStateException("A durable completed checkout is required for notification");
    }

    @Transactional
    public Optional<Claim> claimDue() {
        jdbc.update("""
                UPDATE checkout.notification_outbox SET status = 'FAILED', claim_token = NULL,
                    last_error = 'Delivery attempts exhausted'
                WHERE status = 'PENDING' AND next_attempt_at <= CURRENT_TIMESTAMP AND attempt_count >= ?
                """, MAX_ATTEMPTS);
        List<Claim> due = jdbc.query("""
                SELECT * FROM checkout.notification_outbox WHERE status = 'PENDING'
                    AND next_attempt_at <= CURRENT_TIMESTAMP AND attempt_count < ?
                ORDER BY next_attempt_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
                """, (row, index) -> new Claim(row.getObject("id", UUID.class), row.getObject("checkout_id", UUID.class),
                row.getObject("order_id", UUID.class), row.getObject("customer_id", UUID.class),
                row.getTimestamp("occurred_at").toInstant(), UUID.randomUUID(), row.getInt("attempt_count") + 1), MAX_ATTEMPTS);
        if (due.isEmpty()) return Optional.empty();
        Claim claim = due.getFirst();
        jdbc.update("""
                UPDATE checkout.notification_outbox SET claim_token = ?, attempt_count = ?,
                    next_attempt_at = CURRENT_TIMESTAMP + interval '120 seconds' WHERE id = ?
                """, claim.token(), claim.attemptCount(), claim.eventId());
        return Optional.of(claim);
    }

    @Transactional
    public boolean delivered(Claim claim) {
        return jdbc.update("""
                UPDATE checkout.notification_outbox SET status = 'DELIVERED', claim_token = NULL,
                    delivered_at = CURRENT_TIMESTAMP, last_error = NULL
                WHERE id = ? AND status = 'PENDING' AND claim_token = ?
                """, claim.eventId(), claim.token()) == 1;
    }

    @Transactional
    public boolean failed(Claim claim, String safeDiagnostic, boolean retryable) {
        boolean retry = retryable && claim.attemptCount() < MAX_ATTEMPTS;
        long delay = Math.min(300, 5L << Math.min(6, claim.attemptCount() - 1));
        return jdbc.update("""
                UPDATE checkout.notification_outbox SET status = ?, claim_token = NULL, last_error = ?,
                    next_attempt_at = CURRENT_TIMESTAMP + (? * interval '1 second')
                WHERE id = ? AND status = 'PENDING' AND claim_token = ?
                """, retry ? "PENDING" : "FAILED", safeDiagnostic.substring(0, Math.min(160, safeDiagnostic.length())),
                delay, claim.eventId(), claim.token()) == 1;
    }
}
