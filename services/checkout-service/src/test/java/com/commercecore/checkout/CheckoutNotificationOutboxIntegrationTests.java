package com.commercecore.checkout;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.commercecore.checkout.application.outbox.CheckoutNotificationOutboxDispatcher;
import com.commercecore.checkout.domain.CheckoutLine;
import com.commercecore.checkout.domain.CheckoutStatus;
import com.commercecore.checkout.infrastructure.persistence.CheckoutNotificationOutboxStore;
import com.commercecore.checkout.infrastructure.persistence.CheckoutStore;
import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@Timeout(90)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class CheckoutNotificationOutboxIntegrationTests {
    private static final RemoteBoundary REMOTE = new RemoteBoundary();
    @Container @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");
    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        registry.add("commercecore.machine.token-uri", () -> REMOTE.url() + "/oauth2/token");
        registry.add("commercecore.services.notification", REMOTE::url);
    }
    private final CheckoutStore checkouts;
    private final CheckoutNotificationOutboxStore outbox;
    private final CheckoutNotificationOutboxDispatcher dispatcher;
    private final JdbcTemplate jdbc;
    private final MeterRegistry meters;
    private final TransactionTemplate transactions;
    private UUID checkoutId;

    @Autowired
    CheckoutNotificationOutboxIntegrationTests(CheckoutStore checkouts, CheckoutNotificationOutboxStore outbox,
            CheckoutNotificationOutboxDispatcher dispatcher, JdbcTemplate jdbc, MeterRegistry meters,
            PlatformTransactionManager manager) {
        this.checkouts = checkouts;
        this.outbox = outbox;
        this.dispatcher = dispatcher;
        this.jdbc = jdbc;
        this.meters = meters;
        transactions = new TransactionTemplate(manager);
    }

    @BeforeEach
    void setup() {
        jdbc.update("DELETE FROM checkout.notification_outbox");
        jdbc.update("DELETE FROM checkout.checkout_lines");
        jdbc.update("DELETE FROM checkout.checkout_sessions");
        REMOTE.mode = "accepted";
        REMOTE.body = null;
        REMOTE.calls = 0;
        REMOTE.jdbc = jdbc;
        checkoutId = checkouts.createOrLoad(UUID.randomUUID().toString(), UUID.randomUUID(), UUID.randomUUID()).id();
        checkouts.plan(checkoutId, List.of(new CheckoutLine(UUID.randomUUID(), UUID.randomUUID(), "Snapshot",
                BigDecimal.ONE, 1, UUID.randomUUID(), null)), BigDecimal.ONE, "EUR");
        checkouts.markInventoryReserved(checkoutId);
        checkouts.markOrderCreated(checkoutId);
        var pending = checkouts.markPaymentPending(checkoutId);
        checkouts.confirmPayment(checkoutId, pending.paymentAttemptId(), pending.orderId());
        checkouts.markInventoryCommitted(checkoutId);
        checkouts.markOrderPaid(checkoutId);
    }

    @Test
    void shouldCreateOneImmutableEventOnlyAtCompletedAndKeepIdentityOnReplay() {
        assertThat(count()).isZero();
        double before = completedCount();
        var completed = checkouts.markCompleted(checkoutId);
        checkouts.markCompleted(checkoutId);
        checkouts.confirmPayment(checkoutId, completed.paymentAttemptId(), completed.orderId());
        assertThat(count()).isEqualTo(1);
        assertThat(completedCount() - before).isEqualTo(1);
        var claim = outbox.claimDue().orElseThrow();
        assertThat(claim.eventId()).isEqualTo(checkoutId);
        assertThat(claim.checkoutId()).isEqualTo(checkoutId);
        assertThat(claim.orderId()).isEqualTo(completed.orderId());
        assertThat(claim.customerId()).isEqualTo(completed.customerId());
        assertThat(claim.occurredAt()).isEqualTo(completed.updatedAt());
    }

    @Test
    void shouldRollbackCompletionAndEventTogetherAfterEventInsertion() {
        double before = completedCount();
        transactions.executeWithoutResult(status -> {
            checkouts.markCompleted(checkoutId);
            assertThat(count()).isEqualTo(1);
            status.setRollbackOnly();
        });
        assertThat(checkouts.get(checkoutId).status()).isEqualTo(CheckoutStatus.ORDER_PAID);
        assertThat(count()).isZero();
        assertThat(completedCount()).isEqualTo(before);
    }

    @Test
    void shouldNotCommitCompletionWhenDurableEventInsertionFails() {
        jdbc.execute("ALTER TABLE checkout.notification_outbox ADD CONSTRAINT test_reject_event CHECK (false) NOT VALID");
        try {
            assertThatThrownBy(() -> checkouts.markCompleted(checkoutId)).isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("ALTER TABLE checkout.notification_outbox DROP CONSTRAINT test_reject_event");
        }
        assertThat(checkouts.get(checkoutId).status()).isEqualTo(CheckoutStatus.ORDER_PAID);
        assertThat(count()).isZero();
    }

    @Test
    void shouldDeliverAuthenticatedEventAfterCommitWithoutHoldingTheClaimRowLock() {
        var completed = checkouts.markCompleted(checkoutId);
        double before = meters.get("commercecore.checkout.notification.outbox.results").tag("outcome", "delivered").counter().count();
        dispatcher.dispatchOne();
        assertThat(status()).isEqualTo("DELIVERED");
        assertThat(REMOTE.calls).isEqualTo(1);
        assertThat(JsonPath.<String>read(REMOTE.body, "$.checkoutId")).isEqualTo(checkoutId.toString());
        assertThat(JsonPath.<String>read(REMOTE.body, "$.customerId")).isEqualTo(completed.customerId().toString());
        assertThat(JsonPath.<String>read(REMOTE.body, "$.orderId")).isEqualTo(completed.orderId().toString());
        dispatcher.dispatchOne();
        assertThat(REMOTE.calls).isEqualTo(1);
        assertThat(meters.get("commercecore.checkout.notification.outbox.results").tag("outcome", "delivered").counter().count() - before).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"transport", "503", "409", "authentication"})
    void shouldClassifyFailuresWithoutChangingCompletedCheckout(String failure) {
        checkouts.markCompleted(checkoutId);
        REMOTE.mode = failure;
        dispatcher.dispatchOne();
        assertThat(status()).isEqualTo(failure.equals("409") ? "FAILED" : "PENDING");
        assertThat(checkouts.get(checkoutId).status()).isEqualTo(CheckoutStatus.COMPLETED);
        assertThat(jdbc.queryForObject("SELECT last_error FROM checkout.notification_outbox", String.class))
                .doesNotContain("upstream-sensitive-detail", "test-only-checkout-client-credential", "test-only-notification-access");
        if (failure.equals("authentication")) assertThat(REMOTE.calls).isZero();
        if (!failure.equals("409")) {
            REMOTE.mode = "accepted";
            due();
            dispatcher.dispatchOne();
            assertThat(status()).isEqualTo("DELIVERED");
            assertThat(count()).isEqualTo(1);
        }
    }

    @Test
    void shouldClaimEligibleEventsUsingDatabaseSkipLocked() throws Exception {
        checkouts.markCompleted(checkoutId);
        CountDownLatch claimed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> transactions.execute(status -> {
                var claim = outbox.claimDue().orElseThrow();
                claimed.countDown();
                try { assertThat(release.await(10, TimeUnit.SECONDS)).isTrue(); }
                catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IllegalStateException(failure); }
                return claim;
            }));
            assertThat(claimed.await(10, TimeUnit.SECONDS)).isTrue();
            try { assertThat(workers.submit(outbox::claimDue).get(5, TimeUnit.SECONDS)).isEmpty(); }
            finally { release.countDown(); }
            assertThat(first.get(10, TimeUnit.SECONDS)).isNotNull();
        }
        assertThat(outbox.claimDue()).isEmpty();
    }

    @Test
    void shouldRecoverAnExpiredLeaseAndFenceStaleWorkers() {
        checkouts.markCompleted(checkoutId);
        var first = outbox.claimDue().orElseThrow();
        due();
        var next = outbox.claimDue().orElseThrow();
        assertThat(next.eventId()).isEqualTo(first.eventId());
        assertThat(next.token()).isNotEqualTo(first.token());
        assertThat(outbox.delivered(first)).isFalse();
        assertThat(outbox.failed(first, "stale worker", true)).isFalse();
        assertThat(outbox.delivered(next)).isTrue();
    }

    @Test
    void shouldBoundRetryAndCrashRecoveryAtTenAttempts() {
        checkouts.markCompleted(checkoutId);
        REMOTE.mode = "503";
        for (int attempt = 0; attempt < 10; attempt++) { due(); dispatcher.dispatchOne(); }
        assertThat(status()).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM checkout.notification_outbox", Integer.class)).isEqualTo(10);
        jdbc.update("UPDATE checkout.notification_outbox SET status = 'PENDING', claim_token = ?, next_attempt_at = CURRENT_TIMESTAMP", UUID.randomUUID());
        assertThat(outbox.claimDue()).isEmpty();
        assertThat(status()).isEqualTo("FAILED");
        assertThat(checkouts.get(checkoutId).status()).isEqualTo(CheckoutStatus.COMPLETED);
    }

    @Test
    void shouldRefuseDispatchInsideAnOuterDatabaseTransaction() {
        checkouts.markCompleted(checkoutId);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> dispatcher.dispatchOne()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(REMOTE.calls).isZero();
    }

    private int count() { return jdbc.queryForObject("SELECT count(*) FROM checkout.notification_outbox", Integer.class); }
    private String status() { return jdbc.queryForObject("SELECT status FROM checkout.notification_outbox", String.class); }
    private void due() { jdbc.update("UPDATE checkout.notification_outbox SET next_attempt_at = CURRENT_TIMESTAMP WHERE status = 'PENDING'"); }
    private double completedCount() { return meters.get("commercecore.checkout.transitions").tag("transition", "completed").counter().count(); }

    private static final class RemoteBoundary {
        private final HttpServer server;
        private volatile String mode = "accepted";
        private volatile JdbcTemplate jdbc;
        private volatile String body;
        private volatile int calls;

        private RemoteBoundary() {
            try {
                server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
                server.createContext("/oauth2/token", exchange -> {
                    String form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    int code = mode.equals("authentication") ? 503 : form.contains("notification.internal") ? 200 : 400;
                    byte[] response = (code == 200
                            ? "{\"access_token\":\"test-only-notification-access\",\"token_type\":\"Bearer\",\"expires_in\":1}"
                            : "{\"error\":\"temporarily_unavailable\",\"error_description\":\"upstream-sensitive-detail\"}")
                            .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(code, response.length);
                    try (var out = exchange.getResponseBody()) { out.write(response); }
                });
                server.createContext("/internal/v1/notification-events/", exchange -> {
                    calls++;
                    body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    if (mode.equals("transport")) { exchange.close(); return; }
                    UUID id = UUID.fromString(exchange.getRequestURI().getPath().substring(exchange.getRequestURI().getPath().lastIndexOf('/') + 1));
                    // Another connection must see committed completion and acquire the row immediately.
                    jdbc.queryForObject("SELECT id FROM checkout.notification_outbox WHERE id = ? FOR UPDATE NOWAIT", UUID.class, id);
                    String state = jdbc.queryForObject("SELECT status FROM checkout.checkout_sessions WHERE id = ?", String.class, id);
                    int code = !"Bearer test-only-notification-access".equals(exchange.getRequestHeaders().getFirst("Authorization")) ? 401
                            : !"COMPLETED".equals(state) ? 409 : mode.equals("accepted") ? 202 : Integer.parseInt(mode);
                    exchange.sendResponseHeaders(code, -1);
                    exchange.close();
                });
                server.start();
                Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
            } catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
        }
        private String url() { return "http://localhost:" + server.getAddress().getPort(); }
    }
}
