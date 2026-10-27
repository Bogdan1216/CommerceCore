package com.commercecore.order;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.commercecore.order.application.CreateOrderService;
import com.commercecore.order.application.CreateOrderCommand;
import com.commercecore.order.application.CreateOrderItemCommand;
import com.commercecore.order.application.EnsureOrderService;
import com.commercecore.order.application.OrderIdentityConflictException;
import java.math.BigDecimal;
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
    private final CreateOrderService creator;
    private final EnsureOrderService ensure;

    @Autowired
    ResourceAuthorizationIntegrationTests(@LocalServerPort int port, JdbcTemplate jdbc, CreateOrderService creator, EnsureOrderService ensure) {
        this.port = port;
        this.jdbc = jdbc;
        this.creator = creator;
        this.ensure = ensure;
    }

    @BeforeEach
    void clearData() {
        jdbc.execute("TRUNCATE orders.orders CASCADE");
    }

    @Test
    void shouldRejectMissingBearerOnProtectedOperations() throws Exception {
        assertThat(request("GET", "/api/v1/orders/00000000-0000-0000-0000-000000000001", "{}", null).statusCode()).isEqualTo(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"malformed", "forged", "key", "expired", "issuer", "audience", "subject", "roles", "not-before", "algorithm", "token-kind"})
    void shouldRejectUntrustedJwtThroughTheRealJwksAndFilterChain(String defect) throws Exception {
        String token = TestIdentity.invalidToken(defect);
        HttpResponse<String> response = request("GET", "/api/v1/orders/00000000-0000-0000-0000-000000000001", "{}", token);
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(response.body().contains(token)).isFalse();
    }

    private CreateOrderCommand command(UUID owner) {
        return new CreateOrderCommand(owner, "EUR", List.of(
                new CreateOrderItemCommand(UUID.randomUUID(), "Book", BigDecimal.TEN, 1)));
    }

    @Test
    void shouldEnforceOwnershipForReadAndCancelWithoutAdminImpersonation() throws Exception {
        var order = creator.create(command(TestIdentity.CUSTOMER));
        String path = "/api/v1/orders/" + order.getId();
        assertThat(order.getCustomerId()).isEqualTo(TestIdentity.CUSTOMER);
        for (String role : List.of("USER", "ADMIN")) {
            String other = TestIdentity.token(TestIdentity.OTHER, role);
            assertThat(request("GET", path, null, other).statusCode()).isEqualTo(404);
            assertThat(request("POST", path + "/cancel", null, other).statusCode()).isEqualTo(404);
        }
        assertThat(request("POST", path + "/cancel", null, null).statusCode()).isEqualTo(401);
        String owner = TestIdentity.token(TestIdentity.CUSTOMER, "USER");
        assertThat(request("GET", path, null, owner).statusCode()).isEqualTo(200);
        assertThat(request("POST", path + "/cancel", null, owner).statusCode()).isEqualTo(200);
    }

    @Test
    void shouldBindInternalReplayToPersistedCustomer() {
        UUID id = UUID.randomUUID(), checkout = UUID.randomUUID();
        var command = command(TestIdentity.CUSTOMER);
        var created = ensure.ensure(id, checkout, command);
        assertThat(ensure.ensure(id, checkout, command).getCustomerId()).isEqualTo(created.getCustomerId());
        var conflicting = new CreateOrderCommand(TestIdentity.OTHER, command.currency(), command.items());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> ensure.ensure(id, checkout, conflicting))
                .isInstanceOf(OrderIdentityConflictException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "user", "expired", "not-before", "issuer", "audience", "kind", "client", "roles", "key", "scope", "valid"})
    void shouldSeparateMachineCapabilitiesFromCustomerAuthentication(String defect) throws Exception {
        String token = switch (defect) {
            case "missing" -> null;
            case "user" -> TestIdentity.token(TestIdentity.CUSTOMER, "ADMIN");
            case "scope" -> TestIdentity.serviceToken("ungranted.internal", "");
            default -> TestIdentity.serviceToken("order.internal", defect);
        };
        int expected = defect.equals("valid") ? 404 : defect.equals("scope") ? 403 : 401;
        var response = request("PUT", "/internal/v1/orders/22d75292-35a8-444e-9824-002cad56bd89/paid", "{\"checkoutId\":\"7c34dfc6-e578-462c-8284-86f7ed5355e3\"}", token);
        assertThat(response.statusCode()).isEqualTo(expected);
        if (expected == 401 || expected == 403) {
            assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        }
    }

    @Test
    void shouldRejectMachineIdentityOnCustomerApi() throws Exception {
        assertThat(request("GET", "/api/v1/orders/0814fdea-d429-4b3c-a1fc-aa24ac46d60e", null, TestIdentity.serviceToken()).statusCode()).isEqualTo(401);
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

