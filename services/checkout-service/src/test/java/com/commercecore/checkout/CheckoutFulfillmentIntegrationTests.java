package com.commercecore.checkout;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.commercecore.checkout.application.CheckoutUnavailableException;
import com.commercecore.checkout.application.FulfillCheckoutService;
import com.commercecore.checkout.application.FulfillmentIntegrityException;
import com.commercecore.checkout.domain.CheckoutLine;
import com.commercecore.checkout.domain.CheckoutSession;
import com.commercecore.checkout.domain.CheckoutStatus;
import com.commercecore.checkout.infrastructure.http.CartClient;
import com.commercecore.checkout.infrastructure.http.InventoryClient;
import com.commercecore.checkout.infrastructure.http.OrderClient;
import com.commercecore.checkout.infrastructure.http.PaymentClient;
import com.commercecore.checkout.infrastructure.persistence.CheckoutStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@Testcontainers
@Timeout(90)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CheckoutFulfillmentIntegrationTests {
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }

    @Container @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @MockitoBean private InventoryClient inventory;
    @MockitoBean private OrderClient orders;
    @MockitoBean private CartClient carts;
    @MockitoBean private PaymentClient payments;
    private final int port;
    private final JdbcTemplate jdbc;
    private final CheckoutStore store;
    private final FulfillCheckoutService service;
    private final TransactionTemplate transactions;
    private CheckoutSession plan;
    private final Set<UUID> committed = ConcurrentHashMap.newKeySet();
    private final Set<UUID> consumed = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean paid = new AtomicBoolean();
    private final AtomicBoolean failOnce = new AtomicBoolean();
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private String lostResponse;

    @Autowired
    CheckoutFulfillmentIntegrationTests(@LocalServerPort int port, JdbcTemplate jdbc, CheckoutStore store,
            FulfillCheckoutService service, PlatformTransactionManager transactionManager) {
        this.port = port;
        this.jdbc = jdbc;
        this.store = store;
        this.service = service;
        transactions = new TransactionTemplate(transactionManager);
    }

    @BeforeEach
    void setup() {
        jdbc.update("DELETE FROM checkout.notification_outbox");
        jdbc.update("DELETE FROM checkout.checkout_lines");
        jdbc.update("DELETE FROM checkout.checkout_sessions");
        committed.clear();
        consumed.clear();
        calls.clear();
        paid.set(false);
        failOnce.set(false);
        lostResponse = null;
        CheckoutSession created = store.createOrLoad("fulfill", UUID.randomUUID(), TestIdentity.CUSTOMER);
        List<CheckoutLine> lines = List.of(
                new CheckoutLine(UUID.randomUUID(), UUID.fromString("80000000-0000-0000-0000-000000000002"),
                        "Second", BigDecimal.ONE, 1, UUID.randomUUID(), null),
                new CheckoutLine(UUID.randomUUID(), UUID.fromString("00000000-0000-0000-0000-000000000001"),
                        "First", BigDecimal.ONE, 2, UUID.randomUUID(), null));
        store.plan(created.id(), lines, new BigDecimal("3.00"), "RON");
        store.markInventoryReserved(created.id());
        store.markOrderCreated(created.id());
        plan = store.markPaymentPending(created.id());
        doAnswer(invocation -> {
            outsideTransaction();
            CheckoutLine line = invocation.getArgument(0);
            assertThat(plan.lines()).contains(line);
            assertProgressAtLeast(CheckoutStatus.PAYMENT_CONFIRMED);
            committed.add(line.reservationId());
            calls.add("inventory:" + line.reservationId());
            if (line.equals(plan.lines().getLast())) loseResponse("inventory");
            return null;
        }).when(inventory).commitReservation(any());
        doAnswer(invocation -> {
            outsideTransaction();
            assertThat(committed).containsExactlyInAnyOrderElementsOf(
                    plan.lines().stream().map(CheckoutLine::reservationId).toList());
            assertProgressAtLeast(CheckoutStatus.INVENTORY_COMMITTED);
            paid.set(true);
            calls.add("order");
            loseResponse("order");
            return null;
        }).when(orders).markPaid(any());
        doAnswer(invocation -> {
            outsideTransaction();
            assertThat(paid).isTrue();
            assertProgressAtLeast(CheckoutStatus.ORDER_PAID);
            CheckoutSession session = invocation.getArgument(0);
            assertThat(session.lines()).isEqualTo(plan.lines());
            consumed.add(session.id());
            calls.add("cart");
            loseResponse("cart");
            return null;
        }).when(carts).consumeCheckout(any());
    }

    @Test
    void shouldCompleteInPersistedOrderAndAcknowledgeDuplicatesWithoutRemoteEffects() {
        HttpResponse<String> response = notify(plan.paymentAttemptId(), plan.orderId());
        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(response.body()).isEmpty();
        assertThat(store.get(plan.id()).status()).isEqualTo(CheckoutStatus.COMPLETED);
        assertThat(calls).containsExactly("inventory:" + plan.lines().getFirst().reservationId(),
                "inventory:" + plan.lines().getLast().reservationId(), "order", "cart");
        assertThat(notify(plan.paymentAttemptId(), plan.orderId()).statusCode()).isEqualTo(204);
        assertThat(calls).hasSize(4);
        assertThat(consumed).containsExactly(plan.id());
        assertThat(jdbc.queryForList("SELECT id FROM checkout.notification_outbox", UUID.class))
                .containsExactly(plan.id());
        verify(payments, never()).initialize(any());
        verify(inventory, never()).release(any());
        assertThat(store.get(plan.id()).lines()).isEqualTo(plan.lines());
    }

    @ParameterizedTest
    @ValueSource(strings = {"payment", "order"})
    void shouldRejectWrongImmutableNotificationIdentity(String mismatch) {
        assertThat(notify(mismatch.equals("payment") ? UUID.randomUUID() : plan.paymentAttemptId(),
                mismatch.equals("order") ? UUID.randomUUID() : plan.orderId()).statusCode()).isEqualTo(409);
        assertThat(store.get(plan.id()).status()).isEqualTo(CheckoutStatus.PAYMENT_PENDING);
        assertThat(calls).isEmpty();
    }

    @Test
    void shouldKeepEarlySuccessNotificationRetryableUntilInitiationRecordsPending() {
        jdbc.update("UPDATE checkout.checkout_sessions SET status = 'ORDER_CREATED' WHERE id = ?", plan.id());
        assertThat(notify(plan.paymentAttemptId(), plan.orderId()).statusCode()).isEqualTo(503);
        assertThat(calls).isEmpty();
        store.markPaymentPending(plan.id());
        assertThat(notify(plan.paymentAttemptId(), plan.orderId()).statusCode()).isEqualTo(204);
    }

    @ParameterizedTest
    @ValueSource(strings = {"inventory", "order", "cart"})
    void shouldResumeForwardAfterRemoteCommitButLostResponse(String boundary) {
        lostResponse = boundary;
        failOnce.set(true);
        assertThat(notify(plan.paymentAttemptId(), plan.orderId()).statusCode()).isEqualTo(503);
        CheckoutStatus expected = switch (boundary) {
            case "inventory" -> CheckoutStatus.PAYMENT_CONFIRMED;
            case "order" -> CheckoutStatus.INVENTORY_COMMITTED;
            default -> CheckoutStatus.ORDER_PAID;
        };
        assertThat(store.get(plan.id()).status()).isEqualTo(expected);
        assertThat(notify(plan.paymentAttemptId(), plan.orderId()).statusCode()).isEqualTo(204);
        assertThat(store.get(plan.id()).status()).isEqualTo(CheckoutStatus.COMPLETED);
        assertThat(committed).hasSize(2);
        assertThat(consumed).containsExactly(plan.id());
        assertThat(jdbc.queryForList("SELECT id FROM checkout.notification_outbox", UUID.class))
                .containsExactly(plan.id());
        verify(inventory, never()).release(any());
        verify(payments, never()).initialize(any());
        if (!boundary.equals("inventory")) verify(inventory, times(2)).commitReservation(any());
        if (boundary.equals("cart")) verify(orders, times(1)).markPaid(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"inventory", "order", "cart"})
    void shouldRecordFulfillmentRequiredWithoutCompensatingSuccessfulPayment(String boundary) {
        FulfillmentIntegrityException conflict = new FulfillmentIntegrityException("Remote immutable data conflicts");
        if (boundary.equals("inventory")) doThrow(conflict).when(inventory).commitReservation(any());
        if (boundary.equals("order")) doThrow(conflict).when(orders).markPaid(any());
        if (boundary.equals("cart")) doThrow(conflict).when(carts).consumeCheckout(any());
        assertThat(notify(plan.paymentAttemptId(), plan.orderId()).statusCode()).isEqualTo(409);
        assertThat(store.get(plan.id()).status()).isEqualTo(CheckoutStatus.FULFILLMENT_REQUIRED);
        int callsBeforeRetry = calls.size();
        assertThat(notify(plan.paymentAttemptId(), plan.orderId()).statusCode()).isEqualTo(409);
        assertThat(calls).hasSize(callsBeforeRetry);
        verify(inventory, never()).release(any());
        verify(payments, never()).initialize(any());
        if (boundary.equals("inventory")) verify(orders, never()).markPaid(any());
        if (!boundary.equals("cart")) verify(carts, never()).consumeCheckout(any());
    }

    @Test
    void shouldResumeAfterPaymentConfirmationWasPersistedBeforeACrash() {
        store.confirmPayment(plan.id(), plan.paymentAttemptId(), plan.orderId());
        assertThat(store.get(plan.id()).status()).isEqualTo(CheckoutStatus.PAYMENT_CONFIRMED);
        assertThat(calls).isEmpty();
        assertThat(notify(plan.paymentAttemptId(), plan.orderId()).statusCode()).isEqualTo(204);
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "COMPENSATION_REQUIRED"})
    void shouldPreserveUnexpectedPaidTruthAsAnIntegrityProblemRatherThanAnUnpaidFailure(String priorState) {
        jdbc.update("UPDATE checkout.checkout_sessions SET status = ? WHERE id = ?", priorState, plan.id());
        assertThat(notify(plan.paymentAttemptId(), plan.orderId()).statusCode()).isEqualTo(409);
        assertThat(store.get(plan.id()).status()).isEqualTo(CheckoutStatus.FULFILLMENT_REQUIRED);
        assertThat(calls).isEmpty();
        verify(inventory, never()).release(any());
    }

    @Test
    void shouldRejectOuterTransactionBeforeRemoteFulfillment() {
        assertThatThrownBy(() -> transactions.execute(status -> {
            service.fulfill(plan.id(), plan.paymentAttemptId(), plan.orderId());
            return null;
        })).isInstanceOf(IllegalTransactionStateException.class);
        assertThat(calls).isEmpty();
    }

    @Test
    void shouldCompleteConcurrentIdenticalNotificationsWithIdempotentRemoteIdentities() throws Exception {
        CompletableFuture<HttpResponse<String>> first =
                CompletableFuture.supplyAsync(() -> notify(plan.paymentAttemptId(), plan.orderId()));
        CompletableFuture<HttpResponse<String>> second =
                CompletableFuture.supplyAsync(() -> notify(plan.paymentAttemptId(), plan.orderId()));
        assertThat(first.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
        assertThat(second.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
        assertThat(store.get(plan.id()).status()).isEqualTo(CheckoutStatus.COMPLETED);
        assertThat(committed).hasSize(2);
        assertThat(consumed).containsExactly(plan.id());
        assertThat(jdbc.queryForList("SELECT id FROM checkout.notification_outbox", UUID.class))
                .containsExactly(plan.id());
    }

    private void loseResponse(String boundary) {
        if (boundary.equals(lostResponse) && failOnce.getAndSet(false)) {
            throw new CheckoutUnavailableException("Remote acknowledgement lost");
        }
    }

    private void assertProgressAtLeast(CheckoutStatus state) {
        assertThat(store.get(plan.id()).status().progress()).isGreaterThanOrEqualTo(state.progress());
    }

    private void outsideTransaction() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    private HttpResponse<String> notify(UUID paymentId, UUID orderId) {
        try {
            String body = "{\"paymentAttemptId\":\"" + paymentId + "\",\"orderId\":\"" + orderId + "\"}";
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                    + "/internal/v1/checkouts/" + plan.id() + "/payment-succeeded"))
                    .timeout(Duration.ofSeconds(25)).header("Authorization", "Bearer " + TestIdentity.serviceToken()).header("Content-Type", "application/json")
                    .PUT(HttpRequest.BodyPublishers.ofString(body)).build();
            return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        } catch (java.io.IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
