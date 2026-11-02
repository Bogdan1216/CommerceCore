package com.commercecore.catalog;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import com.jayway.jsonpath.JsonPath;
import com.commercecore.catalog.infrastructure.persistence.CategoryRepository;
import com.commercecore.catalog.infrastructure.persistence.ProductRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;

// HTTP bootstrap only; repository and use-case behavior are tested against PostgreSQL separately.
@MockitoBean(types = {CategoryRepository.class, ProductRepository.class,
        com.commercecore.catalog.infrastructure.persistence.ProductDiscoveryRepository.class})
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.autoconfigure.exclude=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
                "commercecore.ai.enabled=false"})
class CatalogServiceApplicationTests {
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }


    private final int port;

    @Autowired
    CatalogServiceApplicationTests(@LocalServerPort int port) {
        this.port = port;
    }

    @Test
    void shouldReportUpWhenApplicationStarts() throws Exception {
        HttpResponse<String> response = get("/actuator/health");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(response.body(), "$.status")).isEqualTo("UP");
    }

    @Test
    void shouldNotExposeEnvironmentEndpoint() throws Exception {
        assertThat(get("/actuator/env").statusCode()).isEqualTo(403);
    }

    @Test
    void shouldReportAiUnavailableWithoutFailingApplicationHealth() throws Exception {
        var response = assistant("{\"message\":\"mouse\"}", true);
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo("AI_UNAVAILABLE");
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(get("/actuator/health").statusCode()).isEqualTo(200);
    }

    @Test
    void shouldRejectAnonymousOrInvalidAssistantInputBeforeCallingProvider() throws Exception {
        assertThat(assistant("{\"message\":\"mouse\"}", false).statusCode()).isEqualTo(401);
        assertThat(assistant("{\"message\":\" \"}", true).statusCode()).isEqualTo(400);
        assertThat(assistant("{\"message\":\"" + "x".repeat(1001) + "\"}", true).statusCode()).isEqualTo(400);
        assertThat(assistant("{\"message\":\"mouse\",\"context\":{\"turns\":99}}", true).statusCode()).isEqualTo(400);
    }

    private HttpResponse<String> assistant(String body, boolean authenticated) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/catalog-assistant/messages"))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        if (authenticated) builder.header("Authorization", TestIdentity.bearer());
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder().header("Authorization", TestIdentity.bearer())
                .uri(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();

        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
