package com.commercecore.payment;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.commercecore.payment.application.EnsurePaymentAttemptService;
import com.commercecore.payment.application.GetPaymentAttemptService;
import com.commercecore.payment.application.outbox.PaymentDeliveryException;
import com.commercecore.payment.application.outbox.PaymentOutboxDispatcher;
import com.commercecore.payment.domain.PaymentStatus;
import com.commercecore.payment.infrastructure.http.CheckoutFulfillmentClient;
import com.commercecore.payment.infrastructure.outbox.PaymentOutboxSchedule;
import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
import com.commercecore.payment.infrastructure.persistence.PaymentOutboxStore;
import com.commercecore.payment.infrastructure.persistence.PaymentOutboxStore.Claim;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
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
class PaymentOutboxIntegrationTests {
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }

    private static final String SECRET = StripeTestEvents.newSecret();
    @Container @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");
    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry properties) {
        properties.add("commercecore.stripe.webhook-secret", () -> SECRET);
    }

    @MockitoBean private CheckoutFulfillmentClient checkout;
    private final int port;
    private final JdbcTemplate jdbc;
    private final EnsurePaymentAttemptService creator;
    private final GetPaymentAttemptService reader;
    private final PaymentOutboxStore store;
    private final PaymentOutboxDispatcher dispatcher;
    private final TransactionTemplate transactions;
    private final ApplicationContext context;
    private PaymentAttempt attempt;
    private final MeterRegistry meters;

    @Autowired
    PaymentOutboxIntegrationTests(@LocalServerPort int port, JdbcTemplate jdbc, EnsurePaymentAttemptService creator,
            GetPaymentAttemptService reader, PaymentOutboxStore store, PaymentOutboxDispatcher dispatcher,
            PlatformTransactionManager manager, ApplicationContext context, MeterRegistry meters) {
        this.port = port;
        this.jdbc = jdbc;
        this.creator = creator;
        this.reader = reader;
        this.store = store;
        this.dispatcher = dispatcher;
        transactions = new TransactionTemplate(manager);
        this.context = context;
        this.meters = meters;
    }

    @BeforeEach
    void setup() {
        jdbc.update("DELETE FROM payment.payment_outbox");
        jdbc.update("DELETE FROM payment.stripe_webhook_events");
        jdbc.update("DELETE FROM payment.payment_attempts");
        attempt = creator.ensure(TestIdentity.CUSTOMER, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                new BigDecimal("12.34"), "RON");
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            Claim claim = invocation.getArgument(0);
            assertThat(claim.checkoutId()).isEqualTo(attempt.getCheckoutId());
            assertThat(claim.paymentAttemptId()).isEqualTo(attempt.getId());
            assertThat(claim.orderId()).isEqualTo(attempt.getOrderId());
            return null;
        }).when(checkout).notifyPaymentSucceeded(any());
    }

    @Test
    void shouldAtomicallyRecordVerifiedSuccessAndOneDeterministicOutboxEventDespiteDuplicateDelivery() {
        String payload = successPayload();
        assertThat(webhook(payload).statusCode()).isEqualTo(200);
        assertThat(webhook(payload).statusCode()).isEqualTo(200);
        assertThat(reader.getInternal(attempt.getId()).getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(count("payment.stripe_webhook_events")).isEqualTo(1);
        assertThat(count("payment.payment_outbox")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT id FROM payment.payment_outbox", UUID.class)).isEqualTo(attempt.getId());
        assertThat(jdbc.queryForObject("SELECT event_key FROM payment.payment_outbox", String.class))
                .isEqualTo("payment-succeeded-" + attempt.getId());
        assertThat(jdbc.queryForObject("SELECT status FROM payment.payment_outbox", String.class)).isEqualTo("PENDING");
        assertThat(context.getBeansOfType(PaymentOutboxSchedule.class)).isEmpty();
        verify(checkout, never()).notifyPaymentSucceeded(any());
        assertThat(jdbc.queryForList("""
                SELECT column_name FROM information_schema.columns WHERE table_schema = 'payment'
                    AND table_name = 'payment_outbox'
                """, String.class)).doesNotContain("client_secret", "payload", "stripe_secret_key", "webhook_secret");
    }

    @Test
    void shouldRollBackPaymentStripeLedgerAndOutboxTogetherWhenOutboxInsertFails() {
        String payload = successPayload();
        jdbc.execute("""
                ALTER TABLE payment.payment_outbox ADD CONSTRAINT test_reject_success
                CHECK (event_type <> 'PAYMENT_SUCCEEDED') NOT VALID
                """);
        try {
            assertThat(webhook(payload).statusCode()).isEqualTo(500);
        } finally {
            jdbc.execute("ALTER TABLE payment.payment_outbox DROP CONSTRAINT test_reject_success");
        }
        PaymentAttempt unchanged = reader.getInternal(attempt.getId());
        assertThat(unchanged.getStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(unchanged.getStripePaymentIntentId()).isNull();
        assertThat(count("payment.stripe_webhook_events")).isZero();
        assertThat(count("payment.payment_outbox")).isZero();

        assertThat(webhook(payload).statusCode()).isEqualTo(200);
        assertThat(reader.getInternal(attempt.getId()).getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(count("payment.stripe_webhook_events")).isEqualTo(1);
        assertThat(count("payment.payment_outbox")).isEqualTo(1);
        assertThat(webhook(payload).statusCode()).isEqualTo(200);
        assertThat(count("payment.stripe_webhook_events")).isEqualTo(1);
        assertThat(count("payment.payment_outbox")).isEqualTo(1);
    }

    @Test
    void shouldNotPublishPaymentFailureAsSuccess() {
        String payload = StripeTestEvents.event(attempt, "evt_failedOutbox", "payment_intent.payment_failed",
                "pi_outboxTest", 1234).toString();
        assertThat(webhook(payload).statusCode()).isEqualTo(200);
        assertThat(reader.getInternal(attempt.getId()).getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(count("payment.payment_outbox")).isZero();
    }

    @Test
    void shouldAcknowledgeDeliveryOutsideAnyTransactionAndLeaveNoDueEvent() {
        double attemptsBefore = meters.get("commercecore.payment.outbox.attempts").counter().count();
        double deliveredBefore = meters.get("commercecore.payment.outbox.results").tag("outcome", "delivered").counter().count();
        succeed();
        dispatcher.dispatchOne();
        assertThat(status()).isEqualTo("DELIVERED");
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM payment.payment_outbox", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT delivered_at IS NOT NULL FROM payment.payment_outbox", Boolean.class)).isTrue();
        dispatcher.dispatchOne();
        verify(checkout, times(1)).notifyPaymentSucceeded(any());
        assertThat(meters.get("commercecore.payment.outbox.attempts").counter().count() - attemptsBefore).isEqualTo(1);
        assertThat(meters.get("commercecore.payment.outbox.results").tag("outcome", "delivered").counter().count() - deliveredBefore).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"transport", "503", "409"})
    void shouldScheduleOnlyRetryableFailuresWithSafeDiagnostics(String failure) {
        String outcome = failure.equals("409") ? "permanent_failure" : "retryable_failure";
        double outcomeBefore = meters.get("commercecore.payment.outbox.results").tag("outcome", outcome).counter().count();
        succeed();
        boolean retryable = !failure.equals("409");
        String diagnostic = failure.equals("transport") ? "Checkout transport failure" : "Checkout HTTP " + failure;
        doThrow(new PaymentDeliveryException(retryable ? PaymentDeliveryException.Kind.RETRYABLE
                : PaymentDeliveryException.Kind.PERMANENT, diagnostic, new java.io.IOException("not persisted")))
                .when(checkout).notifyPaymentSucceeded(any());
        Instant before = Instant.now();
        dispatcher.dispatchOne();
        assertThat(status()).isEqualTo(retryable ? "PENDING" : "FAILED");
        assertThat(meters.get("commercecore.payment.outbox.results").tag("outcome", outcome).counter().count() - outcomeBefore).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM payment.payment_outbox", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT last_error FROM payment.payment_outbox", String.class)).isEqualTo(diagnostic);
        assertThat(jdbc.queryForObject("SELECT claim_token IS NULL FROM payment.payment_outbox", Boolean.class)).isTrue();
        if (retryable) {
            Instant next = jdbc.queryForObject("SELECT next_attempt_at FROM payment.payment_outbox",
                    java.sql.Timestamp.class).toInstant();
            assertThat(next).isAfter(before).isBefore(Instant.now().plusSeconds(10));
            assertThat(store.claimDue()).isEmpty();
        }
        assertThat(reader.getInternal(attempt.getId()).getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
    }

    @Test
    void shouldStopAutomaticDeliveryAtTheMaximumAttemptCount() {
        succeed();
        jdbc.update("UPDATE payment.payment_outbox SET attempt_count = 9");
        doThrow(new PaymentDeliveryException(PaymentDeliveryException.Kind.RETRYABLE,
                "Checkout transport failure", null)).when(checkout).notifyPaymentSucceeded(any());
        dispatcher.dispatchOne();
        assertThat(status()).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM payment.payment_outbox", Integer.class)).isEqualTo(10);
        assertThat(store.claimDue()).isEmpty();
    }

    @Test
    void shouldRecoverExpiredClaimsAndFenceStaleWorkerAcknowledgements() {
        succeed();
        Claim abandoned = store.claimDue().orElseThrow();
        assertThat(store.claimDue()).isEmpty();
        jdbc.update("UPDATE payment.payment_outbox SET next_attempt_at = CURRENT_TIMESTAMP - interval '1 second'");
        Claim recovered = store.claimDue().orElseThrow();
        assertThat(recovered.token()).isNotEqualTo(abandoned.token());
        assertThat(recovered.attemptCount()).isEqualTo(2);
        assertThat(store.delivered(abandoned)).isFalse();
        assertThat(store.failed(abandoned, "Checkout transport failure", true)).isFalse();
        assertThat(store.delivered(recovered)).isTrue();
        assertThat(status()).isEqualTo("DELIVERED");
    }

    @Test
    void shouldStopAnExhaustedClaimAfterWorkerCrash() {
        succeed();
        jdbc.update("""
                UPDATE payment.payment_outbox SET attempt_count = 10,
                    next_attempt_at = CURRENT_TIMESTAMP - interval '1 second'
                """);
        assertThat(store.claimDue()).isEmpty();
        assertThat(status()).isEqualTo("FAILED");
        verify(checkout, never()).notifyPaymentSucceeded(any());
    }

    @Test
    void shouldPreventTwoDispatchersOwningTheSameDueEvent() throws Exception {
        succeed();
        CountDownLatch enteredHttp = new CountDownLatch(1);
        CountDownLatch releaseHttp = new CountDownLatch(1);
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            enteredHttp.countDown();
            assertThat(releaseHttp.await(15, TimeUnit.SECONDS)).isTrue();
            return null;
        }).when(checkout).notifyPaymentSucceeded(any());
        CompletableFuture<Void> first = CompletableFuture.runAsync(dispatcher::dispatchOne);
        try {
            assertThat(enteredHttp.await(10, TimeUnit.SECONDS)).isTrue();
            CompletableFuture.runAsync(dispatcher::dispatchOne).get(10, TimeUnit.SECONDS);
            verify(checkout, times(1)).notifyPaymentSucceeded(any());
        } finally {
            releaseHttp.countDown();
        }
        first.get(15, TimeUnit.SECONDS);
        assertThat(status()).isEqualTo("DELIVERED");
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM payment.payment_outbox", Integer.class)).isEqualTo(1);
    }

    @Test
    void shouldSkipAnEventLockedByAnotherClaimTransaction() {
        succeed();
        transactions.execute(status -> {
            jdbc.queryForObject("SELECT id FROM payment.payment_outbox FOR UPDATE", UUID.class);
            try {
                assertThat(CompletableFuture.supplyAsync(store::claimDue).get(5, TimeUnit.SECONDS)).isEmpty();
            } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException exception) {
                throw new AssertionError("Claim must skip a locked due row", exception);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new AssertionError(exception);
            }
            return null;
        });
        assertThat(store.claimDue()).isPresent();
    }

    @Test
    void shouldRequireTheWebhookTransactionForEnqueueAndRejectOuterDeliveryTransactions() {
        assertThatThrownBy(() -> store.enqueueSuccess(attempt)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> transactions.execute(status -> { dispatcher.dispatchOne(); return null; }))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    private void succeed() {
        assertThat(webhook(successPayload()).statusCode()).isEqualTo(200);
    }

    private String successPayload() {
        return StripeTestEvents.event(attempt, "evt_outboxTest", "payment_intent.succeeded", "pi_outboxTest", 1234).toString();
    }

    private long count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }

    private String status() {
        return jdbc.queryForObject("SELECT status FROM payment.payment_outbox", String.class);
    }

    private HttpResponse<String> webhook(String payload) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                    + "/api/v1/payments/stripe/webhook")).timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json")
                    .header("Stripe-Signature", StripeTestEvents.signature(payload, SECRET))
                    .POST(HttpRequest.BodyPublishers.ofString(payload)).build();
            return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        } catch (java.io.IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
