package com.commercecore.payment;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.commercecore.payment.application.CreatePaymentAttemptCommand;
import com.commercecore.payment.application.CreatePaymentAttemptService;
import com.commercecore.payment.application.GetPaymentAttemptService;
import com.commercecore.payment.application.MarkPaymentFailedService;
import com.commercecore.payment.application.MarkPaymentSucceededService;
import com.commercecore.payment.domain.PaymentStatus;
import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
import com.commercecore.payment.infrastructure.persistence.PaymentAttemptRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PaymentHttpIntegrationTests {
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }


    private static final String PATH = "/api/v1/payments";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final int port;
    private final PaymentAttemptRepository paymentAttemptRepository;
    private final CreatePaymentAttemptService createService;
    private final GetPaymentAttemptService getService;
    private final MarkPaymentSucceededService succeededService;
    private final MarkPaymentFailedService failedService;

    @Autowired
    PaymentHttpIntegrationTests(@LocalServerPort int port, PaymentAttemptRepository paymentAttemptRepository,
            CreatePaymentAttemptService createService, GetPaymentAttemptService getService,
            MarkPaymentSucceededService succeededService, MarkPaymentFailedService failedService) {
        this.port = port;
        this.paymentAttemptRepository = paymentAttemptRepository;
        this.createService = createService;
        this.getService = getService;
        this.succeededService = succeededService;
        this.failedService = failedService;
    }

    @BeforeEach
    void clearAttempts() {
        paymentAttemptRepository.deleteAllInBatch();
    }

    @ParameterizedTest
    @EnumSource(PaymentStatus.class)
    void shouldExposeOnlyExplicitPaymentAttemptFields(PaymentStatus status) throws IOException, InterruptedException {
        UUID id = createService.create(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, UUID.randomUUID(), new BigDecimal("34.0000"), "EUR")).getId();
        if (status == PaymentStatus.SUCCEEDED) {
            succeededService.markSucceeded(id);
        } else if (status == PaymentStatus.FAILED) {
            failedService.markFailed(id);
        }
        PaymentAttempt expected = getService.getInternal(id);

        HttpResponse<String> response = request("GET", PATH + "/" + id, null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        Map<String, Object> payment = JsonPath.read(response.body(), "$");
        assertThat(payment.keySet()).containsExactlyInAnyOrder("id", "orderId", "amount", "currency", "status", "createdAt", "updatedAt");
        assertThat(payment.get("id")).isEqualTo(id.toString());
        assertThat(payment.get("orderId")).isEqualTo(expected.getOrderId().toString());
        assertThat(new BigDecimal(payment.get("amount").toString())).isEqualByComparingTo(expected.getAmount());
        assertThat(payment.get("currency")).isEqualTo("EUR");
        assertThat(payment.get("status")).isEqualTo(status.name());
        assertThat(Instant.parse((String) payment.get("createdAt"))).isEqualTo(expected.getCreatedAt());
        assertThat(Instant.parse((String) payment.get("updatedAt"))).isEqualTo(expected.getUpdatedAt());
        assertThat(getService.getInternal(id)).usingRecursiveComparison().isEqualTo(expected);
    }

    @Test
    void shouldReturnNotFoundProblemForMissingAttempt() throws IOException, InterruptedException {
        assertProblem(request("GET", PATH + "/" + UUID.randomUUID(), null), 404, "Payment attempt not found", "PAYMENT_ATTEMPT_NOT_FOUND");
    }

    @Test
    void shouldReturnBadRequestForMalformedUuid() throws IOException, InterruptedException {
        assertProblem(request("GET", PATH + "/not-a-uuid", null), 400, "Bad Request", "INVALID_REQUEST");
    }

    @Test
    void shouldNotExposeFrontendPaymentCreation() throws IOException, InterruptedException {
        HttpResponse<String> response = request("POST", PATH, """
                {"orderId":"00000000-0000-0000-0000-000000000001","amount":0.01,"currency":"EUR"}
                """);

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(paymentAttemptRepository.count()).isZero();
    }

    private void assertProblem(HttpResponse<String> response, int status, String title, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(JsonPath.<Integer>read(response.body(), "$.status")).isEqualTo(status);
        assertThat(JsonPath.<String>read(response.body(), "$.title")).isEqualTo(title);
        assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo(code);
        assertThat(JsonPath.<String>read(response.body(), "$.detail")).isNotBlank();
        assertThat(response.body()).doesNotContain("stackTrace", "org.hibernate", "SQLException", "payment_attempts", "Exception");
    }

    private HttpResponse<String> request(String method, String path, String body) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder().header("Authorization", TestIdentity.bearer()).uri(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10));
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        HttpRequest request = builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
