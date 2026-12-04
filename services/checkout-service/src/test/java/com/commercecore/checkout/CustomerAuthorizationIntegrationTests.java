package com.commercecore.checkout;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.commercecore.checkout.application.CheckoutConflictException;
import com.commercecore.checkout.domain.CheckoutSession;
import com.commercecore.checkout.infrastructure.http.CartClient;
import com.commercecore.checkout.infrastructure.http.CatalogClient;
import com.commercecore.checkout.infrastructure.http.InventoryClient;
import com.commercecore.checkout.infrastructure.http.OrderClient;
import com.commercecore.checkout.infrastructure.http.PaymentClient;
import com.commercecore.checkout.infrastructure.persistence.CheckoutStore;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CustomerAuthorizationIntegrationTests {
    @Container @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");
    @DynamicPropertySource
    static void identity(DynamicPropertyRegistry registry) { TestIdentity.configure(registry); }

    @MockitoBean private CartClient carts;
    @MockitoBean private CatalogClient catalog;
    @MockitoBean private InventoryClient inventory;
    @MockitoBean private OrderClient orders;
    @MockitoBean private PaymentClient payments;

    private final int port;
    private final JdbcTemplate jdbc;
    private final CheckoutStore store;
    private final UUID cart = UUID.randomUUID();
    private final UUID product = UUID.randomUUID();

    @Autowired
    CustomerAuthorizationIntegrationTests(@LocalServerPort int port, JdbcTemplate jdbc, CheckoutStore store) {
        this.port = port;
        this.jdbc = jdbc;
        this.store = store;
    }

    @BeforeEach
    void setup() {
        jdbc.execute("TRUNCATE checkout.checkout_sessions CASCADE");
        when(carts.get(eq(cart), anyString())).thenReturn(new CartClient.Cart(cart, List.of(new CartClient.Item(product, 2, null))));
        when(catalog.get(product)).thenReturn(new CatalogClient.Product(product, "Book", BigDecimal.TEN, "EUR"));
        when(payments.initialize(any())).thenAnswer(call -> {
            CheckoutSession session = call.getArgument(0);
            return new PaymentClient.Result(session.paymentAttemptId(), "pi_test", "test-only-client-token",
                    session.amount(), session.currency(), "PENDING");
        });
    }

    @Test
    void shouldRequireAuthenticationAndRejectCallerSuppliedCustomer() throws Exception {
        assertThat(post("anonymous", "{\"cartId\":\"" + cart + "\"}", null).statusCode()).isEqualTo(401);
        assertThat(post("forged-owner", "{\"cartId\":\"" + cart + "\",\"customerId\":\"" + TestIdentity.OTHER + "\"}",
                TestIdentity.token(TestIdentity.CUSTOMER, "USER")).statusCode()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout.checkout_sessions", Long.class)).isZero();
    }

    @Test
    void shouldPersistSubjectForwardOriginalBearerAndPropagateDurableCustomer() throws Exception {
        String token = TestIdentity.token(TestIdentity.CUSTOMER, "USER");
        String body = "{\"cartId\":\"" + cart + "\"}";
        HttpResponse<String> created = post("owner-key", body, token);
        assertThat(created.statusCode()).isEqualTo(201);
        UUID id = UUID.fromString(JsonPath.read(created.body(), "$.checkoutId"));
        assertThat(store.get(id).customerId()).isEqualTo(TestIdentity.CUSTOMER);
        verify(carts).get(cart, token);
        verify(orders).ensure(org.mockito.ArgumentMatchers.argThat(session -> session.customerId().equals(TestIdentity.CUSTOMER)));
        verify(payments).initialize(org.mockito.ArgumentMatchers.argThat(session -> session.customerId().equals(TestIdentity.CUSTOMER)));
        assertThat(post("owner-key", body, token).statusCode()).isEqualTo(200);
        HttpResponse<String> denied = post("owner-key", body, TestIdentity.token(TestIdentity.OTHER, "USER"));
        assertThat(denied.statusCode()).isEqualTo(409);
        assertThat(denied.body()).doesNotContain("checkoutId", id.toString());
        assertThat(get(id, token).statusCode()).isEqualTo(200);
        for (String role : List.of("USER", "ADMIN")) {
            assertThat(get(id, TestIdentity.token(TestIdentity.OTHER, role)).statusCode()).isEqualTo(404);
        }
    }

    @Test
    void shouldRejectCheckoutWhenCartBoundaryDeniesOwnership() throws Exception {
        String token = TestIdentity.token(TestIdentity.CUSTOMER, "USER");
        when(carts.get(cart, token)).thenThrow(new CheckoutConflictException("Cart is not accessible"));
        assertThat(post("other-cart", "{\"cartId\":\"" + cart + "\"}", token).statusCode()).isEqualTo(409);
        verify(carts).get(cart, token);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout.checkout_lines", Long.class)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"malformed", "forged", "key", "expired", "issuer", "audience", "subject", "roles", "not-before", "algorithm", "token-kind"})
    void shouldRejectInvalidJwtBeforeCheckoutEffects(String defect) throws Exception {
        assertThat(post("invalid-token", "{\"cartId\":\"" + cart + "\"}", TestIdentity.invalidToken(defect)).statusCode()).isEqualTo(401);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout.checkout_sessions", Long.class)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "user", "expired", "not-before", "issuer", "audience", "kind", "client", "roles", "key", "scope", "valid"})
    void shouldSeparateMachineCapabilitiesFromCustomerAuthentication(String defect) throws Exception {
        String token = switch (defect) {
            case "missing" -> null;
            case "user" -> TestIdentity.token(TestIdentity.CUSTOMER, "ADMIN");
            case "scope" -> TestIdentity.serviceToken("ungranted.internal", "");
            default -> TestIdentity.serviceToken("checkout.internal", defect);
        };
        int expected = defect.equals("valid") ? 404 : defect.equals("scope") ? 403 : 401;
        var response = send("PUT", "/internal/v1/checkouts/57758152-0d4f-4753-9040-a89d85d8e4cc/payment-succeeded", null, "{\"paymentAttemptId\":\"5df81605-6da3-4859-97e7-d0d5a6d032d8\",\"orderId\":\"8185a154-9c3b-405c-aaa5-ecee1e093814\"}", token);
        assertThat(response.statusCode()).isEqualTo(expected);
        if (expected == 401 || expected == 403) {
            assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        }
    }

    @Test
    void shouldRejectMachineIdentityOnCustomerApi() throws Exception {
        assertThat(send("GET", "/api/v1/checkouts/d0f31c84-d96e-4055-8fd7-77684dca46c7", null, null, TestIdentity.serviceToken()).statusCode()).isEqualTo(401);
    }

    @Test
    void shouldExposeOperationalMetricsWithoutCustomerAuthentication() throws Exception {
        var metrics = send("GET", "/actuator/prometheus", null, null, null);
        assertThat(metrics.statusCode()).isEqualTo(200);
        assertThat(metrics.body()).contains("jvm_memory_used_bytes", "hikaricp_connections_active");
        assertThat(send("GET", "/actuator/env", null, null, null).statusCode()).isEqualTo(401);
    }

    private HttpResponse<String> get(UUID id, String token) throws Exception {
        return send("GET", "/api/v1/checkouts/" + id, null, null, token);
    }

    private HttpResponse<String> post(String key, String body, String token) throws Exception {
        return send("POST", "/api/v1/checkouts", key, body, token);
    }

    private HttpResponse<String> send(String method, String path, String key, String body, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(15)).header("Content-Type", "application/json")
                .header("X-User-Id", TestIdentity.OTHER.toString());
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (key != null) request.header("Idempotency-Key", key);
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
