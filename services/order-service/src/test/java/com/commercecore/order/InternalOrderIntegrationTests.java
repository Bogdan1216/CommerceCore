package com.commercecore.order;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.commercecore.order.application.CreateOrderCommand;
import com.commercecore.order.application.CreateOrderItemCommand;
import com.commercecore.order.application.EnsureOrderService;
import com.commercecore.order.application.GetOrderService;
import com.commercecore.order.infrastructure.persistence.Order;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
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

@Testcontainers
@Timeout(60)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InternalOrderIntegrationTests {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final int port;
    private final JdbcTemplate jdbc;
    private final GetOrderService reader;
    private final EnsureOrderService service;
    private UUID orderId;
    private UUID checkoutId;
    private UUID productId;

    @Autowired
    InternalOrderIntegrationTests(@LocalServerPort int port, JdbcTemplate jdbc, GetOrderService reader,
            EnsureOrderService service) {
        this.port = port;
        this.jdbc = jdbc;
        this.reader = reader;
        this.service = service;
    }

    @BeforeEach
    void setup() {
        jdbc.update("DELETE FROM orders.orders");
        orderId = UUID.randomUUID();
        checkoutId = UUID.randomUUID();
        productId = UUID.randomUUID();
    }

    @Test
    void shouldPersistCallerIdentityAndAuthoritativeSnapshotsAndReplayUnchanged() {
        assertThat(put(body(checkoutId, "RON", "Catalog snapshot", "1.2345", 3)).statusCode()).isEqualTo(200);
        Order before = reader.get(orderId);
        assertThat(put(body(checkoutId, "RON", "Catalog snapshot", "1.234500", 3)).statusCode()).isEqualTo(200);
        Order after = reader.get(orderId);
        assertThat(after.getId()).isEqualTo(orderId);
        assertThat(after.getCheckoutId()).isEqualTo(checkoutId);
        assertThat(after.getTotalAmount()).isEqualByComparingTo("3.7035");
        assertThat(after.getCreatedAt()).isEqualTo(before.getCreatedAt());
        assertThat(after.getUpdatedAt()).isEqualTo(before.getUpdatedAt());
        assertThat(after.getItems()).singleElement().satisfies(item -> {
            assertThat(item.getProductName()).isEqualTo("Catalog snapshot");
            assertThat(item.getProductId()).isEqualTo(productId);
            assertThat(item.getQuantity()).isEqualTo(3);
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.orders", Long.class)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"checkout", "currency", "name", "price", "quantity"})
    void shouldRejectImmutableSnapshotConflicts(String field) {
        put(body(checkoutId, "RON", "Catalog snapshot", "1.2345", 3));
        String changed = body(field.equals("checkout") ? UUID.randomUUID() : checkoutId,
                field.equals("currency") ? "EUR" : "RON",
                field.equals("name") ? "Different" : "Catalog snapshot",
                field.equals("price") ? "2.00" : "1.2345", field.equals("quantity") ? 4 : 3);
        assertThat(put(changed).statusCode()).isEqualTo(409);
        assertThat(reader.get(orderId).getTotalAmount()).isEqualByComparingTo("3.7035");
    }

    @Test
    void shouldCreateOnceUnderConcurrentIdenticalRequests() throws Exception {
        String body = body(checkoutId, "RON", "Catalog snapshot", "1.2345", 3);
        CompletableFuture<HttpResponse<String>> first = CompletableFuture.supplyAsync(() -> put(body));
        CompletableFuture<HttpResponse<String>> second = CompletableFuture.supplyAsync(() -> put(body));
        assertThat(first.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        assertThat(second.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.orders", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.order_items", Long.class)).isEqualTo(1);
    }

    @Test
    void shouldRejectAnotherOrderIdentityForTheSameCheckout() {
        CreateOrderCommand command = new CreateOrderCommand("RON", List.of(
                new CreateOrderItemCommand(productId, "Catalog snapshot", BigDecimal.ONE, 1)));
        service.ensure(UUID.randomUUID(), checkoutId, command);
        assertThat(put(body(checkoutId, "RON", "Catalog snapshot", "1.00", 1)).statusCode()).isEqualTo(409);
    }

    private String body(UUID checkout, String currency, String name, String price, int quantity) {
        return """
                {"checkoutId":"%s","currency":"%s","items":[
                    {"productId":"%s","productName":"%s","unitPrice":%s,"quantity":%d}]}
                """.formatted(checkout, currency, productId, name, price, quantity);
    }

    private HttpResponse<String> put(String body) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                    + "/internal/v1/orders/" + orderId)).timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(body)).build();
            return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        } catch (java.io.IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
