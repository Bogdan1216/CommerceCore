package com.commercecore.payment;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import com.commercecore.payment.application.EnsurePaymentAttemptService;
import com.commercecore.payment.infrastructure.persistence.PaymentOutboxStore;

import com.commercecore.payment.infrastructure.persistence.PaymentAttemptRepository;
import com.commercecore.payment.infrastructure.persistence.StripeWebhookEventRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;

// HTTP bootstrap only; persistence is verified separately against PostgreSQL.
@MockitoBean(types = {PaymentAttemptRepository.class, StripeWebhookEventRepository.class,
        EnsurePaymentAttemptService.class, PaymentOutboxStore.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.autoconfigure.exclude=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")
class PaymentServiceApplicationTests {
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }


    private final int port;

    @Autowired
    PaymentServiceApplicationTests(@LocalServerPort int port) {
        this.port = port;
    }

    @Test
    void shouldReportUpWhenApplicationStarts() throws IOException, InterruptedException {
        HttpResponse<String> response = get("/actuator/health");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(response.body(), "$.status")).isEqualTo("UP");
    }

    @Test
    void shouldNotExposeEnvironmentEndpoint() throws IOException, InterruptedException {
        assertThat(get("/actuator/env").statusCode()).isEqualTo(403);
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder().header("Authorization", TestIdentity.bearer()).uri(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10)).GET().build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
