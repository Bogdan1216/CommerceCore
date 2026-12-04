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
import java.util.concurrent.locks.LockSupport;
import java.sql.Connection;
import javax.sql.DataSource;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;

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
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class InternalOrderIntegrationTests {
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final int port;
    private final JdbcTemplate jdbc;
    private final GetOrderService reader;
    private final EnsureOrderService service;
    private final DataSource dataSource;
    private final Statistics statistics;
    private UUID orderId;
    private UUID checkoutId;
    private UUID productId;

    @Autowired
    InternalOrderIntegrationTests(@LocalServerPort int port, JdbcTemplate jdbc, GetOrderService reader,
            EnsureOrderService service, DataSource dataSource, EntityManagerFactory entityManagerFactory) {
        this.port = port;
        this.jdbc = jdbc;
        this.reader = reader;
        this.service = service;
        this.dataSource = dataSource;
        this.statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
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
        Order before = reader.getInternal(orderId);
        assertThat(put(body(checkoutId, "RON", "Catalog snapshot", "1.234500", 3)).statusCode()).isEqualTo(200);
        Order after = reader.getInternal(orderId);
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
        assertThat(reader.getInternal(orderId).getTotalAmount()).isEqualByComparingTo("3.7035");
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
        CreateOrderCommand command = new CreateOrderCommand(TestIdentity.CUSTOMER, "RON", List.of(
                new CreateOrderItemCommand(productId, "Catalog snapshot", BigDecimal.ONE, 1)));
        service.ensure(UUID.randomUUID(), checkoutId, command);
        assertThat(put(body(checkoutId, "RON", "Catalog snapshot", "1.00", 1)).statusCode()).isEqualTo(409);
    }

    private String body(UUID checkout, String currency, String name, String price, int quantity) {
        return """
                {"customerId":"%s","checkoutId":"%s","currency":"%s","items":[
                    {"productId":"%s","productName":"%s","unitPrice":%s,"quantity":%d}]}
                """.formatted(TestIdentity.CUSTOMER, checkout, currency, productId, name, price, quantity);
    }

    @Test
    void shouldMarkPaidIdempotentlyAndRejectCancellation() {
        put(body(checkoutId, "RON", "Catalog snapshot", "1.2345", 3));
        assertThat(markPaid(checkoutId).statusCode()).isEqualTo(204);
        Order paid = reader.getInternal(orderId);
        assertThat(markPaid(checkoutId).statusCode()).isEqualTo(204);
        assertThat(reader.getInternal(orderId).getStatus()).isEqualTo(com.commercecore.order.domain.OrderStatus.PAID);
        assertThat(reader.getInternal(orderId).getUpdatedAt()).isEqualTo(paid.getUpdatedAt());
        assertThat(http("POST", "/api/v1/orders/" + orderId + "/cancel", null).statusCode()).isEqualTo(409);
        assertThat(http("GET", "/api/v1/orders/" + orderId, null).body()).contains("\"status\":\"PAID\"");
    }

    @Test
    void shouldRejectLocalCancellationOfCheckoutOrdersWithoutPreventingPayment() {
        put(body(checkoutId, "RON", "Catalog snapshot", "1.2345", 3));
        assertThat(markPaid(UUID.randomUUID()).statusCode()).isEqualTo(409);
        assertThat(http("POST", "/api/v1/orders/" + orderId + "/cancel", null).statusCode()).isEqualTo(409);
        assertThat(reader.getInternal(orderId).getStatus()).isEqualTo(com.commercecore.order.domain.OrderStatus.CREATED);
        assertThat(markPaid(checkoutId).statusCode()).isEqualTo(204);
    }

    @Test
    void shouldContinueRejectingPaymentForALegacyCancelledOrder() {
        put(body(checkoutId, "RON", "Catalog snapshot", "1.2345", 3));
        jdbc.update("UPDATE orders.orders SET status = 'CANCELLED' WHERE id = ?", orderId);
        assertThat(markPaid(checkoutId).statusCode()).isEqualTo(409);
        assertThat(reader.getInternal(orderId).getStatus()).isEqualTo(com.commercecore.order.domain.OrderStatus.CANCELLED);
    }

    @Test
    void shouldPreventLocalCancellationRacingWithPaymentAcknowledgement() throws Exception {
        put(body(checkoutId, "RON", "Catalog snapshot", "1.2345", 3));
        try (Connection lock = dataSource.getConnection();
                var statement = lock.prepareStatement("SELECT id FROM orders.orders WHERE id = ? FOR UPDATE")) {
            lock.setAutoCommit(false);
            statement.setObject(1, orderId);
            statement.executeQuery().close();
            CompletableFuture<HttpResponse<String>> cancellation = CompletableFuture.supplyAsync(() ->
                    http("POST", "/api/v1/orders/" + orderId + "/cancel", null));
            CompletableFuture<HttpResponse<String>> payment = CompletableFuture.supplyAsync(() -> markPaid(checkoutId));
            awaitBlockedRequests();
            lock.commit();
            assertThat(cancellation.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(409);
            assertThat(payment.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
        }
        assertThat(reader.getInternal(orderId).getStatus()).isEqualTo(com.commercecore.order.domain.OrderStatus.PAID);
    }

    @Test
    void shouldMarkPaidOnceUnderConcurrentRequests() throws Exception {
        put(body(checkoutId, "RON", "Catalog snapshot", "1.2345", 3));
        statistics.clear();
        try (Connection lock = dataSource.getConnection();
                var statement = lock.prepareStatement("SELECT id FROM orders.orders WHERE id = ? FOR UPDATE")) {
            lock.setAutoCommit(false);
            statement.setObject(1, orderId);
            statement.executeQuery().close();
            CompletableFuture<HttpResponse<String>> first = CompletableFuture.supplyAsync(() -> markPaid(checkoutId));
            CompletableFuture<HttpResponse<String>> second = CompletableFuture.supplyAsync(() -> markPaid(checkoutId));
            awaitBlockedRequests();
            lock.commit();
            assertThat(first.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
            assertThat(second.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
        }
        assertThat(statistics.getEntityUpdateCount()).as("the paid transition must write exactly once").isEqualTo(1);
        assertThat(reader.getInternal(orderId).getStatus()).isEqualTo(com.commercecore.order.domain.OrderStatus.PAID);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.orders", Long.class)).isEqualTo(1);
    }

    private HttpResponse<String> markPaid(UUID checkout) {
        return http("PUT", "/internal/v1/orders/" + orderId + "/paid", "{\"checkoutId\":\"" + checkout + "\"}");
    }

    private void awaitBlockedRequests() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        int blocked = 0;
        while (System.nanoTime() < deadline) {
            blocked = jdbc.queryForObject("""
                    SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()
                        AND state = 'active' AND wait_event_type = 'Lock' AND pid <> pg_backend_pid()
                    """, Integer.class);
            if (blocked >= 2) break;
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
        assertThat(blocked).as("both paid requests must be contending in PostgreSQL").isGreaterThanOrEqualTo(2);
    }

    private HttpResponse<String> http(String method, String path, String body) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json")
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            if (!path.startsWith("/internal/")) {
                builder.header("Authorization", TestIdentity.bearer());
            } else {
                builder.header("Authorization", "Bearer " + TestIdentity.serviceToken());
            }
            HttpRequest request = builder.build();
            return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        } catch (java.io.IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    private HttpResponse<String> put(String body) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                    + "/internal/v1/orders/" + orderId)).timeout(Duration.ofSeconds(20))
                    .header("Authorization", "Bearer " + TestIdentity.serviceToken()).header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(body)).build();
            return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        } catch (java.io.IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
