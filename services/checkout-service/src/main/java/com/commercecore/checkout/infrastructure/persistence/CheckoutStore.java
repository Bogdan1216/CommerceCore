package com.commercecore.checkout.infrastructure.persistence;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.commercecore.checkout.application.CheckoutConflictException;
import com.commercecore.checkout.application.CheckoutNotFoundException;
import com.commercecore.checkout.application.CheckoutUnavailableException;
import com.commercecore.checkout.domain.CheckoutLine;
import com.commercecore.checkout.domain.CheckoutSession;
import com.commercecore.checkout.domain.CheckoutStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class CheckoutStore {
    private static final Logger LOGGER = LoggerFactory.getLogger(CheckoutStore.class);
    private final JdbcTemplate jdbc;
    private final CheckoutNotificationOutboxStore notifications;
    private final Counter paymentPending;
    private final Counter completed;
    private final Counter unplannedRejected;

    public CheckoutStore(JdbcTemplate jdbc, MeterRegistry meters, CheckoutNotificationOutboxStore notifications) {
        this.jdbc = jdbc;
        this.notifications = notifications;
        paymentPending = meters.counter("commercecore.checkout.transitions", "transition", "payment_pending");
        completed = meters.counter("commercecore.checkout.transitions", "transition", "completed");
        unplannedRejected = meters.counter("commercecore.checkout.transitions", "transition", "unplanned_rejected");
    }

    @Transactional
    public CheckoutSession createOrLoad(String key, UUID cartId, UUID customerId) {
        jdbc.update("""
                INSERT INTO checkout.checkout_sessions(id, idempotency_key, cart_id, customer_id, status)
                VALUES (?, ?, ?, ?, 'CREATED') ON CONFLICT (idempotency_key) DO NOTHING
                """, UUID.randomUUID(), key, cartId, customerId);
        UUID id = jdbc.queryForObject("SELECT id FROM checkout.checkout_sessions WHERE idempotency_key = ?",
                UUID.class, key);
        CheckoutSession session = load(id);
        if (!session.cartId().equals(cartId) || !session.customerId().equals(customerId)) {
            throw new CheckoutConflictException("Idempotency-Key already identifies a different customer or cart");
        }
        return session;
    }

    @Transactional(readOnly = true)
    public CheckoutSession get(UUID id) {
        return load(id);
    }

    @Transactional
    public CheckoutSession plan(UUID id, List<CheckoutLine> lines, BigDecimal amount, String currency) {
        CheckoutSession current = lock(id);
        if (current.status() != CheckoutStatus.CREATED) {
            return current;
        }
        for (CheckoutLine line : lines) {
            jdbc.update("""
                    INSERT INTO checkout.checkout_lines(id, checkout_id, product_id, product_name,
                        unit_price, quantity, reservation_id, cart_item_revision) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, line.id(), id, line.productId(), line.productName(), line.unitPrice(), line.quantity(),
                    line.reservationId(), line.cartItemRevision());
        }
        jdbc.update("""
                UPDATE checkout.checkout_sessions SET status = 'PLANNED', amount = ?, currency = ?,
                    order_id = ?, payment_attempt_id = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?
                """, amount, currency, UUID.randomUUID(), UUID.randomUUID(), id);
        return load(id);
    }

    @Transactional
    public CheckoutSession markInventoryReserved(UUID id) {
        return advance(id, CheckoutStatus.PLANNED, CheckoutStatus.INVENTORY_RESERVED);
    }

    @Transactional
    public CheckoutSession markOrderCreated(UUID id) {
        return advance(id, CheckoutStatus.INVENTORY_RESERVED, CheckoutStatus.ORDER_CREATED);
    }

    @Transactional
    public CheckoutSession markPaymentPending(UUID id) {
        return advance(id, CheckoutStatus.ORDER_CREATED, CheckoutStatus.PAYMENT_PENDING);
    }

    @Transactional
    public CheckoutSession confirmPayment(UUID id, UUID paymentId, UUID orderId) {
        CheckoutSession current = lock(id);
        if (!Objects.equals(current.paymentAttemptId(), paymentId) || !Objects.equals(current.orderId(), orderId)) {
            throw new CheckoutConflictException("Payment confirmation identity does not match the checkout");
        }
        if (current.status() == CheckoutStatus.FULFILLMENT_REQUIRED) {
            return current;
        }
        if (current.status() == CheckoutStatus.ORDER_CREATED) {
            throw new CheckoutUnavailableException("Checkout initiation has not recorded payment pending yet");
        }
        if (current.status().progress() < CheckoutStatus.PAYMENT_PENDING.progress()) {
            setStatus(id, CheckoutStatus.FULFILLMENT_REQUIRED);
            return load(id);
        }
        if (current.status() == CheckoutStatus.PAYMENT_PENDING) {
            setStatus(id, CheckoutStatus.PAYMENT_CONFIRMED);
        }
        return load(id);
    }

    @Transactional
    public CheckoutSession markInventoryCommitted(UUID id) {
        return advance(id, CheckoutStatus.PAYMENT_CONFIRMED, CheckoutStatus.INVENTORY_COMMITTED);
    }

    @Transactional
    public CheckoutSession markOrderPaid(UUID id) {
        return advance(id, CheckoutStatus.INVENTORY_COMMITTED, CheckoutStatus.ORDER_PAID);
    }

    @Transactional
    public CheckoutSession markCompleted(UUID id) {
        return advance(id, CheckoutStatus.ORDER_PAID, CheckoutStatus.COMPLETED);
    }

    @Transactional
    public CheckoutSession markFulfillmentRequired(UUID id) {
        CheckoutSession current = lock(id);
        if (current.status() != CheckoutStatus.COMPLETED
                && current.status().progress() >= CheckoutStatus.PAYMENT_CONFIRMED.progress()) {
            setStatus(id, CheckoutStatus.FULFILLMENT_REQUIRED);
        }
        return load(id);
    }

    private CheckoutSession advance(UUID id, CheckoutStatus expected, CheckoutStatus next) {
        CheckoutSession current = lock(id);
        if (current.status() == expected) {
            setStatus(id, next);
            if (next == CheckoutStatus.PAYMENT_PENDING) recordAfterCommit(paymentPending, id, next);
            if (next == CheckoutStatus.COMPLETED) {
                notifications.enqueueCompleted(id);
                recordAfterCommit(completed, id, next);
            }
        } else if (current.status() != next && !isFurtherAlong(current.status(), next)) {
            throw new CheckoutConflictException("Checkout cannot continue from its current state");
        }
        return load(id);
    }

    @Transactional
    public void beginCompensation(UUID id) {
        CheckoutSession current = lock(id);
        if (current.status() == CheckoutStatus.PLANNED) {
            setStatus(id, CheckoutStatus.COMPENSATION_REQUIRED);
        } else if (current.status() != CheckoutStatus.COMPENSATION_REQUIRED && current.status() != CheckoutStatus.FAILED) {
            throw new CheckoutConflictException("Checkout advanced before compensation could start");
        }
    }

    @Transactional
    public void finishCompensation(UUID id) {
        if (lock(id).status() == CheckoutStatus.COMPENSATION_REQUIRED) {
            setStatus(id, CheckoutStatus.FAILED);
        }
    }

    @Transactional
    public void rejectUnplanned(UUID id) {
        if (lock(id).status() == CheckoutStatus.CREATED) {
            setStatus(id, CheckoutStatus.FAILED);
            recordAfterCommit(unplannedRejected, id, CheckoutStatus.FAILED);
        }
    }

    private void recordAfterCommit(Counter counter, UUID id, CheckoutStatus status) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                counter.increment();
                LOGGER.atInfo().addKeyValue("event", "checkout_transition_committed")
                        .addKeyValue("checkoutId", id).addKeyValue("state", status)
                        .log("Checkout transition committed");
            }
        });
    }

    private boolean isFurtherAlong(CheckoutStatus status, CheckoutStatus next) {
        return status.progress() > next.progress();
    }

    private void setStatus(UUID id, CheckoutStatus status) {
        jdbc.update("UPDATE checkout.checkout_sessions SET status = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                status.name(), id);
    }

    private CheckoutSession lock(UUID id) {
        if (jdbc.queryForList("SELECT id FROM checkout.checkout_sessions WHERE id = ? FOR UPDATE",
                UUID.class, id).isEmpty()) {
            throw new CheckoutNotFoundException("Checkout not found");
        }
        return load(id);
    }

    private CheckoutSession load(UUID id) {
        List<CheckoutSession> sessions = jdbc.query("SELECT * FROM checkout.checkout_sessions WHERE id = ?",
                (row, index) -> mapSession(row), id);
        if (sessions.isEmpty()) {
            throw new CheckoutNotFoundException("Checkout not found");
        }
        return sessions.getFirst();
    }

    private CheckoutSession mapSession(ResultSet row) throws SQLException {
        UUID id = row.getObject("id", UUID.class);
        List<CheckoutLine> lines = jdbc.query("""
                SELECT * FROM checkout.checkout_lines WHERE checkout_id = ? ORDER BY product_id
                """, (line, index) -> new CheckoutLine(line.getObject("id", UUID.class),
                line.getObject("product_id", UUID.class), line.getString("product_name"),
                line.getBigDecimal("unit_price"), line.getInt("quantity"),
                line.getObject("reservation_id", UUID.class), line.getObject("cart_item_revision", UUID.class)), id);
        return new CheckoutSession(row.getObject("customer_id", UUID.class), id, row.getObject("cart_id", UUID.class),
                CheckoutStatus.valueOf(row.getString("status")), row.getBigDecimal("amount"),
                row.getString("currency"), row.getObject("order_id", UUID.class),
                row.getObject("payment_attempt_id", UUID.class), row.getTimestamp("created_at").toInstant(),
                row.getTimestamp("updated_at").toInstant(), lines);
    }
}
