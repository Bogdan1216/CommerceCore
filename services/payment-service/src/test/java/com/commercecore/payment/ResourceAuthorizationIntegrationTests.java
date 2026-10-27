package com.commercecore.payment;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import java.math.BigDecimal;
import com.commercecore.payment.application.CreatePaymentAttemptService;
import com.commercecore.payment.application.CreatePaymentAttemptCommand;
import com.commercecore.payment.application.EnsurePaymentAttemptService;
import com.commercecore.payment.application.PaymentIdentityConflictException;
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
    private final CreatePaymentAttemptService creator;
    private final EnsurePaymentAttemptService ensure;

    @Autowired
    ResourceAuthorizationIntegrationTests(@LocalServerPort int port, JdbcTemplate jdbc, CreatePaymentAttemptService creator, EnsurePaymentAttemptService ensure) {
        this.port = port;
        this.jdbc = jdbc;
        this.creator = creator;
        this.ensure = ensure;
    }

    @BeforeEach
    void clearData() {
        jdbc.execute("TRUNCATE payment.payment_attempts CASCADE");
    }

    @Test
    void shouldRejectMissingBearerOnProtectedOperations() throws Exception {
        assertThat(request("GET", "/api/v1/payments/00000000-0000-0000-0000-000000000001", "{}", null).statusCode()).isEqualTo(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"malformed", "forged", "key", "expired", "issuer", "audience", "subject", "roles", "not-before", "algorithm", "token-kind"})
    void shouldRejectUntrustedJwtThroughTheRealJwksAndFilterChain(String defect) throws Exception {
        String token = TestIdentity.invalidToken(defect);
        HttpResponse<String> response = request("GET", "/api/v1/payments/00000000-0000-0000-0000-000000000001", "{}", token);
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(response.body().contains(token)).isFalse();
    }

    @Test
    void shouldConcealAnotherCustomersPaymentEvenFromAdmin() throws Exception {
        var payment = creator.create(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, UUID.randomUUID(), BigDecimal.TEN, "EUR"));
        String path = "/api/v1/payments/" + payment.getId();
        assertThat(payment.getCustomerId()).isEqualTo(TestIdentity.CUSTOMER);
        assertThat(request("GET", path, null, TestIdentity.token(TestIdentity.CUSTOMER, "USER")).statusCode()).isEqualTo(200);
        for (String role : List.of("USER", "ADMIN")) {
            assertThat(request("GET", path, null, TestIdentity.token(TestIdentity.OTHER, role)).statusCode()).isEqualTo(404);
        }
    }

    @Test
    void shouldPersistAndCheckCustomerDuringInternalPaymentReplay() {
        UUID payment = UUID.randomUUID(), checkout = UUID.randomUUID(), order = UUID.randomUUID();
        assertThat(ensure.ensure(TestIdentity.CUSTOMER, payment, checkout, order, BigDecimal.TEN, "EUR").getCustomerId())
                .isEqualTo(TestIdentity.CUSTOMER);
        assertThat(ensure.ensure(TestIdentity.CUSTOMER, payment, checkout, order, BigDecimal.TEN, "EUR").getId()).isEqualTo(payment);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                ensure.ensure(TestIdentity.OTHER, payment, checkout, order, BigDecimal.TEN, "EUR"))
                .isInstanceOf(PaymentIdentityConflictException.class);
    }

    @Test
    void shouldLeaveStripeAuthenticationToSignatureVerification() throws Exception {
        int status = request("POST", "/api/v1/payments/stripe/webhook", "{}", null).statusCode();
        assertThat(status).isIn(400, 503);
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "user", "expired", "not-before", "issuer", "audience", "kind", "client", "roles", "key", "scope", "valid"})
    void shouldSeparateMachineCapabilitiesFromCustomerAuthentication(String defect) throws Exception {
        String token = switch (defect) {
            case "missing" -> null;
            case "user" -> TestIdentity.token(TestIdentity.CUSTOMER, "ADMIN");
            case "scope" -> TestIdentity.serviceToken("ungranted.internal", "");
            default -> TestIdentity.serviceToken("payment.internal", defect);
        };
        int expected = defect.equals("valid") ? 400 : defect.equals("scope") ? 403 : 401;
        var response = request("PUT", "/internal/v1/payment-attempts/753afa1a-3f63-42b7-be48-48b6a39e33a6/stripe-intent", "{}", token);
        assertThat(response.statusCode()).isEqualTo(expected);
        if (expected == 401 || expected == 403) {
            assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        }
    }

    @Test
    void shouldRejectMachineIdentityOnCustomerApi() throws Exception {
        assertThat(request("GET", "/api/v1/payments/ec7c6456-f8d2-49fd-84c9-a78a680a1a07", null, TestIdentity.serviceToken()).statusCode()).isEqualTo(401);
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

