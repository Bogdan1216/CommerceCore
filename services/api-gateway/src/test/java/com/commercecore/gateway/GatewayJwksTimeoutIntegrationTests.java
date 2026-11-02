package com.commercecore.gateway;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;

import com.sun.net.httpserver.HttpServer;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayJwksTimeoutIntegrationTests {
    private static final CountDownLatch RELEASE = new CountDownLatch(1);
    private static final HttpServer KEYS = keys();
    private final int port;

    @Autowired
    GatewayJwksTimeoutIntegrationTests(@LocalServerPort int port) {
        this.port = port;
    }

    @DynamicPropertySource
    static void identity(DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
        registry.add("commercecore.security.jwks-uri", () -> "http://127.0.0.1:" + KEYS.getAddress().getPort() + "/jwks");
    }

    @AfterAll
    static void stopKeys() {
        RELEASE.countDown();
        KEYS.stop(0);
    }

    @Test
    void shouldBoundAnUnresponsiveKeyServerAndFailClosed() throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/carts/unknown"))
                .header("Authorization", "Bearer " + TestIdentity.token(TestIdentity.CUSTOMER, "USER"))
                .timeout(Duration.ofSeconds(15)).GET().build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo("AUTHENTICATION_UNAVAILABLE");
            assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
            assertThat(response.body()).doesNotContain("Exception", "127.0.0.1", "localhost");
        }
    }

    private static HttpServer keys() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/jwks", exchange -> {
                try {
                    RELEASE.await();
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                } finally {
                    exchange.close();
                }
            });
            server.start();
            return server;
        } catch (IOException failure) {
            throw new AssertionError("Cannot start the stalled key-server fixture", failure);
        }
    }
}
