package com.commercecore.cart;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.commercecore.cart.application.CreateCartService;
import com.commercecore.cart.application.AddCartItemService;
import com.commercecore.cart.application.AddCartItemCommand;
import com.commercecore.cart.application.GetCartService;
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
    private final CreateCartService creator;
    private final AddCartItemService add;
    private final GetCartService reader;

    @Autowired
    ResourceAuthorizationIntegrationTests(@LocalServerPort int port, JdbcTemplate jdbc, CreateCartService creator, AddCartItemService add, GetCartService reader) {
        this.port = port;
        this.jdbc = jdbc;
        this.creator = creator;
        this.add = add;
        this.reader = reader;
    }

    @BeforeEach
    void clearData() {
        jdbc.execute("TRUNCATE cart.carts CASCADE");
    }

    @Test
    void shouldRejectMissingBearerOnProtectedOperations() throws Exception {
        assertThat(request("POST", "/api/v1/carts", "{}", null).statusCode()).isEqualTo(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"malformed", "forged", "key", "expired", "issuer", "audience", "subject", "roles", "not-before", "algorithm", "token-kind"})
    void shouldRejectUntrustedJwtThroughTheRealJwksAndFilterChain(String defect) throws Exception {
        String token = TestIdentity.invalidToken(defect);
        HttpResponse<String> response = request("POST", "/api/v1/carts", "{}", token);
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(response.body().contains(token)).isFalse();
    }

    @Test
    void shouldPersistJwtOwnerIgnoreSpoofedHeadersAndConcealOtherCustomers() throws Exception {
        HttpResponse<String> created = request("POST", "/api/v1/carts", null, TestIdentity.token(TestIdentity.CUSTOMER, "USER"));
        assertThat(created.statusCode()).isEqualTo(201);
        UUID id = UUID.fromString(JsonPath.read(created.body(), "$.id"));
        assertThat(reader.getInternal(id).getOwnerUserId()).isEqualTo(TestIdentity.CUSTOMER);
        assertThat(request("GET", "/api/v1/carts/" + id, null, TestIdentity.token(TestIdentity.CUSTOMER, "USER")).statusCode()).isEqualTo(200);
        for (String role : List.of("USER", "ADMIN")) {
            assertThat(request("GET", "/api/v1/carts/" + id, null, TestIdentity.token(TestIdentity.OTHER, role)).statusCode()).isEqualTo(404);
        }
    }

    @Test
    void shouldRejectOwnershipInPublicJson() throws Exception {
        assertThat(request("POST", "/api/v1/carts", "{\"ownerUserId\":\"" + TestIdentity.OTHER + "\"}",
                TestIdentity.token(TestIdentity.CUSTOMER, "USER")).statusCode()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cart.carts", Long.class)).isZero();
    }

    @Test
    void shouldEnforceOwnershipInMutationsAndApplicationBoundary() throws Exception {
        var cart = creator.create(TestIdentity.CUSTOMER);
        UUID product = UUID.randomUUID();
        add.add(new AddCartItemCommand(cart.getId(), product, 3), TestIdentity.CUSTOMER);
        String path = "/api/v1/carts/" + cart.getId() + "/items";
        String other = TestIdentity.token(TestIdentity.OTHER, "ADMIN");
        assertThat(request("POST", path, "{\"productId\":\"" + product + "\",\"quantity\":2}", other).statusCode()).isEqualTo(404);
        assertThat(request("PUT", path + "/" + product, "{\"quantity\":8}", other).statusCode()).isEqualTo(404);
        assertThat(request("DELETE", path + "/" + product, null, other).statusCode()).isEqualTo(404);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                add.add(new AddCartItemCommand(cart.getId(), product, 2), TestIdentity.OTHER))
                .isInstanceOf(com.commercecore.cart.application.CartNotFoundException.class);
        assertThat(reader.getInternal(cart.getId()).getItems()).singleElement().satisfies(item -> assertThat(item.getQuantity()).isEqualTo(3));
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "user", "expired", "not-before", "issuer", "audience", "kind", "client", "roles", "key", "scope", "valid"})
    void shouldSeparateMachineCapabilitiesFromCustomerAuthentication(String defect) throws Exception {
        String token = switch (defect) {
            case "missing" -> null;
            case "user" -> TestIdentity.token(TestIdentity.CUSTOMER, "ADMIN");
            case "scope" -> TestIdentity.serviceToken("ungranted.internal", "");
            default -> TestIdentity.serviceToken("cart.internal", defect);
        };
        int expected = defect.equals("valid") ? 404 : defect.equals("scope") ? 403 : 401;
        var response = request("PUT", "/internal/v1/carts/972a5bdf-efe9-444c-ad1d-f61d7fdb84fd/consumptions/0f089332-dc6a-4825-8526-f92361317d50", "[{\"productId\":\"6f7db20c-5b88-4171-b368-ba891d773516\",\"quantity\":1}]", token);
        assertThat(response.statusCode()).isEqualTo(expected);
        if (expected == 401 || expected == 403) {
            assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        }
    }

    @Test
    void shouldRejectMachineIdentityOnCustomerApi() throws Exception {
        assertThat(request("GET", "/api/v1/carts", null, TestIdentity.serviceToken()).statusCode()).isEqualTo(401);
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

