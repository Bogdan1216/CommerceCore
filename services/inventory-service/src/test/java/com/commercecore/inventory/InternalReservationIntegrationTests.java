package com.commercecore.inventory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.sql.Connection;
import javax.sql.DataSource;

import com.commercecore.inventory.application.CommitReservationService;
import com.commercecore.inventory.application.EnsureReservationService;
import com.commercecore.inventory.application.ReleaseReservationService;
import com.commercecore.inventory.application.ReserveStockCommand;
import com.commercecore.inventory.domain.InvalidReservationStateException;
import com.commercecore.inventory.domain.ReservationStatus;
import com.commercecore.inventory.infrastructure.persistence.InventoryItem;
import com.commercecore.inventory.infrastructure.persistence.InventoryItemRepository;
import com.commercecore.inventory.infrastructure.persistence.InventoryReservationRepository;
import com.jayway.jsonpath.JsonPath;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@Timeout(60)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InternalReservationIntegrationTests {
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final int port;
    private final JdbcTemplate jdbc;
    private final InventoryItemRepository items;
    private final InventoryReservationRepository reservations;
    private final EnsureReservationService service;
    private final ReleaseReservationService publicRelease;
    private final CommitReservationService commit;
    private final DataSource dataSource;
    private UUID product;

    @Autowired
    InternalReservationIntegrationTests(@LocalServerPort int port, JdbcTemplate jdbc, InventoryItemRepository items,
            InventoryReservationRepository reservations, EnsureReservationService service,
            ReleaseReservationService publicRelease, CommitReservationService commit, DataSource dataSource) {
        this.port = port;
        this.jdbc = jdbc;
        this.items = items;
        this.reservations = reservations;
        this.service = service;
        this.publicRelease = publicRelease;
        this.commit = commit;
        this.dataSource = dataSource;
    }

    @BeforeEach
    void setup() {
        reservations.deleteAllInBatch();
        items.deleteAllInBatch();
        jdbc.update("DELETE FROM inventory.cancelled_reservation_ids");
        product = UUID.randomUUID();
        Instant now = Instant.now();
        items.saveAndFlush(new InventoryItem(UUID.randomUUID(), product, 10, 0, now, now));
    }

    @Test
    void shouldReserveOnceAndReplayTheSameIdentityOverHttp() {
        UUID id = UUID.randomUUID();
        assertThat(put(id, product, 4).statusCode()).isEqualTo(200);
        assertThat(put(id, product, 4).statusCode()).isEqualTo(200);
        assertThat(reservations.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getId()).isEqualTo(id);
            assertThat(row.getQuantity()).isEqualTo(4);
        });
        assertThat(items.findByProductId(product).orElseThrow().getReservedQuantity()).isEqualTo(4);
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "insufficient", "identity"})
    void shouldExposeStableReservationRejectionCodesWithoutInternalDetails(String rejection) {
        UUID id = UUID.randomUUID();
        if (rejection.equals("identity")) {
            assertThat(put(id, product, 4).statusCode()).isEqualTo(200);
        }
        HttpResponse<String> response = put(id, rejection.equals("missing") ? UUID.randomUUID() : product,
                rejection.equals("insufficient") ? 11 : 5);
        int status = rejection.equals("missing") ? 404 : 409;
        String code = switch (rejection) {
            case "missing" -> "INVENTORY_ITEM_NOT_FOUND";
            case "insufficient" -> "INVALID_STOCK_RESERVATION";
            default -> "RESERVATION_IDENTITY_CONFLICT";
        };
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(JsonPath.<Integer>read(response.body(), "$.status")).isEqualTo(status);
        assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo(code);
        assertThat(JsonPath.<String>read(response.body(), "$.title")).isNotBlank();
        assertThat(response.body()).doesNotContain("stackTrace", "SQLException", "org.hibernate", "inventory_items");
    }

    @ParameterizedTest
    @ValueSource(strings = {"product", "quantity"})
    void shouldRejectConflictingIdentityReuse(String conflict) {
        UUID id = UUID.randomUUID();
        assertThat(put(id, product, 4).statusCode()).isEqualTo(200);
        HttpResponse<String> response = put(id, conflict.equals("product") ? UUID.randomUUID() : product,
                conflict.equals("quantity") ? 5 : 4);
        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(items.findByProductId(product).orElseThrow().getReservedQuantity()).isEqualTo(4);
    }

    @Test
    void shouldApplyConcurrentIdenticalPutsOnlyOnce() throws Exception {
        UUID id = UUID.randomUUID();
        List<CompletableFuture<HttpResponse<String>>> calls = List.of(
                CompletableFuture.supplyAsync(() -> put(id, product, 7)),
                CompletableFuture.supplyAsync(() -> put(id, product, 7)));
        for (CompletableFuture<HttpResponse<String>> call : calls) {
            assertThat(call.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        }
        assertThat(reservations.count()).isEqualTo(1);
        assertThat(items.findByProductId(product).orElseThrow().getReservedQuantity()).isEqualTo(7);
    }

    @Test
    void shouldPreventOversellingAcrossDifferentInternalIdentities() throws Exception {
        CompletableFuture<HttpResponse<String>> first = CompletableFuture.supplyAsync(() -> put(UUID.randomUUID(), product, 7));
        CompletableFuture<HttpResponse<String>> second = CompletableFuture.supplyAsync(() -> put(UUID.randomUUID(), product, 7));
        assertThat(List.of(first.get(30, TimeUnit.SECONDS).statusCode(), second.get(30, TimeUnit.SECONDS).statusCode()))
                .containsExactlyInAnyOrder(200, 409);
        assertThat(items.findByProductId(product).orElseThrow().getReservedQuantity()).isEqualTo(7);
    }

    @Test
    void shouldReleaseIdempotentlyWithoutChangingPublicLifecycleSemantics() {
        UUID id = UUID.randomUUID();
        put(id, product, 4);
        assertThat(release(id).statusCode()).isEqualTo(204);
        assertThat(release(id).statusCode()).isEqualTo(204);
        assertThat(items.findByProductId(product).orElseThrow().getReservedQuantity()).isZero();
        assertThat(items.findByProductId(product).orElseThrow().getOnHandQuantity()).isEqualTo(10);
        assertThat(reservations.findById(id).orElseThrow().getStatus()).isEqualTo(ReservationStatus.RELEASED);
        assertThatThrownBy(() -> publicRelease.release(id)).isInstanceOf(InvalidReservationStateException.class);
    }

    @Test
    void shouldRejectReleaseOfCommittedReservation() {
        UUID id = UUID.randomUUID();
        service.ensure(id, new ReserveStockCommand(product, 4));
        commit.commit(id);
        assertThat(release(id).statusCode()).isEqualTo(409);
        assertThat(items.findByProductId(product).orElseThrow().getOnHandQuantity()).isEqualTo(6);
    }

    @Test
    void shouldFenceDelayedCreationAfterMissingReservationWasCompensated() {
        UUID id = UUID.randomUUID();
        assertThat(release(id).statusCode()).isEqualTo(204);
        assertThat(release(id).statusCode()).isEqualTo(204);
        assertThat(put(id, product, 4).statusCode()).isEqualTo(409);
        assertThat(reservations.findById(id)).isEmpty();
        assertThat(items.findByProductId(product).orElseThrow().getReservedQuantity()).isZero();
    }

    @Test
    void shouldLeaveNoActiveStockWhenCreationRacesWithCompensation() throws Exception {
        UUID id = UUID.randomUUID();
        CompletableFuture<HttpResponse<String>> creation = CompletableFuture.supplyAsync(() -> put(id, product, 4));
        CompletableFuture<HttpResponse<String>> cancellation = CompletableFuture.supplyAsync(() -> release(id));
        assertThat(creation.get(30, TimeUnit.SECONDS).statusCode()).isIn(200, 409);
        assertThat(cancellation.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
        assertThat(items.findByProductId(product).orElseThrow().getReservedQuantity()).isZero();
        assertThat(reservations.findById(id)).satisfies(reservation ->
                assertThat(reservation.map(row -> row.getStatus() == ReservationStatus.ACTIVE).orElse(false)).isFalse());
    }

    private HttpResponse<String> put(UUID id, UUID productId, int quantity) {
        return request("/internal/v1/inventory-reservations/" + id,
                "{\"productId\":\"" + productId + "\",\"quantity\":" + quantity + "}");
    }

    @Test
    void shouldCommitOnceAndReplayWithoutChangingPublicCommitSemantics() {
        UUID id = UUID.randomUUID();
        put(id, product, 4);
        assertThat(commitRequest(id, product, 4).statusCode()).isEqualTo(200);
        assertThat(commitRequest(id, product, 4).statusCode()).isEqualTo(200);
        assertThat(items.findByProductId(product).orElseThrow().getOnHandQuantity()).isEqualTo(6);
        assertThat(items.findByProductId(product).orElseThrow().getReservedQuantity()).isZero();
        assertThat(reservations.findById(id).orElseThrow().getStatus()).isEqualTo(ReservationStatus.COMMITTED);
        assertThatThrownBy(() -> commit.commit(id)).isInstanceOf(InvalidReservationStateException.class);
    }

    @Test
    void shouldRejectMissingAndReleasedCommitsWithoutChangingStock() {
        assertThat(commitRequest(UUID.randomUUID(), product, 4).statusCode()).isEqualTo(404);
        UUID id = UUID.randomUUID();
        put(id, product, 4);
        release(id);
        assertThat(commitRequest(id, product, 4).statusCode()).isEqualTo(409);
        assertThat(items.findByProductId(product).orElseThrow().getOnHandQuantity()).isEqualTo(10);
        assertThat(items.findByProductId(product).orElseThrow().getReservedQuantity()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"product", "quantity"})
    void shouldValidateCommitIdentityBeforeDecrementingStock(String mismatch) {
        UUID id = UUID.randomUUID();
        put(id, product, 4);
        assertThat(commitRequest(id, mismatch.equals("product") ? UUID.randomUUID() : product,
                mismatch.equals("quantity") ? 5 : 4).statusCode()).isEqualTo(409);
        assertThat(items.findByProductId(product).orElseThrow().getOnHandQuantity()).isEqualTo(10);
        assertThat(items.findByProductId(product).orElseThrow().getReservedQuantity()).isEqualTo(4);
    }

    @Test
    void shouldDecrementStockOnceForConcurrentInternalCommits() throws Exception {
        UUID id = UUID.randomUUID();
        put(id, product, 4);
        try (Connection lock = dataSource.getConnection();
                var statement = lock.prepareStatement("SELECT id FROM inventory.inventory_reservations WHERE id = ? FOR UPDATE")) {
            lock.setAutoCommit(false);
            statement.setObject(1, id);
            statement.executeQuery().close();
            CompletableFuture<HttpResponse<String>> first = CompletableFuture.supplyAsync(() -> commitRequest(id, product, 4));
            CompletableFuture<HttpResponse<String>> second = CompletableFuture.supplyAsync(() -> commitRequest(id, product, 4));
            awaitBlockedRequests();
            lock.commit();
            assertThat(first.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
            assertThat(second.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        }
        assertThat(items.findByProductId(product).orElseThrow().getOnHandQuantity()).isEqualTo(6);
        assertThat(items.findByProductId(product).orElseThrow().getReservedQuantity()).isZero();
    }

    private HttpResponse<String> commitRequest(UUID id, UUID productId, int quantity) {
        return request("/internal/v1/inventory-reservations/" + id + "/commit",
                "{\"productId\":\"" + productId + "\",\"quantity\":" + quantity + "}");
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
        assertThat(blocked).as("both commit requests must be contending in PostgreSQL").isGreaterThanOrEqualTo(2);
    }

    private HttpResponse<String> release(UUID id) {
        return request("/internal/v1/inventory-reservations/" + id + "/release", null);
    }

    private HttpResponse<String> request(String path, String body) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .timeout(Duration.ofSeconds(20)).header("Authorization", "Bearer " + TestIdentity.serviceToken()).header("Content-Type", "application/json")
                    .PUT(body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build();
            return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        } catch (java.io.IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
