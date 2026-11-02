package com.commercecore.gateway;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewaySecurityIntegrationTests {
    private static final AtomicInteger CALLS = new AtomicInteger();
    private static final AtomicReference<String> AUTHORIZATION = new AtomicReference<>();
    private static final AtomicReference<String> PATH = new AtomicReference<>();
    private static final AtomicReference<Boolean> SPOOFED = new AtomicReference<>();
    private static final AtomicReference<byte[]> BODY = new AtomicReference<>();
    private static final HttpServer DOWNSTREAM = downstream();

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
        for (String service : List.of("IDENTITY", "CATALOG", "CART", "CHECKOUT", "ORDER", "PAYMENT", "INVENTORY")) {
            registry.add(service + "_SERVICE_URL", () -> "http://localhost:" + DOWNSTREAM.getAddress().getPort());
        }
    }

    private final int port;

    @Test
    void shouldRequireAuthenticationAndRouteAssistantMessagesWithoutGrantingCommercialWritePermissions() throws Exception {
        int before = CALLS.get();
        String path = "/api/v1/catalog-assistant/messages";
        assertThat(request("POST", path, null).statusCode()).isEqualTo(401);
        assertThat(CALLS.get()).isEqualTo(before);
        String token = TestIdentity.token(TestIdentity.CUSTOMER, "USER");
        assertThat(request("POST", path, token).statusCode()).isEqualTo(200);
        assertThat(PATH.get()).isEqualTo(path);
        assertThat(request("DELETE", path, token).statusCode()).isEqualTo(403);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRejectOversizedBodiesBeforeForwardingIncludingChunkedInput(boolean chunked) throws Exception {
        int before = CALLS.get();
        byte[] payload = new byte[1024 * 1024 + 1];
        var publisher = chunked ? HttpRequest.BodyPublishers.ofInputStream(() -> new java.io.ByteArrayInputStream(payload))
                : HttpRequest.BodyPublishers.ofByteArray(payload);
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/login"))
                .timeout(Duration.ofSeconds(15)).header("Content-Type", "application/json").POST(publisher).build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(413);
            assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo("REQUEST_TOO_LARGE");
            assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
            assertThat(CALLS.get()).isEqualTo(before);
        }
    }

    @Test
    void shouldPreserveBodiesAtTheDocumentedLimit() throws Exception {
        int before = CALLS.get();
        byte[] payload = "x".repeat(1024 * 1024).getBytes(StandardCharsets.UTF_8);
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/login"))
                .timeout(Duration.ofSeconds(15)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(payload)).build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertThat(client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
            assertThat(CALLS.get()).isEqualTo(before + 1);
            assertThat(BODY.get()).isEqualTo(payload);
        }
    }

    @Autowired
    GatewaySecurityIntegrationTests(@LocalServerPort int port) { this.port = port; }

    @ParameterizedTest
    @ValueSource(strings = {"register", "login", "refresh", "logout"})
    void shouldRoutePublicIdentityPosts(String endpoint) throws Exception {
        assertThat(request("POST", "/api/v1/auth/" + endpoint, null).statusCode()).isEqualTo(200);
    }

    @Test
    void shouldExposeOnlyBasicLocalHealthWithoutRoutingOperationalEndpoints() throws Exception {
        int before = CALLS.get();
        HttpResponse<String> health = request("GET", "/actuator/health", null);
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<Map<String, Object>>read(health.body(), "$"))
                .containsEntry("status", "UP").doesNotContainKeys("components", "details");
        var metrics = request("GET", "/actuator/prometheus", null);
        assertThat(metrics.statusCode()).isEqualTo(200);
        assertThat(metrics.body()).contains("jvm_memory_used_bytes");
        assertThat(request("GET", "/actuator/env", null).statusCode()).isEqualTo(401);
        assertThat(CALLS.get()).isEqualTo(before);
    }

    @Test
    void shouldRoutePublicCatalogAndJwksWithoutAuthentication() throws Exception {
        for (String path : List.of("/.well-known/jwks.json", "/api/v1/products?page=1&size=2", "/api/v1/categories")) {
            assertThat(request("GET", path, null).statusCode()).isEqualTo(200);
            assertThat(PATH.get()).isEqualTo(path);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://127.0.0.1:5173", "https://untrusted.invalid"})
    void shouldNotGrantCrossOriginReadAccessForDevelopmentOrUntrustedOrigins(String origin) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/products"))
                .timeout(Duration.ofSeconds(10)).header("Origin", origin).GET().build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
            assertThat(response.headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://127.0.0.1:5173", "https://untrusted.invalid"})
    void shouldDenyCrossOriginPreflightWithoutForwardingToTheCredentialEndpoint(String origin) throws Exception {
        int before = CALLS.get();
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/login"))
                .timeout(Duration.ofSeconds(10)).header("Origin", origin)
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "Content-Type,Authorization")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(401);
            assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
            assertThat(CALLS.get()).isEqualTo(before);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/carts", "/api/v1/checkouts/123", "/api/v1/orders/123", "/api/v1/payments/123", "/api/v1/auth/me"})
    void shouldRequireRealJwtAndForwardOriginalAuthorization(String path) throws Exception {
        assertThat(request("GET", path, null).statusCode()).isEqualTo(401);
        String token = TestIdentity.token(TestIdentity.CUSTOMER, "USER");
        assertThat(request("GET", path, token).statusCode()).isEqualTo(200);
        assertThat(AUTHORIZATION.get().equals("Bearer " + token)).isTrue();
        assertThat(SPOOFED.get()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "DELETE"})
    void shouldRestrictCatalogWritesToAdmin(String method) throws Exception {
        String path = "/api/v1/categories" + (method.equals("POST") ? "" : "/123");
        HttpResponse<String> forbidden = request(method, path, TestIdentity.token(TestIdentity.CUSTOMER, "USER"));
        assertThat(forbidden.statusCode()).isEqualTo(403);
        assertThat(JsonPath.<String>read(forbidden.body(), "$.code")).isEqualTo("ACCESS_DENIED");
        assertThat(request(method, path, TestIdentity.token(TestIdentity.CUSTOMER, "ADMIN")).statusCode()).isEqualTo(200);
    }

    @Test
    void shouldRestrictInventoryToAdmin() throws Exception {
        assertThat(request("POST", "/api/v1/inventory-items", TestIdentity.token(TestIdentity.CUSTOMER, "USER")).statusCode()).isEqualTo(403);
        assertThat(request("POST", "/api/v1/inventory-items", TestIdentity.token(TestIdentity.CUSTOMER, "ADMIN")).statusCode()).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"malformed", "forged", "key", "expired", "issuer", "audience", "subject", "roles", "not-before", "algorithm", "token-kind"})
    void shouldRejectUntrustedJwtUsingActualNimbusAndLocalJwks(String defect) throws Exception {
        int before = CALLS.get();
        HttpResponse<String> response = request("GET", "/api/v1/carts", TestIdentity.invalidToken(defect));
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo("AUTHENTICATION_REQUIRED");
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(CALLS.get()).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/oauth2/token", "/internal", "/internal/v1/orders/123", "/internal/v1/inventory-reservations/123",
            "/internal/v1/checkouts/123/payment-succeeded", "/unknown", "/api/v1/unknown"})
    void shouldNeverRouteInternalOrUnknownPathsEvenForAdmin(String path) throws Exception {
        int before = CALLS.get();
        assertThat(request("GET", path, null).statusCode()).isEqualTo(401);
        assertThat(request("GET", path, TestIdentity.token(TestIdentity.CUSTOMER, "ADMIN")).statusCode()).isEqualTo(403);
        assertThat(CALLS.get()).isEqualTo(before);
    }

    @Test
    void shouldKeepStripeWebhookOnDirectSignatureVerifiedIngress() throws Exception {
        int before = CALLS.get();
        assertThat(request("POST", "/api/v1/payments/stripe/webhook", TestIdentity.token(TestIdentity.CUSTOMER, "ADMIN")).statusCode()).isEqualTo(403);
        assertThat(CALLS.get()).isEqualTo(before);
    }

    @Test
    void shouldGeneratePreserveAndReplaceCorrelationIdsAcrossTheActualGateway() throws Exception {
        for (String supplied : java.util.Arrays.asList(null, "client-123", "bad value", "x".repeat(65))) {
            var response = request("GET", "/api/v1/products", null, supplied);
            assertThat(response.statusCode()).isEqualTo(200);
            String effective = response.headers().firstValue("X-Correlation-Id").orElseThrow();
            assertThat(response.headers().firstValue("X-Test-Correlation-Id")).contains(effective);
            if ("client-123".equals(supplied)) assertThat(effective).isEqualTo(supplied);
            else assertThat(java.util.UUID.fromString(effective).toString()).isEqualTo(effective);
        }
    }

    @Test
    void shouldKeepConcurrentReactiveRequestsIsolated() throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            var calls = java.util.stream.IntStream.range(0, 16).mapToObj(index -> {
                String id = "parallel-" + index;
                var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/products"))
                        .header("X-Correlation-Id", id).timeout(Duration.ofSeconds(15)).GET().build();
                return client.sendAsync(request, HttpResponse.BodyHandlers.ofString()).thenAccept(response -> {
                    assertThat(response.statusCode()).isEqualTo(200);
                    assertThat(response.headers().firstValue("X-Correlation-Id")).contains(id);
                    assertThat(response.headers().firstValue("X-Test-Correlation-Id")).contains(id);
                });
            }).toList();
            java.util.concurrent.CompletableFuture.allOf(calls.toArray(java.util.concurrent.CompletableFuture[]::new))
                    .get(20, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    private HttpResponse<String> request(String method, String path, String token) throws Exception {
        return request(method, path, token, null);
    }

    private HttpResponse<String> request(String method, String path, String token, String correlation) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(15)).header("Content-Type", "application/json")
                .header("X-User-Id", TestIdentity.OTHER.toString()).header("X-Roles", "ADMIN")
                .header("X-Authenticated-User", "spoofed").header("X-Username", "spoofed");
        if (correlation != null) request.header("X-Correlation-Id", correlation);
        if (token != null) request.header("Authorization", "Bearer " + token);
        request.method(method, method.equals("POST") || method.equals("PUT") ? HttpRequest.BodyPublishers.ofString("{}")
                : HttpRequest.BodyPublishers.noBody());
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private static HttpServer downstream() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                CALLS.incrementAndGet();
                AUTHORIZATION.set(exchange.getRequestHeaders().getFirst("Authorization"));
                PATH.set(exchange.getRequestURI().toString());
                SPOOFED.set(List.of("X-User-Id", "X-Roles", "X-Authenticated-User", "X-Username").stream()
                        .anyMatch(header -> exchange.getRequestHeaders().containsKey(header)));
                BODY.set(exchange.getRequestBody().readAllBytes());
                byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("X-Test-Correlation-Id", exchange.getRequestHeaders().getFirst("X-Correlation-Id"));
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (var output = exchange.getResponseBody()) { output.write(body); }
            });
            server.start();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
            return server;
        } catch (java.io.IOException exception) {
            throw new AssertionError("Cannot start downstream HTTP fixture", exception);
        }
    }
}
