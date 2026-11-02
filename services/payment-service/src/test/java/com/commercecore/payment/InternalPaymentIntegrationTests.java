package com.commercecore.payment;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.commercecore.payment.application.GetPaymentAttemptService;
import com.commercecore.payment.application.stripe.StripeIntent;
import com.commercecore.payment.application.stripe.StripeIntentRequest;
import com.commercecore.payment.application.stripe.StripePaymentGateway;
import com.commercecore.payment.domain.PaymentStatus;
import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
import com.commercecore.payment.infrastructure.stripe.StripeSettings;
import com.commercecore.payment.infrastructure.stripe.StripeConfigurationException;
import com.commercecore.payment.infrastructure.persistence.PaymentAttemptRepository;
import com.commercecore.payment.infrastructure.persistence.StripeWebhookEventRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InternalPaymentIntegrationTests {
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @MockitoBean
    private StripePaymentGateway gateway;

    @MockitoBean
    private StripeSettings settings;

    private final int port;
    private final PaymentAttemptRepository attempts;
    private final StripeWebhookEventRepository events;
    private final GetPaymentAttemptService reader;
    private final JdbcTemplate jdbc;
    private UUID paymentId;
    private UUID checkoutId;
    private UUID orderId;

    @Autowired
    InternalPaymentIntegrationTests(@LocalServerPort int port, PaymentAttemptRepository attempts,
            StripeWebhookEventRepository events, GetPaymentAttemptService reader, JdbcTemplate jdbc) {
        this.port = port;
        this.attempts = attempts;
        this.events = events;
        this.reader = reader;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void setup() {
        when(settings.requireSecretKey()).thenReturn("test-only-configured");
        when(settings.requireWebhookSecret()).thenReturn("test-only-configured");
        events.deleteAllInBatch();
        attempts.deleteAllInBatch();
        paymentId = UUID.randomUUID();
        checkoutId = UUID.randomUUID();
        orderId = UUID.randomUUID();
        Map<String, StripeIntent> providerIntents = new ConcurrentHashMap<>();
        when(gateway.create(any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            StripeIntentRequest request = invocation.getArgument(0);
            assertThat(request.idempotencyKey()).isEqualTo("commercecore-payment-attempt-" + paymentId);
            assertThat(request.paymentAttemptId()).isEqualTo(paymentId);
            StripeIntent intent = new StripeIntent("pi_internalTest", request.amount(), request.currency(),
                    Map.of("paymentAttemptId", request.paymentAttemptId().toString(), "orderId", request.orderId().toString()),
                    "test-only-client-token");
            providerIntents.put(intent.id(), intent);
            return intent;
        });
        when(gateway.retrieve(any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return providerIntents.get(invocation.getArgument(0, String.class));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"api", "webhook"})
    void shouldRejectMissingConfigurationBeforeCreatingPaymentAttempt(String missing) throws Exception {
        if (missing.equals("api")) {
            when(settings.requireSecretKey()).thenThrow(new StripeConfigurationException("API key absent"));
        } else {
            when(settings.requireWebhookSecret()).thenThrow(new StripeConfigurationException("Webhook secret absent"));
        }
        HttpResponse<String> response = put(body(checkoutId, orderId, "12.34", "RON"));
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(attempts.count()).isZero();
        verify(gateway, never()).create(any());
    }

    @Test
    void shouldInitializeUsingKnownIdentityAndRetrieveTheSameIntentOnReplay() throws Exception {
        HttpResponse<String> first = put(body(checkoutId, orderId, "12.34", "RON"));
        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(first.body(), "$.paymentAttemptId")).isEqualTo(paymentId.toString());
        assertThat(JsonPath.<String>read(first.body(), "$.stripePaymentIntentId")).isEqualTo("pi_internalTest");
        assertThat(JsonPath.<String>read(first.body(), "$.clientSecret")).isEqualTo("test-only-client-token");
        PaymentAttempt before = reader.getInternal(paymentId);
        assertThat(put(body(checkoutId, orderId, "12.3400", "RON")).statusCode()).isEqualTo(200);
        PaymentAttempt after = reader.getInternal(paymentId);
        assertThat(after.getCheckoutId()).isEqualTo(checkoutId);
        assertThat(after.getOrderId()).isEqualTo(orderId);
        assertThat(after.getAmount()).isEqualByComparingTo("12.34");
        assertThat(after.getStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(after.getCreatedAt()).isEqualTo(before.getCreatedAt());
        assertThat(after.getUpdatedAt()).isEqualTo(before.getUpdatedAt());
        assertThat(attempts.count()).isEqualTo(1);
        verify(gateway, times(1)).create(any());
        verify(gateway, times(1)).retrieve("pi_internalTest");
        assertThat(jdbc.queryForList("""
                SELECT column_name FROM information_schema.columns WHERE table_schema = 'payment'
                """, String.class)).doesNotContain("client_secret", "payload");
    }

    @ParameterizedTest
    @ValueSource(strings = {"checkout", "order", "amount", "currency"})
    void shouldRejectConflictingReuseBeforeCallingStripeAgain(String field) throws Exception {
        put(body(checkoutId, orderId, "12.34", "RON"));
        HttpResponse<String> conflict = put(body(field.equals("checkout") ? UUID.randomUUID() : checkoutId,
                field.equals("order") ? UUID.randomUUID() : orderId,
                field.equals("amount") ? "10.00" : "12.34", field.equals("currency") ? "EUR" : "RON"));
        assertThat(conflict.statusCode()).isEqualTo(409);
        assertThat(attempts.count()).isEqualTo(1);
        verify(gateway, times(1)).create(any());
        verify(gateway, never()).retrieve(any());
    }

    @Test
    void shouldInitializeOneLogicalAttemptUnderConcurrentRequests() throws Exception {
        String request = body(checkoutId, orderId, "12.34", "RON");
        CompletableFuture<HttpResponse<String>> first = CompletableFuture.supplyAsync(() -> uncheckedPut(request));
        CompletableFuture<HttpResponse<String>> second = CompletableFuture.supplyAsync(() -> uncheckedPut(request));
        HttpResponse<String> one = first.get(30, TimeUnit.SECONDS);
        HttpResponse<String> two = second.get(30, TimeUnit.SECONDS);
        assertThat(one.statusCode()).isEqualTo(200);
        assertThat(two.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(one.body(), "$.stripePaymentIntentId"))
                .isEqualTo(JsonPath.read(two.body(), "$.stripePaymentIntentId"));
        assertThat(attempts.count()).isEqualTo(1);
        assertThat(reader.getInternal(paymentId).getStatus()).isEqualTo(PaymentStatus.PENDING);
    }

    @Test
    void shouldRejectOldUnlinkedAttemptsBeforeProviderIdempotencyCanExpire() throws Exception {
        Instant createdAt = Instant.now().minus(Duration.ofHours(25));
        attempts.saveAndFlush(new PaymentAttempt(TestIdentity.CUSTOMER, paymentId, checkoutId, orderId, new BigDecimal("12.34"),
                "RON", createdAt, createdAt));
        HttpResponse<String> response = put(body(checkoutId, orderId, "12.34", "RON"));
        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(JsonPath.<String>read(response.body(), "$.title")).isEqualTo("Payment reconciliation required");
        verify(gateway, never()).create(any());
        verify(gateway, never()).retrieve(any());
        assertThat(attempts.count()).isEqualTo(1);
        assertThat(reader.getInternal(paymentId).getStripePaymentIntentId()).isNull();
    }

    private HttpResponse<String> uncheckedPut(String request) {
        try {
            return put(request);
        } catch (java.io.IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    @Test
    void shouldRecoverLostInitializationResponseAfterVerifiedPaymentSuccessWithoutAnotherIntent() throws Exception {
        assertThat(put(body(checkoutId, orderId, "12.34", "RON")).statusCode()).isEqualTo(200);
        PaymentAttempt linked = reader.getInternal(paymentId);
        // This fixture establishes terminal truth; verified webhook/outbox atomicity is tested separately.
        jdbc.update("UPDATE payment.payment_attempts SET status = 'SUCCEEDED' WHERE id = ?", paymentId);
        HttpResponse<String> recovered = put(body(checkoutId, orderId, "12.34", "RON"));
        assertThat(recovered.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(recovered.body(), "$.status")).isEqualTo("SUCCEEDED");
        assertThat(JsonPath.<String>read(recovered.body(), "$.stripePaymentIntentId")).isEqualTo(linked.getStripePaymentIntentId());
        verify(gateway, times(1)).create(any());
        verify(gateway, times(1)).retrieve(linked.getStripePaymentIntentId());
        assertThat(reader.getInternal(paymentId).getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
    }

    private String body(UUID checkout, UUID order, String amount, String currency) {
        return "{\"customerId\":\"" + TestIdentity.CUSTOMER + "\",\"checkoutId\":\"" + checkout + "\",\"orderId\":\"" + order
                + "\",\"amount\":" + amount + ",\"currency\":\"" + currency + "\"}";
    }

    private HttpResponse<String> put(String body) throws java.io.IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                + "/internal/v1/payment-attempts/" + paymentId + "/stripe-intent"))
                .timeout(Duration.ofSeconds(20)).header("Authorization", "Bearer " + TestIdentity.serviceToken()).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body)).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }
}
