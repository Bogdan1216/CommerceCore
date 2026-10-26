package com.commercecore.notification.infrastructure.persistence;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.commercecore.notification.application.CheckoutCompletedEvent;
import com.commercecore.notification.application.NotificationEventConflictException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
public class NotificationStore {
    public record Claim(CheckoutCompletedEvent event, UUID token, int attemptCount) { }
    private static final int MAX_ATTEMPTS = 10;
    private final JdbcTemplate jdbc;
    private final Counter accepted;

    public NotificationStore(JdbcTemplate jdbc, MeterRegistry meters) {
        this.jdbc = jdbc;
        accepted = meters.counter("commercecore.notifications.accepted");
    }

    @Transactional
    public void accept(CheckoutCompletedEvent event) {
        int inserted = jdbc.update("""
                INSERT INTO notification.order_confirmations(id, checkout_id, order_id, customer_id, occurred_at)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, event.eventId(), event.checkoutId(), event.orderId(), event.customerId(), Timestamp.from(event.occurredAt()));
        if (inserted == 1) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() { accepted.increment(); }
            });
            return;
        }
        List<CheckoutCompletedEvent> stored = jdbc.query("""
                SELECT * FROM notification.order_confirmations WHERE id = ?
                """, (row, index) -> new CheckoutCompletedEvent(row.getObject("id", UUID.class),
                row.getObject("checkout_id", UUID.class), row.getObject("order_id", UUID.class),
                row.getObject("customer_id", UUID.class), row.getTimestamp("occurred_at").toInstant()), event.eventId());
        if (stored.isEmpty() || !stored.getFirst().equals(event)) {
            throw new NotificationEventConflictException();
        }
    }

    @Transactional
    public Optional<Claim> claimDue() {
        jdbc.update("""
                UPDATE notification.order_confirmations SET status = 'FAILED', claim_token = NULL,
                    last_error = 'Delivery attempts exhausted'
                WHERE status = 'PENDING' AND next_attempt_at <= CURRENT_TIMESTAMP AND attempt_count >= ?
                """, MAX_ATTEMPTS);
        List<Claim> due = jdbc.query("""
                SELECT * FROM notification.order_confirmations WHERE status = 'PENDING'
                    AND next_attempt_at <= CURRENT_TIMESTAMP AND attempt_count < ?
                ORDER BY next_attempt_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
                """, (row, index) -> new Claim(new CheckoutCompletedEvent(row.getObject("id", UUID.class),
                row.getObject("checkout_id", UUID.class), row.getObject("order_id", UUID.class),
                row.getObject("customer_id", UUID.class), row.getTimestamp("occurred_at").toInstant()),
                UUID.randomUUID(), row.getInt("attempt_count") + 1), MAX_ATTEMPTS);
        if (due.isEmpty()) return Optional.empty();
        Claim claim = due.getFirst();
        // Lease exceeds bounded contact/token HTTP and ordinary SMTP command timeouts.
        jdbc.update("""
                UPDATE notification.order_confirmations SET claim_token = ?, attempt_count = ?,
                    next_attempt_at = CURRENT_TIMESTAMP + interval '120 seconds' WHERE id = ?
                """, claim.token(), claim.attemptCount(), claim.event().eventId());
        return Optional.of(claim);
    }

    @Transactional
    public boolean sent(Claim claim) {
        return jdbc.update("""
                UPDATE notification.order_confirmations SET status = 'SENT', claim_token = NULL,
                    sent_at = CURRENT_TIMESTAMP, last_error = NULL
                WHERE id = ? AND status = 'PENDING' AND claim_token = ?
                """, claim.event().eventId(), claim.token()) == 1;
    }

    @Transactional
    public boolean failed(Claim claim, String safeDiagnostic, boolean retryable) {
        boolean retry = retryable && claim.attemptCount() < MAX_ATTEMPTS;
        long delay = Math.min(300, 5L << Math.min(6, claim.attemptCount() - 1));
        return jdbc.update("""
                UPDATE notification.order_confirmations SET status = ?, claim_token = NULL, last_error = ?,
                    next_attempt_at = CURRENT_TIMESTAMP + (? * interval '1 second')
                WHERE id = ? AND status = 'PENDING' AND claim_token = ?
                """, retry ? "PENDING" : "FAILED", safeDiagnostic.substring(0, Math.min(160, safeDiagnostic.length())),
                delay, claim.event().eventId(), claim.token()) == 1;
    }
}
