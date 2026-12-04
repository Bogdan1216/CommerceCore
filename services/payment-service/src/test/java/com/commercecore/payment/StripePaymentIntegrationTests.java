package com.commercecore.payment;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;

import com.commercecore.payment.application.CreatePaymentAttemptCommand;
import com.commercecore.payment.application.CreatePaymentAttemptService;
import com.commercecore.payment.application.GetPaymentAttemptService;
import com.commercecore.payment.application.MarkPaymentFailedService;
import com.commercecore.payment.application.stripe.CreateStripePaymentIntentService;
import com.commercecore.payment.application.stripe.ProcessStripeWebhookService;
import com.commercecore.payment.application.stripe.StripeIntent;
import com.commercecore.payment.application.stripe.StripeIntentRequest;
import com.commercecore.payment.application.stripe.StripePaymentGateway;
import com.commercecore.payment.application.stripe.StripePaymentIntentResult;
import com.commercecore.payment.domain.InvalidPaymentStateException;
import com.commercecore.payment.domain.PaymentStatus;
import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
import com.commercecore.payment.infrastructure.persistence.PaymentAttemptRepository;
import com.commercecore.payment.infrastructure.persistence.StripeWebhookEventRepository;
import com.commercecore.payment.infrastructure.stripe.StripeWebhookVerifier;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.hikari.connection-init-sql=SET statement_timeout TO '15s'")
class StripePaymentIntegrationTests {
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }


    private static final String SECRET = StripeTestEvents.newSecret();
    private static final String PATH = "/api/v1/payments/stripe/webhook";

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldBoundWebhookBytesBeforeSignatureParsingIncludingChunkedBodies(boolean chunked) throws Exception {
        byte[] payload = new byte[1024 * 1024 + 1];
        var publisher = chunked ? HttpRequest.BodyPublishers.ofInputStream(() -> new java.io.ByteArrayInputStream(payload))
                : HttpRequest.BodyPublishers.ofByteArray(payload);
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + PATH))
                .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json").POST(publisher).build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(413);
            assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        }
        assertThat(events.count()).isZero();
    }

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void stripeConfiguration(DynamicPropertyRegistry registry) {
        registry.add("commercecore.stripe.webhook-secret", () -> SECRET);
    }

    @MockitoBean
    private StripePaymentGateway gateway;

    private final int port;
    private final PaymentAttemptRepository attempts;
    private final StripeWebhookEventRepository events;
    private final CreatePaymentAttemptService createAttempt;
    private final GetPaymentAttemptService getAttempt;
    private final MarkPaymentFailedService markFailed;
    private final CreateStripePaymentIntentService createIntent;
    private final ProcessStripeWebhookService processor;
    private final StripeWebhookVerifier verifier;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    StripePaymentIntegrationTests(@LocalServerPort int port, PaymentAttemptRepository attempts,
            StripeWebhookEventRepository events, CreatePaymentAttemptService createAttempt,
            GetPaymentAttemptService getAttempt, MarkPaymentFailedService markFailed,
            CreateStripePaymentIntentService createIntent, ProcessStripeWebhookService processor,
            StripeWebhookVerifier verifier, JdbcTemplate jdbcTemplate, PlatformTransactionManager transactionManager) {
        this.port = port;
        this.attempts = attempts;
        this.events = events;
        this.createAttempt = createAttempt;
        this.getAttempt = getAttempt;
        this.markFailed = markFailed;
        this.createIntent = createIntent;
        this.processor = processor;
        this.verifier = verifier;
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @BeforeEach
    void clearPayments() {
        jdbcTemplate.update("DELETE FROM payment.payment_outbox");
        events.deleteAllInBatch();
        attempts.deleteAllInBatch();
        when(gateway.create(any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            StripeIntentRequest request = invocation.getArgument(0);
            return new StripeIntent("pi_" + request.paymentAttemptId(), request.amount(), request.currency(),
                    Map.of("paymentAttemptId", request.paymentAttemptId().toString(), "orderId", request.orderId().toString()),
                    StripeTestEvents.newSecret());
        });
    }

    @Test
    void shouldCreateFromAuthoritativeDataAndReuseThePersistedIdentityWithoutAnotherCreation() {
        PaymentAttempt attempt = pending();

        StripePaymentIntentResult first = createIntent.create(attempt.getId());

        ArgumentCaptor<StripeIntentRequest> request = ArgumentCaptor.forClass(StripeIntentRequest.class);
        verify(gateway).create(request.capture());
        assertThat(request.getValue().paymentAttemptId()).isEqualTo(attempt.getId());
        assertThat(request.getValue().orderId()).isEqualTo(attempt.getOrderId());
        assertThat(request.getValue().amount()).isEqualTo(1050);
        assertThat(request.getValue().currency()).isEqualTo("eur");
        assertThat(request.getValue().idempotencyKey()).isEqualTo("commercecore-payment-attempt-" + attempt.getId());
        assertThat(first.clientSecret()).isNotBlank();
        assertThat(first.toString()).doesNotContain(first.clientSecret());
        PaymentAttempt persisted = getAttempt.getInternal(attempt.getId());
        assertThat(persisted.getStripePaymentIntentId()).isEqualTo(first.stripePaymentIntentId());
        assertThat(persisted.getStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(jdbcTemplate.queryForList("""
                SELECT column_name FROM information_schema.columns WHERE table_schema = 'payment'
                """, String.class)).doesNotContain("client_secret", "payload");
        when(gateway.retrieve(first.stripePaymentIntentId())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return intent(persisted, first.stripePaymentIntentId(), first.clientSecret());
        });

        StripePaymentIntentResult reused = createIntent.create(attempt.getId());

        assertThat(reused.stripePaymentIntentId()).isEqualTo(first.stripePaymentIntentId());
        verify(gateway, times(1)).create(any());
        verify(gateway).retrieve(first.stripePaymentIntentId());
        assertThat(getAttempt.getInternal(attempt.getId())).usingRecursiveComparison().isEqualTo(persisted);
    }

    @Test
    void shouldRecoverTheSameRemoteIntentWhenLocalAttachmentPreviouslyRolledBack() {
        PaymentAttempt attempt = pending();
        jdbcTemplate.execute("""
                ALTER TABLE payment.payment_attempts ADD CONSTRAINT test_reject_attachment CHECK (stripe_payment_intent_id IS NULL)
                """);
        try {
            assertThatThrownBy(() -> createIntent.create(attempt.getId())).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(getAttempt.getInternal(attempt.getId()).getStripePaymentIntentId()).isNull();
        } finally {
            jdbcTemplate.execute("ALTER TABLE payment.payment_attempts DROP CONSTRAINT test_reject_attachment");
        }

        StripePaymentIntentResult recovered = createIntent.create(attempt.getId());

        ArgumentCaptor<StripeIntentRequest> requests = ArgumentCaptor.forClass(StripeIntentRequest.class);
        verify(gateway, times(2)).create(requests.capture());
        assertThat(requests.getAllValues().get(0)).isEqualTo(requests.getAllValues().get(1));
        assertThat(recovered.stripePaymentIntentId()).isEqualTo("pi_" + attempt.getId());
        assertThat(getAttempt.getInternal(attempt.getId()).getStripePaymentIntentId()).isEqualTo(recovered.stripePaymentIntentId());
    }

    @Test
    void shouldRejectTerminalInitializationAndAnOuterTransactionBeforeContactingStripe() {
        PaymentAttempt attempt = pending();
        assertThatThrownBy(() -> transactionTemplate.execute(status -> createIntent.create(attempt.getId())))
                .isInstanceOf(IllegalTransactionStateException.class);
        markFailed.markFailed(attempt.getId());
        assertThatThrownBy(() -> createIntent.create(attempt.getId())).isInstanceOf(InvalidPaymentStateException.class);
        verify(gateway, never()).create(any());

        verify(gateway, never()).retrieve(any());
    }

    @Test
    void shouldKeepProviderIdentityImmutableAndUnique() {
        PaymentAttempt attempt = pending();
        String id = createIntent.create(attempt.getId()).stripePaymentIntentId();
        PaymentAttempt loaded = getAttempt.getInternal(attempt.getId());
        loaded.attachStripePaymentIntent(id);
        assertThatThrownBy(() -> loaded.attachStripePaymentIntent("pi_different")).isInstanceOf(InvalidPaymentStateException.class);
        PaymentAttempt other = pending();
        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE payment.payment_attempts SET stripe_payment_intent_id = ? WHERE id = ?",
                id, other.getId())).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(getAttempt.getInternal(other.getId()).getStripePaymentIntentId()).isNull();
    }

    @ParameterizedTest
    @CsvSource({"payment_intent.succeeded,SUCCEEDED", "payment_intent.payment_failed,FAILED"})
    void shouldRecoverUnattachedPaymentAndAcknowledgeDuplicateEventsWithoutAnotherMutation(String type, PaymentStatus status)
            throws IOException, InterruptedException {
        PaymentAttempt attempt = pending();
        JsonObject event = event(attempt, type);

        assertThat(post(event).statusCode()).isEqualTo(200);
        PaymentAttempt once = getAttempt.getInternal(attempt.getId());
        assertThat(once.getStatus()).isEqualTo(status);
        assertThat(once.getStripePaymentIntentId()).isEqualTo("pi_" + attempt.getId());
        assertThat(post(event).statusCode()).isEqualTo(200);
        assertThat(getAttempt.getInternal(attempt.getId())).usingRecursiveComparison().isEqualTo(once);
        assertThat(events.count()).isEqualTo(1);
        String conflicting = status == PaymentStatus.FAILED ? "payment_intent.succeeded" : "payment_intent.payment_failed";
        assertThat(post(event(attempt, conflicting)).statusCode()).isEqualTo(200);
        assertThat(events.count()).isEqualTo(2);
        assertThat(getAttempt.getInternal(attempt.getId()).getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"live", "missing"})
    void shouldRejectSignedEventsWithoutExplicitTestMode(String mode) throws IOException, InterruptedException {
        PaymentAttempt attempt = pending();
        JsonObject envelope = event(attempt, "payment_intent.succeeded");
        if (mode.equals("live")) {
            envelope.addProperty("livemode", true);
        } else {
            envelope.remove("livemode");
        }

        assertThat(post(envelope).statusCode()).isEqualTo(400);
        assertThat(getAttempt.getInternal(attempt.getId())).usingRecursiveComparison().isEqualTo(attempt);
        assertThat(events.count()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "invalid", "modified", "malformed", "metadata"})
    void shouldRejectUnverifiedOrMalformedBodiesWithoutPersistingAnEvent(String scenario) throws IOException, InterruptedException {
        PaymentAttempt attempt = pending();
        JsonObject envelope = event(attempt, "payment_intent.succeeded");
        String payload = envelope.toString();
        String signature = StripeTestEvents.signature(payload, SECRET);
        if (scenario.equals("missing")) {
            signature = null;
        } else if (scenario.equals("invalid")) {
            signature = StripeTestEvents.signature(payload, StripeTestEvents.newSecret());
        } else if (scenario.equals("modified")) {
            payload += " ";
        } else if (scenario.equals("metadata")) {
            envelope.getAsJsonObject("data").getAsJsonObject("object").remove("metadata");
            payload = envelope.toString();
            signature = StripeTestEvents.signature(payload, SECRET);
        } else {
            payload = "{";
            signature = StripeTestEvents.signature(payload, SECRET);
        }

        HttpResponse<String> response = post(payload, signature);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).doesNotContain(SECRET, "signature mismatch", "Exception", "stackTrace");
        assertThat(getAttempt.getInternal(attempt.getId())).usingRecursiveComparison().isEqualTo(attempt);
        assertThat(events.count()).isZero();
    }

    @ParameterizedTest
    @CsvSource({"amount,false", "currency,false", "orderId,false", "intentId,false",
            "amount,true", "currency,true", "orderId,true", "intentId,true"})
    void shouldRejectSignedIntegrityMismatchesWithoutChangingState(String mismatch, boolean declined) throws IOException, InterruptedException {
        PaymentAttempt attempt = pending();
        createIntent.create(attempt.getId());
        if (declined) markFailed.markFailed(attempt.getId());
        PaymentAttempt before = getAttempt.getInternal(attempt.getId());
        JsonObject event = event(before, "payment_intent.succeeded");
        JsonObject object = event.getAsJsonObject("data").getAsJsonObject("object");
        switch (mismatch) {
            case "amount" -> object.addProperty("amount", 1);
            case "currency" -> object.addProperty("currency", "usd");
            case "orderId" -> object.getAsJsonObject("metadata").addProperty("orderId", UUID.randomUUID().toString());
            case "intentId" -> object.addProperty("id", "pi_other");
            default -> throw new AssertionError("Unknown integrity mismatch");
        }

        assertThat(post(event).statusCode()).isEqualTo(409);

        assertThat(getAttempt.getInternal(attempt.getId())).usingRecursiveComparison().isEqualTo(before);
        assertThat(events.count()).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRequireTheFullReceivedAmountOnSuccessfulEvents(boolean amountReceivedMissing)
            throws IOException, InterruptedException {
        PaymentAttempt attempt = pending();
        JsonObject envelope = event(attempt, "payment_intent.succeeded");
        JsonObject intent = envelope.getAsJsonObject("data").getAsJsonObject("object");
        if (amountReceivedMissing) {
            intent.remove("amount_received");
        } else {
            intent.addProperty("amount_received", intent.get("amount").getAsLong() - 1);
        }

        assertThat(post(envelope).statusCode()).isEqualTo(409);
        assertThat(getAttempt.getInternal(attempt.getId())).usingRecursiveComparison().isEqualTo(attempt);
        assertThat(events.count()).isZero();
    }

    @Test
    void shouldAcknowledgeOnlyVerifiedUnsupportedEventsWithoutMutation() throws IOException, InterruptedException {
        PaymentAttempt attempt = pending();
        JsonObject event = event(attempt, "customer.created");

        assertThat(post(event).statusCode()).isEqualTo(200);

        assertThat(events.count()).isZero();
        assertThat(getAttempt.getInternal(attempt.getId())).usingRecursiveComparison().isEqualTo(attempt);
    }

    @Test
    void shouldRollBackTheStateAndProviderLinkWhenTheEventInsertFails() throws IOException, InterruptedException {
        PaymentAttempt attempt = pending();
        JsonObject event = event(attempt, "payment_intent.succeeded");
        jdbcTemplate.execute("""
                ALTER TABLE payment.stripe_webhook_events ADD CONSTRAINT test_reject_event
                CHECK (event_type <> 'payment_intent.succeeded')
                """);
        try {
            assertThatThrownBy(() -> process(event)).isInstanceOf(DataIntegrityViolationException.class);
            HttpResponse<String> failed = post(event);
            assertThat(failed.statusCode()).isEqualTo(500);
            assertThat(failed.body()).doesNotContain(SECRET, "stripe_webhook_events", "stackTrace");
        } finally {
            jdbcTemplate.execute("ALTER TABLE payment.stripe_webhook_events DROP CONSTRAINT test_reject_event");
        }
        assertThat(events.count()).isZero();
        assertThat(getAttempt.getInternal(attempt.getId())).usingRecursiveComparison().isEqualTo(attempt);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldPreserveVerifiedSuccessRegardlessOfFailureDeliveryOrder(boolean failureFirst) throws IOException, InterruptedException {
        PaymentAttempt attempt = pending();
        jdbcTemplate.update("UPDATE payment.payment_attempts SET checkout_id = ? WHERE id = ?", UUID.randomUUID(), attempt.getId());
        JsonObject success = event(attempt, "payment_intent.succeeded");
        JsonObject failure = event(attempt, "payment_intent.payment_failed");

        assertThat(post(failureFirst ? failure : success).statusCode()).isEqualTo(200);
        assertThat(post(failureFirst ? success : failure).statusCode()).isEqualTo(200);

        PaymentAttempt paid = getAttempt.getInternal(attempt.getId());
        assertThat(paid.getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(events.count()).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM payment.payment_outbox", Long.class)).isEqualTo(1);
        assertThat(post(event(attempt, "payment_intent.succeeded")).statusCode()).isEqualTo(200);
        assertThat(getAttempt.getInternal(attempt.getId())).usingRecursiveComparison().isEqualTo(paid);
        assertThat(events.count()).isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM payment.payment_outbox", Long.class)).isEqualTo(1);
    }

    @Test
    void shouldResumeADeclinedPaymentByRetrievingOnlyItsBoundIntent() throws IOException, InterruptedException {
        PaymentAttempt attempt = pending();
        String intentId = createIntent.create(attempt.getId()).stripePaymentIntentId();
        assertThat(post(event(attempt, "payment_intent.payment_failed")).statusCode()).isEqualTo(200);
        when(gateway.retrieve(intentId)).thenReturn(intent(attempt, intentId, StripeTestEvents.newSecret()));

        assertThat(createIntent.create(attempt.getId()).stripePaymentIntentId()).isEqualTo(intentId);

        verify(gateway, times(1)).create(any());
        verify(gateway, times(1)).retrieve(intentId);
        assertThat(getAttempt.getInternal(attempt.getId()).getStatus()).isEqualTo(PaymentStatus.FAILED);
    }

    @Test
    void shouldRecoverAPreviouslyFailedUnattachedAttemptOnVerifiedSuccess() {
        PaymentAttempt attempt = pending();
        markFailed.markFailed(attempt.getId());
        PaymentAttempt before = getAttempt.getInternal(attempt.getId());

        process(event(before, "payment_intent.succeeded"));

        assertThat(events.count()).isEqualTo(1);
        assertThat(getAttempt.getInternal(attempt.getId()).getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(getAttempt.getInternal(attempt.getId()).getStripePaymentIntentId()).isEqualTo("pi_" + attempt.getId());
    }

    @Test
    void shouldRejectReusingAnEventIdentityForAnotherType() throws IOException, InterruptedException {
        PaymentAttempt attempt = pending();
        JsonObject success = event(attempt, "payment_intent.succeeded");
        assertThat(post(success).statusCode()).isEqualTo(200);
        JsonObject conflict = event(attempt, "payment_intent.payment_failed");
        conflict.addProperty("id", success.get("id").getAsString());

        assertThat(post(conflict).statusCode()).isEqualTo(409);

        assertThat(events.count()).isEqualTo(1);
        assertThat(getAttempt.getInternal(attempt.getId()).getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"duplicate-success", "distinct-success", "success-and-failure"})
    @Timeout(60)
    void shouldSerializeConcurrentWebhookDeliveriesWithoutLosingSuccess(String scenario) throws InterruptedException, ExecutionException, TimeoutException {
        PaymentAttempt attempt = pending();
        jdbcTemplate.update("UPDATE payment.payment_attempts SET checkout_id = ? WHERE id = ?", UUID.randomUUID(), attempt.getId());
        JsonObject event = event(attempt, "payment_intent.succeeded");
        JsonObject other = scenario.equals("duplicate-success") ? event
                : event(attempt, scenario.equals("distinct-success") ? "payment_intent.succeeded" : "payment_intent.payment_failed");
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        List<Future<HttpResponse<String>>> futures = new ArrayList<>();
        try {
            transactionTemplate.executeWithoutResult(status -> {
                jdbcTemplate.queryForObject("SELECT id FROM payment.payment_attempts WHERE id = ? FOR UPDATE", UUID.class, attempt.getId());
                for (int index = 0; index < 2; index++) {
                    JsonObject delivery = index == 0 ? event : other;
                    futures.add(executor.submit(() -> {
                        ready.countDown();
                        if (!start.await(5, TimeUnit.SECONDS)) {
                            throw new AssertionError("Webhook worker start timed out");
                        }
                        return post(delivery);
                    }));
                }
                awaitReady(ready);
                start.countDown();
                awaitBlockedReads();
            });
            for (Future<HttpResponse<String>> future : futures) {
                assertThat(future.get(25, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
            }
            assertThat(getAttempt.getInternal(attempt.getId()).getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
            assertThat(events.count()).isEqualTo(scenario.equals("duplicate-success") ? 1 : 2);
            assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM payment.payment_outbox", Long.class)).isEqualTo(1);
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
        }
    }

    private void awaitReady(CountDownLatch ready) {
        try {
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted waiting for webhook workers", exception);
        }
    }

    private void awaitBlockedReads() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            jdbcTemplate.execute("SELECT pg_stat_clear_snapshot()");
            Long blocked = jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()
                    AND wait_event_type = 'Lock' AND lower(ltrim(query)) LIKE 'select%'
                    """, Long.class);
            if (blocked == 2) {
                return;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
        throw new AssertionError("Both webhook transactions must lock before reading mutable state");
    }

    private PaymentAttempt pending() {
        UUID id = createAttempt.create(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, UUID.randomUUID(), new BigDecimal("10.50"), "EUR")).getId();
        return getAttempt.getInternal(id);
    }

    private StripeIntent intent(PaymentAttempt attempt, String intentId, String clientSecret) {
        return new StripeIntent(intentId, 1050L, "eur", Map.of("paymentAttemptId", attempt.getId().toString(),
                "orderId", attempt.getOrderId().toString()), clientSecret);
    }

    private JsonObject event(PaymentAttempt attempt, String type) {
        return StripeTestEvents.event(attempt, "evt_" + UUID.randomUUID(), type, "pi_" + attempt.getId(), 1050);
    }

    private void process(JsonObject event) {
        byte[] raw = event.toString().getBytes(StandardCharsets.UTF_8);
        processor.process(verifier.verify(raw, StripeTestEvents.signature(event.toString(), SECRET)).orElseThrow());
    }

    private HttpResponse<String> post(JsonObject event) throws IOException, InterruptedException {
        return post(event.toString(), StripeTestEvents.signature(event.toString(), SECRET));
    }

    private HttpResponse<String> post(String payload, String signature) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + PATH))
                .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json");
        if (signature != null) {
            request.header("Stripe-Signature", signature);
        }
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.POST(HttpRequest.BodyPublishers.ofString(payload)).build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
