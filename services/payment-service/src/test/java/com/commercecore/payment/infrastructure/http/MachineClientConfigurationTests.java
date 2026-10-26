package com.commercecore.payment.infrastructure.http;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MachineClientConfigurationTests {
    private final AtomicInteger tokenCalls = new AtomicInteger();
    private final AtomicInteger businessCalls = new AtomicInteger();
    private final AtomicInteger authenticatedCalls = new AtomicInteger();
    private volatile String mode = "valid";
    private HttpServer server;
    private ExecutorService workers;
    private ClientHttpRequestInterceptor authentication;
    private RestClient client;

    @BeforeEach
    void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        workers = Executors.newCachedThreadPool();
        server.setExecutor(workers);
        server.createContext("/oauth2/token", exchange -> {
            tokenCalls.incrementAndGet();
            String expected = "Basic " + Base64.getEncoder().encodeToString(
                    "payment-service:test-only-client-credential".getBytes(StandardCharsets.UTF_8));
            boolean authenticated = expected.equals(exchange.getRequestHeaders().getFirst("Authorization"));
            String form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            boolean allowed = form.contains("grant_type=client_credentials");
            int status = !authenticated || mode.equals("invalid") ? 401 : mode.equals("unavailable") ? 503 : 200;
            if (!allowed) status = 400;
            String body = status == 200
                    ? "{\"access_token\":\"test-only-machine-token\",\"token_type\":\"Bearer\",\"expires_in\":"
                        + (mode.equals("near-expiry") ? 1 : 300) + "}"
                    : "{\"error\":\"" + (status == 401 ? "invalid_client" : "temporarily_unavailable") + "\"}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (var output = exchange.getResponseBody()) { output.write(bytes); }
        });
        server.createContext("/", exchange -> {
            businessCalls.incrementAndGet();
            if ("Bearer test-only-machine-token".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                authenticatedCalls.incrementAndGet();
            }
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        var configuration = new MachineClientConfiguration();
        var registrations = configuration.machineClientRegistrations(url() + "/oauth2/token", "test-only-client-credential");
        authentication = configuration.machineAuthentication(registrations);
        client = RestClient.builder().baseUrl(url()).requestInterceptor(authentication).build();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        workers.shutdownNow();
    }

    @Test
    void shouldShareOneCurrentMachineTokenAcrossConcurrentBackgroundCalls() throws Exception {
        try (var callers = Executors.newFixedThreadPool(8)) {
            var futures = java.util.stream.IntStream.range(0, 16).mapToObj(index -> callers.submit(() -> {
                client.get().uri("/resource").retrieve().toBodilessEntity();
                return true;
            })).toList();
            for (var future : futures) assertThat(future.get(15, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(tokenCalls.get()).isEqualTo(1);
        assertThat(authenticatedCalls.get()).isEqualTo(16);
        mode = "unavailable";
        client.get().uri("/resource").retrieve().toBodilessEntity();
        assertThat(tokenCalls.get()).isEqualTo(1);
        assertThat(authenticatedCalls.get()).isEqualTo(17);
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid", "unavailable"})
    void shouldFailClosedAndRecoverWithoutSendingAnAnonymousBusinessRequest(String failure) {
        mode = failure;
        assertThatThrownBy(() -> client.get().uri("/resource").retrieve().toBodilessEntity())
                .isInstanceOf(RestClientException.class).hasMessage("Service authentication is unavailable")
                .hasCauseInstanceOf(org.springframework.security.oauth2.core.OAuth2AuthorizationException.class);
        assertThat(businessCalls.get()).isZero();
        mode = "valid";
        client.get().uri("/resource").retrieve().toBodilessEntity();
        assertThat(tokenCalls.get()).isEqualTo(2);
        assertThat(authenticatedCalls.get()).isEqualTo(1);
    }

    @Test
    void shouldReplaceATokenNearExpiryWithoutSleeping() {
        mode = "near-expiry";
        client.get().uri("/resource").retrieve().toBodilessEntity();
        mode = "valid";
        client.get().uri("/resource").retrieve().toBodilessEntity();
        assertThat(tokenCalls.get()).isEqualTo(2);
        assertThat(authenticatedCalls.get()).isEqualTo(2);
    }

    @Test
    void shouldAuthenticateBackgroundFulfillmentWithoutCustomerContext() {
        assertThat(org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication()).isNull();
        var fulfillment = new CheckoutFulfillmentClient(url(), authentication);
        var claim = new com.commercecore.payment.infrastructure.persistence.PaymentOutboxStore.Claim(
                java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), java.util.UUID.randomUUID(),
                java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), 1);
        fulfillment.notifyPaymentSucceeded(claim);
        assertThat(tokenCalls.get()).isEqualTo(1);
        assertThat(businessCalls.get()).isEqualTo(1);
        assertThat(authenticatedCalls.get()).isEqualTo(1);
    }

    @Test
    void shouldClassifyMachineAuthenticationFailureAsRetryableForOutboxDelivery() {
        mode = "invalid";
        var fulfillment = new CheckoutFulfillmentClient(url(), authentication);
        var claim = new com.commercecore.payment.infrastructure.persistence.PaymentOutboxStore.Claim(
                java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), java.util.UUID.randomUUID(),
                java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), 1);
        assertThatThrownBy(() -> fulfillment.notifyPaymentSucceeded(claim))
                .isInstanceOfSatisfying(com.commercecore.payment.application.outbox.PaymentDeliveryException.class,
                        failure -> assertThat(failure.kind()).isEqualTo(
                                com.commercecore.payment.application.outbox.PaymentDeliveryException.Kind.RETRYABLE));
        assertThat(businessCalls.get()).isZero();
    }

    private String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }
}
