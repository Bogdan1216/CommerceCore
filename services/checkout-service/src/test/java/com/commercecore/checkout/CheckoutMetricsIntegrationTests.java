package com.commercecore.checkout;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.commercecore.checkout.domain.CheckoutLine;
import com.commercecore.checkout.domain.CheckoutStatus;
import com.commercecore.checkout.infrastructure.persistence.CheckoutStore;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class CheckoutMetricsIntegrationTests {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final CheckoutStore store;
    private final MeterRegistry meters;
    private final TransactionTemplate transactions;

    @Autowired
    CheckoutMetricsIntegrationTests(CheckoutStore store, MeterRegistry meters, PlatformTransactionManager manager) {
        this.store = store;
        this.meters = meters;
        transactions = new TransactionTemplate(manager);
    }

    @Test
    void shouldCountCommittedProgressOnceDespiteReplay() {
        UUID id = orderCreated();
        double pendingBefore = count("payment_pending");
        double completedBefore = count("completed");
        var pending = store.markPaymentPending(id);
        store.markPaymentPending(id);
        assertThat(count("payment_pending") - pendingBefore).isEqualTo(1);
        store.confirmPayment(id, pending.paymentAttemptId(), pending.orderId());
        store.markInventoryCommitted(id);
        store.markOrderPaid(id);
        store.markCompleted(id);
        store.markCompleted(id);
        assertThat(count("completed") - completedBefore).isEqualTo(1);
    }

    @Test
    void shouldNotCountRolledBackProgress() {
        UUID id = orderCreated();
        double before = count("payment_pending");
        transactions.executeWithoutResult(status -> {
            store.markPaymentPending(id);
            status.setRollbackOnly();
        });
        assertThat(store.get(id).status()).isEqualTo(CheckoutStatus.ORDER_CREATED);
        assertThat(count("payment_pending")).isEqualTo(before);
        store.markPaymentPending(id);
        assertThat(count("payment_pending") - before).isEqualTo(1);
    }

    @Test
    void shouldCountUnplannedRejectionOnce() {
        UUID id = store.createOrLoad(UUID.randomUUID().toString(), UUID.randomUUID(), UUID.randomUUID()).id();
        double before = count("unplanned_rejected");
        store.rejectUnplanned(id);
        store.rejectUnplanned(id);
        assertThat(store.get(id).status()).isEqualTo(CheckoutStatus.FAILED);
        assertThat(count("unplanned_rejected") - before).isEqualTo(1);
    }

    private UUID orderCreated() {
        UUID id = store.createOrLoad(UUID.randomUUID().toString(), UUID.randomUUID(), UUID.randomUUID()).id();
        store.plan(id, List.of(new CheckoutLine(UUID.randomUUID(), UUID.randomUUID(), "Example",
                BigDecimal.ONE, 1, UUID.randomUUID(), null)), BigDecimal.ONE, "EUR");
        store.markInventoryReserved(id);
        store.markOrderCreated(id);
        return id;
    }

    private double count(String transition) {
        return meters.get("commercecore.checkout.transitions").tag("transition", transition).counter().count();
    }
}
