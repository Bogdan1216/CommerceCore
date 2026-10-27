package com.commercecore.order;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.commercecore.order.application.CreateOrderCommand;
import com.commercecore.order.application.CreateOrderItemCommand;
import com.commercecore.order.application.CreateOrderService;
import com.commercecore.order.application.GetOrderService;
import com.commercecore.order.domain.OrderStatus;
import com.commercecore.order.infrastructure.persistence.Order;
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
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrderHttpIntegrationTests {
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }


    private static final String PATH = "/api/v1/orders";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final int port;
    private final JdbcTemplate jdbcTemplate;
    private final CreateOrderService createOrderService;
    private final GetOrderService getOrderService;

    @Autowired
    OrderHttpIntegrationTests(@LocalServerPort int port, JdbcTemplate jdbcTemplate,
            CreateOrderService createOrderService, GetOrderService getOrderService) {
        this.port = port;
        this.jdbcTemplate = jdbcTemplate;
        this.createOrderService = createOrderService;
        this.getOrderService = getOrderService;
    }

    @BeforeEach
    void clearOrders() {
        jdbcTemplate.update("DELETE FROM orders.orders");
    }

    @Test
    void shouldExposePersistedCommercialSnapshotsAndDerivedTotals() throws IOException, InterruptedException {
        Order created = createOrder();
        Order expected = getOrderService.getInternal(created.getId());

        HttpResponse<String> response = request("GET", PATH + "/" + created.getId(), null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertOrderResponse(response, expected);
        assertThat(JsonPath.<String>read(response.body(), "$.status")).isEqualTo("CREATED");
        assertThat(new BigDecimal(JsonPath.read(response.body(), "$.totalAmount").toString()))
                .isEqualByComparingTo("34.00");
    }

    @Test
    void shouldCancelOnceAndReturnConflictWithoutChangingSnapshotsOnTheSecondAttempt()
            throws IOException, InterruptedException {
        UUID orderId = createOrder().getId();
        jdbcTemplate.update("UPDATE orders.orders SET updated_at = '2026-01-01T00:00:00Z' WHERE id = ?", orderId);
        Order before = getOrderService.getInternal(orderId);

        HttpResponse<String> cancelled = request("POST", PATH + "/" + orderId + "/cancel", null);

        assertThat(cancelled.statusCode()).isEqualTo(200);
        Order persisted = getOrderService.getInternal(orderId);
        assertOrderResponse(cancelled, persisted);
        assertThat(JsonPath.<String>read(cancelled.body(), "$.status")).isEqualTo("CANCELLED");
        assertThat(persisted.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(persisted.getUpdatedAt()).isAfter(before.getUpdatedAt());
        assertThat(persisted.getCreatedAt()).isEqualTo(before.getCreatedAt());
        assertThat(persisted.getItems()).usingRecursiveFieldByFieldElementComparatorIgnoringFields("order")
                .containsExactlyElementsOf(before.getItems());

        assertProblem(request("POST", PATH + "/" + orderId + "/cancel", null), 409, "Invalid order state", "INVALID_ORDER_STATE");

        assertThat(getOrderService.getInternal(orderId).getUpdatedAt()).isEqualTo(persisted.getUpdatedAt());
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST"})
    void shouldReturnNotFoundForMissingOrder(String method) throws IOException, InterruptedException {
        String path = PATH + "/" + UUID.randomUUID() + (method.equals("POST") ? "/cancel" : "");

        assertProblem(request(method, path, null), 404, "Order not found", "ORDER_NOT_FOUND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST"})
    void shouldReturnBadRequestForMalformedOrderId(String method) throws IOException, InterruptedException {
        String path = PATH + "/not-a-uuid" + (method.equals("POST") ? "/cancel" : "");

        assertProblem(request(method, path, null), 400, "Bad Request", "INVALID_REQUEST");
    }

    @Test
    void shouldNotExposePublicOrderCreation() throws IOException, InterruptedException {
        HttpResponse<String> response = request("POST", PATH, """
                {"currency":"EUR","items":[{"productId":"00000000-0000-0000-0000-000000000001",
                "productName":"Untrusted price","unitPrice":0.01,"quantity":1}]}
                """);

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM orders.orders", Long.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM orders.order_items", Long.class)).isZero();
    }

    private void assertOrderResponse(HttpResponse<String> response, Order expected) {
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        Map<String, Object> order = JsonPath.read(response.body(), "$");
        assertThat(order.keySet()).containsExactlyInAnyOrder("id", "status", "currency", "items", "totalAmount", "createdAt", "updatedAt");
        assertThat(order.get("id")).isEqualTo(expected.getId().toString());
        assertThat(order.get("currency")).isEqualTo(expected.getCurrency());
        assertThat(Instant.parse((String) order.get("createdAt"))).isEqualTo(expected.getCreatedAt());
        // PostgreSQL stores microseconds; a mutation response may retain in-memory nanoseconds.
        assertThat(Instant.parse((String) order.get("updatedAt"))).isCloseTo(expected.getUpdatedAt(), within(1, ChronoUnit.MICROS));
        assertThat(new BigDecimal(order.get("totalAmount").toString())).isEqualByComparingTo(expected.getTotalAmount());
        List<Map<String, Object>> items = JsonPath.read(response.body(), "$.items");
        assertThat(items).hasSize(expected.getItems().size());
        for (int index = 0; index < items.size(); index++) {
            Map<String, Object> item = items.get(index);
            var snapshot = expected.getItems().get(index);
            assertThat(item.keySet()).containsExactlyInAnyOrder("productId", "productName", "unitPrice", "quantity", "lineTotal");
            assertThat(item.get("productId")).isEqualTo(snapshot.getProductId().toString());
            assertThat(item.get("productName")).isEqualTo(snapshot.getProductName());
            assertThat(item.get("quantity")).isEqualTo(snapshot.getQuantity());
            assertThat(new BigDecimal(item.get("unitPrice").toString())).isEqualByComparingTo(snapshot.getUnitPrice());
            assertThat(new BigDecimal(item.get("lineTotal").toString())).isEqualByComparingTo(snapshot.getLineTotal());
        }
    }

    private void assertProblem(HttpResponse<String> response, int status, String title, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(JsonPath.<Integer>read(response.body(), "$.status")).isEqualTo(status);
        assertThat(JsonPath.<String>read(response.body(), "$.title")).isEqualTo(title);
        assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo(code);
        assertThat(JsonPath.<String>read(response.body(), "$.detail")).isNotBlank();
        assertThat(response.body()).doesNotContain("stackTrace", "org.hibernate", "SQLException", "order_items", "Exception");
    }

    private Order createOrder() {
        return createOrderService.create(new CreateOrderCommand(TestIdentity.CUSTOMER, "EUR", List.of(
                new CreateOrderItemCommand(UUID.randomUUID(), "First product", new BigDecimal("10.50"), 2),
                new CreateOrderItemCommand(UUID.randomUUID(), "Second product", new BigDecimal("3.25"), 4))));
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
