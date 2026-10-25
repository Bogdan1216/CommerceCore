package com.commercecore.payment.infrastructure.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class PaymentOutboxStore {
    public record Claim(UUID eventId, UUID checkoutId, UUID paymentAttemptId, UUID orderId,
                        UUID token, int attemptCount) { }
    private static final int MAX_ATTEMPTS = 10;
    private final JdbcTemplate jdbc;

    public PaymentOutboxStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueSuccess(PaymentAttempt attempt) {
        if (attempt.getCheckoutId() == null) {
            return;
        }
        jdbc.update("""
                INSERT INTO payment.payment_outbox(id, event_key, event_type, checkout_id, payment_attempt_id, order_id)
                VALUES (?, ?, 'PAYMENT_SUCCEEDED', ?, ?, ?) ON CONFLICT (event_key) DO NOTHING
                """, attempt.getId(), "payment-succeeded-" + attempt.getId(), attempt.getCheckoutId(),
                attempt.getId(), attempt.getOrderId());
    }

    @Transactional
    public Optional<Claim> claimDue() {
        jdbc.update("""
                UPDATE payment.payment_outbox SET status = 'FAILED', claim_token = NULL,
                    last_error = 'Delivery attempts exhausted'
                WHERE status = 'PENDING' AND next_attempt_at <= CURRENT_TIMESTAMP AND attempt_count >= ?
                """, MAX_ATTEMPTS);
        List<Claim> due = jdbc.query("""
                SELECT * FROM payment.payment_outbox WHERE status = 'PENDING'
                    AND next_attempt_at <= CURRENT_TIMESTAMP AND attempt_count < ?
                ORDER BY next_attempt_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
                """, (row, index) -> new Claim(row.getObject("id", UUID.class),
                row.getObject("checkout_id", UUID.class), row.getObject("payment_attempt_id", UUID.class),
                row.getObject("order_id", UUID.class), UUID.randomUUID(), row.getInt("attempt_count") + 1), MAX_ATTEMPTS);
        if (due.isEmpty()) {
            return Optional.empty();
        }
        Claim claim = due.getFirst();
        // next_attempt_at doubles as the crash-recovery lease, longer than the bounded HTTP timeout.
        jdbc.update("""
                UPDATE payment.payment_outbox SET claim_token = ?, attempt_count = ?,
                    next_attempt_at = CURRENT_TIMESTAMP + interval '60 seconds' WHERE id = ?
                """, claim.token(), claim.attemptCount(), claim.eventId());
        return Optional.of(claim);
    }

    @Transactional
    public boolean delivered(Claim claim) {
        return jdbc.update("""
                UPDATE payment.payment_outbox SET status = 'DELIVERED', claim_token = NULL,
                    delivered_at = CURRENT_TIMESTAMP, last_error = NULL
                WHERE id = ? AND status = 'PENDING' AND claim_token = ?
                """, claim.eventId(), claim.token()) == 1;
    }

    @Transactional
    public boolean failed(Claim claim, String safeDiagnostic, boolean retryable) {
        String diagnostic = safeDiagnostic.substring(0, Math.min(160, safeDiagnostic.length()));
        boolean retry = retryable && claim.attemptCount() < MAX_ATTEMPTS;
        long delaySeconds = Math.min(300, 5L << Math.min(6, claim.attemptCount() - 1));
        return jdbc.update("""
                UPDATE payment.payment_outbox SET status = ?, claim_token = NULL, last_error = ?,
                    next_attempt_at = CURRENT_TIMESTAMP + (? * interval '1 second')
                WHERE id = ? AND status = 'PENDING' AND claim_token = ?
                """, retry ? "PENDING" : "FAILED", diagnostic, delaySeconds, claim.eventId(), claim.token()) == 1;
    }
}
