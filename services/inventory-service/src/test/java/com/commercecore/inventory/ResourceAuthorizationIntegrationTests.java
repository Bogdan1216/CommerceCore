package com.commercecore.inventory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;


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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ResourceAuthorizationIntegrationTests {
    @Container @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");
    @DynamicPropertySource
    static void identity(DynamicPropertyRegistry registry) { TestIdentity.configure(registry); }
    private final JdbcTemplate jdbc;
    private final int port;


    @Autowired
    ResourceAuthorizationIntegrationTests(@LocalServerPort int port, JdbcTemplate jdbc) {
        this.port = port;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void clearData() {
        jdbc.execute("TRUNCATE inventory.inventory_items, inventory.inventory_reservations, inventory.cancelled_reservation_ids CASCADE");
    }

    @Test
    void shouldRejectMissingBearerOnProtectedOperations() throws Exception {
        assertThat(request("POST", "/api/v1/inventory-items", "{}", null).statusCode()).isEqualTo(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"malformed", "forged", "key", "expired", "issuer", "audience", "subject", "roles", "not-before", "algorithm", "token-kind"})
    void shouldRejectUntrustedJwtThroughTheRealJwksAndFilterChain(String defect) throws Exception {
        String token = TestIdentity.invalidToken(defect);
        HttpResponse<String> response = request("POST", "/api/v1/inventory-items", "{}", token);
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(response.body().contains(token)).isFalse();
    }

    @Test
    void shouldRequireAdminForStockAndServiceIdentityForInternalReservations() throws Exception {
        String body = "{\"productId\":\"" + UUID.randomUUID() + "\",\"initialOnHandQuantity\":10}";
        assertThat(request("POST", "/api/v1/inventory-items", body, TestIdentity.token(TestIdentity.CUSTOMER, "USER")).statusCode()).isEqualTo(403);
        assertThat(request("POST", "/api/v1/inventory-items", body, TestIdentity.token(TestIdentity.CUSTOMER, "ADMIN")).statusCode()).isEqualTo(201);
        HttpResponse<String> internal = request("PUT", "/internal/v1/inventory-reservations/" + UUID.randomUUID(),
                "{\"productId\":\"" + UUID.randomUUID() + "\",\"quantity\":1}", TestIdentity.serviceToken());
        assertThat(internal.statusCode()).isEqualTo(404);
        assertThat(JsonPath.<String>read(internal.body(), "$.code")).isEqualTo("INVENTORY_ITEM_NOT_FOUND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "user", "expired", "not-before", "issuer", "audience", "kind", "client", "roles", "key", "scope", "valid"})
    void shouldSeparateMachineCapabilitiesFromCustomerAuthentication(String defect) throws Exception {
        String token = switch (defect) {
            case "missing" -> null;
            case "user" -> TestIdentity.token(TestIdentity.CUSTOMER, "ADMIN");
            case "scope" -> TestIdentity.serviceToken("ungranted.internal", "");
            default -> TestIdentity.serviceToken("inventory.internal", defect);
        };
        int expected = defect.equals("valid") ? 404 : defect.equals("scope") ? 403 : 401;
        var response = request("PUT", "/internal/v1/inventory-reservations/7a805f4c-73d0-41f7-918d-dc3d1563848e", "{\"productId\":\"afb2bb94-f8fc-4ac1-a475-c23271a466cb\",\"quantity\":1}", token);
        assertThat(response.statusCode()).isEqualTo(expected);
        if (expected == 401 || expected == 403) {
            assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        }
    }

    @Test
    void shouldRejectMachineIdentityOnCustomerApi() throws Exception {
        assertThat(request("GET", "/api/v1/inventory-items", null, TestIdentity.serviceToken()).statusCode()).isEqualTo(401);
    }

    @Test
    void shouldExposeOperationalMetricsWithoutOpeningSensitiveEndpoints() throws Exception {
        var metrics = request("GET", "/actuator/prometheus", null, null);
        assertThat(metrics.statusCode()).isEqualTo(200);
        assertThat(metrics.body()).contains("jvm_memory_used_bytes", "hikaricp_connections_active");
        assertThat(metrics.headers().firstValue("X-Correlation-Id")).isPresent();
        assertThat(request("GET", "/actuator/env", null, null).statusCode()).isEqualTo(401);
    }

    private HttpResponse<String> request(String method, String path, String body, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(15)).header("Content-Type", "application/json")
                .header("X-User-Id", TestIdentity.OTHER.toString()).header("X-Roles", "ADMIN");
        if (token != null) request.header("Authorization", "Bearer " + token);
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}

