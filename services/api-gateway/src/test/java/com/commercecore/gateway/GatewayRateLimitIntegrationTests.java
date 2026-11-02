package com.commercecore.gateway;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Timeout(90)
class GatewayRateLimitIntegrationTests {
    private static final AtomicInteger CALLS = new AtomicInteger();
    private static final HttpServer DOWNSTREAM = downstream();
    private final int port;

    @Autowired
    GatewayRateLimitIntegrationTests(@LocalServerPort int port) {
        this.port = port;
    }

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
        registry.add("IDENTITY_SERVICE_URL", () -> "http://localhost:" + DOWNSTREAM.getAddress().getPort());
    }

    @AfterAll
    static void stopDownstream() {
        DOWNSTREAM.stop(0);
    }

    @ParameterizedTest
    @CsvSource({"login,30", "register,10", "refresh,60"})
    void shouldBoundCredentialRequestsBeforeForwardingWithoutTrustingSpoofedPeerHeaders(String operation, int limit)
            throws Exception {
        int before = CALLS.get();
        try (HttpClient client = HttpClient.newHttpClient()) {
            for (int request = 0; request < limit; request++) {
                assertThat(send(client, operation).statusCode()).isEqualTo(200);
            }
            HttpResponse<String> limited = send(client, operation);
            assertThat(limited.statusCode()).isEqualTo(429);
            assertThat(limited.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
            assertThat(limited.headers().firstValue("Cache-Control")).contains("no-store");
            assertThat(Long.parseLong(limited.headers().firstValue("Retry-After").orElseThrow())).isBetween(1L, 60L);
            assertThat(limited.headers().firstValue("X-Correlation-Id")).contains("rate-check");
            assertThat(JsonPath.<String>read(limited.body(), "$.code")).isEqualTo("REQUEST_RATE_LIMITED");
            assertThat(CALLS.get()).isEqualTo(before + limit);
            var metrics = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/prometheus"))
                    .timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(metrics.statusCode()).isEqualTo(200);
            assertThat(metrics.body()).containsPattern("commercecore_gateway_rate_limited_total\\{[^\\n]*operation=\""
                    + operation + "\"[^\\n]*} 1\\.0");
        }
    }

    private HttpResponse<String> send(HttpClient client, String operation) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/" + operation))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                .header("X-Forwarded-For", "192.0.2." + CALLS.get())
                .header("Forwarded", "for=198.51.100." + CALLS.get())
                .header("X-Correlation-Id", "rate-check").POST(HttpRequest.BodyPublishers.ofString("{}")).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static HttpServer downstream() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                CALLS.incrementAndGet();
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, 2);
                try (var output = exchange.getResponseBody()) {
                    output.write("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
            });
            server.start();
            return server;
        } catch (java.io.IOException failure) {
            throw new AssertionError("Cannot start credential downstream fixture", failure);
        }
    }
}
