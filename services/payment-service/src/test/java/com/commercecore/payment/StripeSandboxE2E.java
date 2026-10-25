package com.commercecore.payment;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.commercecore.payment.application.CreatePaymentAttemptCommand;
import com.commercecore.payment.application.CreatePaymentAttemptService;
import com.commercecore.payment.application.GetPaymentAttemptService;
import com.commercecore.payment.application.stripe.CreateStripePaymentIntentService;
import com.commercecore.payment.application.stripe.StripePaymentGateway;
import com.commercecore.payment.domain.PaymentStatus;
import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
import com.commercecore.payment.infrastructure.stripe.StripeGatewayException;
import com.commercecore.payment.infrastructure.stripe.StripeSdkPaymentGateway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

// Intentionally outside Surefire's default *Test/*Tests patterns; manual opt-in only.
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT, properties = {
        "server.port=18086",
        "server.address=127.0.0.1",
        "spring.main.banner-mode=off",
        "spring.jpa.show-sql=false",
        "logging.level.root=OFF",
        "logging.level.com.stripe=OFF",
        "logging.level.com.commercecore.payment.StripeSandboxE2E=INFO"})
class StripeSandboxE2E {
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }


    private static final Logger LOGGER = LoggerFactory.getLogger(StripeSandboxE2E.class);
    private static final String WEBHOOK_URL = "http://localhost:18086/api/v1/payments/stripe/webhook";
    private static final Duration WEBHOOK_WAIT = Duration.ofSeconds(120);
    private static final String WEBHOOK_DIAGNOSTIC = "Sandbox success webhook was not received. Inspect the Stripe CLI listener, "
            + "forward URL, webhook secret configuration, and the sandbox PaymentIntent state. No secrets should be logged.";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void sandboxConfiguration(DynamicPropertyRegistry registry) {
        if (!"true".equals(System.getenv("COMMERCECORE_STRIPE_SANDBOX_E2E"))) {
            throw new IllegalStateException("Manual sandbox E2E requires COMMERCECORE_STRIPE_SANDBOX_E2E=true");
        }
        String secretKey = System.getenv("STRIPE_SECRET_KEY");
        if (secretKey == null || !secretKey.startsWith("sk_test_") || secretKey.length() == "sk_test_".length()) {
            throw new IllegalStateException("Manual sandbox E2E requires a test-mode STRIPE_SECRET_KEY; live keys are rejected");
        }
        String webhookSecret = System.getenv("STRIPE_WEBHOOK_SECRET");
        if (webhookSecret == null || webhookSecret.isBlank()) {
            throw new IllegalStateException("Manual sandbox E2E requires STRIPE_WEBHOOK_SECRET from the forwarding listener");
        }
        // Bind the validated values, preventing other property sources from selecting a live key.
        registry.add("commercecore.stripe.secret-key", () -> secretKey);
        registry.add("commercecore.stripe.webhook-secret", () -> webhookSecret);
    }

    private final int port;
    private final CreatePaymentAttemptService createAttempt;
    private final GetPaymentAttemptService getAttempt;
    private final CreateStripePaymentIntentService createIntent;
    private final StripePaymentGateway gateway;
    private final JdbcTemplate jdbcTemplate;

    @Autowired
    StripeSandboxE2E(@LocalServerPort int port, CreatePaymentAttemptService createAttempt,
                     GetPaymentAttemptService getAttempt, CreateStripePaymentIntentService createIntent,
                     StripePaymentGateway gateway, JdbcTemplate jdbcTemplate) {
        this.port = port;
        this.createAttempt = createAttempt;
        this.getAttempt = getAttempt;
        this.createIntent = createIntent;
        this.gateway = gateway;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Test
    @Timeout(240)
    void shouldReceiveVerifiedSuccessFromTheRealStripeSandbox() throws InterruptedException {
        assertThat(port).isEqualTo(18086);
        if (!(gateway instanceof StripeSdkPaymentGateway)) {
            throw new AssertionError("The manual sandbox E2E requires the production Stripe adapter");
        }
        UUID orderId = UUID.randomUUID();
        UUID paymentId = createAttempt.create(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, orderId, new BigDecimal("12.34"), "RON")).getId();
        String intentId;
        try {
            intentId = createIntent.create(paymentId).stripePaymentIntentId();
        } catch (StripeGatewayException exception) {
            // Provider diagnostics can contain sensitive response details; keep the manual failure safe.
            throw new AssertionError("Sandbox PaymentIntent creation failed. Check test-mode Stripe configuration and connectivity.");
        }
        if (intentId == null || !intentId.matches("pi_[A-Za-z0-9]+")) {
            throw new AssertionError("Stripe did not return a valid PaymentIntent identifier");
        }
        PaymentAttempt pending = getAttempt.getInternal(paymentId);
        assertThat(pending.getStatus()).isEqualTo(PaymentStatus.PENDING);
        assertAuthoritativeValues(pending, paymentId, orderId, intentId);
        assertThat(jdbcTemplate.queryForList("""
                SELECT column_name FROM information_schema.columns
                WHERE table_schema = 'payment' AND table_name IN ('payment_attempts', 'stripe_webhook_events')
                """, String.class)).doesNotContain("client_secret", "payload");

        LOGGER.info("PaymentAttempt UUID: {}", paymentId);
        LOGGER.info("Stripe PaymentIntent ID: {}", intentId);
        LOGGER.info("Webhook URL: {}", WEBHOOK_URL);
        LOGGER.info("Waiting for Stripe webhook (up to 120 seconds).");

        PaymentAttempt succeeded = awaitSuccess(paymentId);

        assertAuthoritativeValues(succeeded, paymentId, orderId, intentId);
        assertThat(succeeded.getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(succeeded.getCreatedAt()).isEqualTo(pending.getCreatedAt());
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM payment.stripe_webhook_events
                WHERE payment_attempt_id = ?
                AND event_type IN ('payment_intent.succeeded', 'payment_intent.payment_failed')
                """, Long.class, paymentId)).isEqualTo(1);
    }

    private PaymentAttempt awaitSuccess(UUID paymentId) throws InterruptedException {
        long deadline = System.nanoTime() + WEBHOOK_WAIT.toNanos();
        while (System.nanoTime() < deadline) {
            PaymentAttempt attempt = getAttempt.getInternal(paymentId);
            if (attempt.getStatus() == PaymentStatus.SUCCEEDED) {
                return attempt;
            }
            if (attempt.getStatus() == PaymentStatus.FAILED) {
                throw new AssertionError("Sandbox PaymentAttempt " + paymentId + " reached FAILED. " + WEBHOOK_DIAGNOSTIC);
            }
            TimeUnit.MILLISECONDS.sleep(500);
        }
        throw new AssertionError(WEBHOOK_DIAGNOSTIC);
    }

    private void assertAuthoritativeValues(PaymentAttempt attempt, UUID paymentId, UUID orderId, String intentId) {
        assertThat(attempt.getId()).isEqualTo(paymentId);
        assertThat(attempt.getOrderId()).isEqualTo(orderId);
        if (!intentId.equals(attempt.getStripePaymentIntentId())) {
            throw new AssertionError("Persisted provider identity does not match the sandbox PaymentIntent");
        }
        assertThat(attempt.getAmount()).isEqualByComparingTo("12.34");
        assertThat(attempt.getCurrency()).isEqualTo("RON");
    }
}
