package com.commercecore.cart;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.sql.Connection;
import javax.sql.DataSource;

import com.commercecore.cart.application.AddCartItemCommand;
import com.commercecore.cart.application.AddCartItemService;
import com.commercecore.cart.application.ConsumeCheckoutCartService;
import com.commercecore.cart.application.CreateCartService;
import com.commercecore.cart.application.GetCartService;
import com.commercecore.cart.application.RemoveCartItemService;
import com.commercecore.cart.application.UpdateCartItemQuantityCommand;
import com.commercecore.cart.application.UpdateCartItemQuantityService;
import com.commercecore.cart.infrastructure.persistence.CartItem;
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
class CartConsumptionIntegrationTests {
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }

    @Container @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final int port;
    private final JdbcTemplate jdbc;
    private final CreateCartService creator;
    private final AddCartItemService add;
    private final GetCartService reader;
    private final ConsumeCheckoutCartService service;
    private final DataSource dataSource;
    private final RemoveCartItemService remove;
    private final UpdateCartItemQuantityService update;
    private UUID cart;
    private UUID checkout;
    private UUID product;
    private UUID unrelated;
    private final Map<UUID, UUID> revisions = new HashMap<>();

    @Autowired
    CartConsumptionIntegrationTests(@LocalServerPort int port, JdbcTemplate jdbc, CreateCartService creator,
            AddCartItemService add, GetCartService reader, ConsumeCheckoutCartService service, DataSource dataSource,
            RemoveCartItemService remove, UpdateCartItemQuantityService update) {
        this.port = port;
        this.jdbc = jdbc;
        this.creator = creator;
        this.add = add;
        this.reader = reader;
        this.service = service;
        this.dataSource = dataSource;
        this.remove = remove;
        this.update = update;
    }

    @ParameterizedTest
    @ValueSource(strings = {"removed", "readded", "reduced", "increased", "restored"})
    void shouldPreservePostSnapshotEditsWithoutBlockingPaidConsumption(String change) {
        switch (change) {
            case "removed" -> remove.remove(cart, product, TestIdentity.CUSTOMER);
            case "readded" -> {
                remove.remove(cart, product, TestIdentity.CUSTOMER);
                add.add(new AddCartItemCommand(cart, product, 3), TestIdentity.CUSTOMER);
            }
            case "reduced" -> update.update(new UpdateCartItemQuantityCommand(cart, product, 1), TestIdentity.CUSTOMER);
            case "increased" -> add.add(new AddCartItemCommand(cart, product, 2), TestIdentity.CUSTOMER);
            case "restored" -> {
                update.update(new UpdateCartItemQuantityCommand(cart, product, 1), TestIdentity.CUSTOMER);
                update.update(new UpdateCartItemQuantityCommand(cart, product, 3), TestIdentity.CUSTOMER);
            }
            default -> throw new AssertionError("Unknown cart edit");
        }
        int editedQuantity = quantity(product);

        assertThat(consume(cart, checkout, product, 3).statusCode()).isEqualTo(204);
        assertThat(quantity(product)).isEqualTo(editedQuantity);
        assertThat(quantity(unrelated)).isEqualTo(1);
        assertThat(consume(cart, checkout, product, 3).statusCode()).isEqualTo(204);
        assertThat(quantity(product)).isEqualTo(editedQuantity);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cart.cart_consumptions", Long.class)).isEqualTo(1);
    }

    @BeforeEach
    void setup() {
        jdbc.update("DELETE FROM cart.cart_consumptions");
        jdbc.update("DELETE FROM cart.carts");
        cart = creator.create(TestIdentity.CUSTOMER).getId();
        checkout = UUID.randomUUID();
        product = UUID.randomUUID();
        unrelated = UUID.randomUUID();
        add.add(new AddCartItemCommand(cart, product, 3), TestIdentity.CUSTOMER);
        add.add(new AddCartItemCommand(cart, unrelated, 1), TestIdentity.CUSTOMER);
        revisions.clear();
        reader.getInternal(cart).getItems().forEach(item -> revisions.put(item.getProductId(), item.getRevision()));
    }

    @Test
    void shouldConsumeOnlyPurchasedQuantityPreservingNewerAndUnrelatedItems() {
        assertThat(consume(cart, checkout, product, 2).statusCode()).isEqualTo(204);
        assertThat(quantity(product)).isEqualTo(1);
        assertThat(quantity(unrelated)).isEqualTo(1);
        assertThat(consume(cart, checkout, product, 2).statusCode()).isEqualTo(204);
        assertThat(quantity(product)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cart.cart_consumptions", Long.class)).isEqualTo(1);
    }

    @Test
    void shouldRemoveExactlyConsumedLineWithoutClearingOtherProducts() {
        assertThat(consume(cart, checkout, product, 3).statusCode()).isEqualTo(204);
        assertThat(reader.getInternal(cart).getItems()).extracting(CartItem::getProductId).containsExactly(unrelated);
    }

    @Test
    void shouldPreserveNewContentsWhenACompletedConsumptionIsReplayed() {
        assertThat(consume(cart, checkout, product, 3).statusCode()).isEqualTo(204);
        add.add(new AddCartItemCommand(cart, product, 4), TestIdentity.CUSTOMER);

        assertThat(consume(cart, checkout, product, 3).statusCode()).isEqualTo(204);

        assertThat(quantity(product)).isEqualTo(4);
        assertThat(quantity(unrelated)).isEqualTo(1);
    }

    @Test
    void shouldCompleteLegacySnapshotsWithoutGuessingWhichCurrentQuantitiesWerePurchased() {
        service.consume(cart, checkout, List.of(new ConsumeCheckoutCartService.PurchasedItem(product, 3, null)));
        service.consume(cart, checkout, List.of(new ConsumeCheckoutCartService.PurchasedItem(product, 3, null)));

        assertThat(quantity(product)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cart.cart_consumptions", Long.class)).isEqualTo(1);
    }

    @Test
    void shouldConsumeUnchangedPurchasedLinesWhilePreservingProductsAddedAfterTheSnapshot() {
        UUID addedLater = UUID.randomUUID();
        add.add(new AddCartItemCommand(cart, addedLater, 4), TestIdentity.CUSTOMER);

        assertThat(consume(cart, checkout, product, 3).statusCode()).isEqualTo(204);

        assertThat(quantity(product)).isZero();
        assertThat(quantity(addedLater)).isEqualTo(4);
        assertThat(quantity(unrelated)).isEqualTo(1);
    }

    @Test
    void shouldTreatConsumptionLineOrderingAsTheSameImmutableRequest() {
        List<ConsumeCheckoutCartService.PurchasedItem> lines = List.of(
                new ConsumeCheckoutCartService.PurchasedItem(product, 2, revisions.get(product)),
                new ConsumeCheckoutCartService.PurchasedItem(unrelated, 1, revisions.get(unrelated)));
        service.consume(cart, checkout, lines);
        service.consume(cart, checkout, List.of(lines.get(1), lines.get(0)));
        assertThat(quantity(product)).isEqualTo(1);
        assertThat(reader.getInternal(cart).getItems()).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"quantity", "cart", "revision"})
    void shouldRejectConflictingConsumptionIdentity(String mismatch) {
        consume(cart, checkout, product, 2);
        if (mismatch.equals("revision")) revisions.put(product, UUID.randomUUID());
        UUID requestedCart = mismatch.equals("cart") ? creator.create(TestIdentity.CUSTOMER).getId() : cart;
        assertThat(consume(requestedCart, checkout, product, mismatch.equals("quantity") ? 1 : 2).statusCode()).isEqualTo(409);
        assertThat(quantity(product)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "insufficient"})
    void shouldSkipMissingItemsButRejectImpossibleUnchangedQuantities(String change) {
        assertThat(consume(cart, checkout, change.equals("missing") ? UUID.randomUUID() : product, 4).statusCode())
                .isEqualTo(change.equals("missing") ? 204 : 409);
        assertThat(quantity(product)).isEqualTo(3);
        assertThat(quantity(unrelated)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cart.cart_consumptions", Long.class))
                .isEqualTo(change.equals("missing") ? 1 : 0);
    }

    @Test
    void shouldRollBackConsumptionMarkerAndQuantityMutationTogether() {
        jdbc.execute("""
                ALTER TABLE cart.cart_consumption_lines ADD CONSTRAINT test_reject_consumption
                CHECK (quantity < 0) NOT VALID
                """);
        try {
            assertThat(consume(cart, checkout, product, 2).statusCode()).isEqualTo(500);
        } finally {
            jdbc.execute("ALTER TABLE cart.cart_consumption_lines DROP CONSTRAINT test_reject_consumption");
        }
        assertThat(quantity(product)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cart.cart_consumptions", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cart.cart_consumption_lines", Long.class)).isZero();
    }

    @Test
    void shouldConsumeOnceUnderConcurrentDuplicateRequests() throws Exception {
        try (Connection lock = dataSource.getConnection();
                var statement = lock.prepareStatement("SELECT id FROM cart.carts WHERE id = ? FOR UPDATE")) {
            lock.setAutoCommit(false);
            statement.setObject(1, cart);
            statement.executeQuery().close();
            CompletableFuture<HttpResponse<String>> first = CompletableFuture.supplyAsync(() -> consume(cart, checkout, product, 2));
            CompletableFuture<HttpResponse<String>> second = CompletableFuture.supplyAsync(() -> consume(cart, checkout, product, 2));
            awaitBlockedRequests();
            lock.commit();
            assertThat(first.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
            assertThat(second.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
        }
        assertThat(quantity(product)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cart.cart_consumptions", Long.class)).isEqualTo(1);
    }

    @Test
    void shouldPreserveAnAdditionRacingWithCheckoutConsumption() throws Exception {
        try (Connection lock = dataSource.getConnection();
                var statement = lock.prepareStatement("SELECT id FROM cart.carts WHERE id = ? FOR UPDATE")) {
            lock.setAutoCommit(false);
            statement.setObject(1, cart);
            statement.executeQuery().close();
            CompletableFuture<?> addition = CompletableFuture.runAsync(() -> add.add(new AddCartItemCommand(cart, product, 1), TestIdentity.CUSTOMER));
            CompletableFuture<HttpResponse<String>> consumption =
                    CompletableFuture.supplyAsync(() -> consume(cart, checkout, product, 2));
            awaitBlockedRequests();
            lock.commit();
            addition.get(30, TimeUnit.SECONDS);
            assertThat(consumption.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
        }
        // Consume first: one original unit plus the addition. Add first: preserve the entire edited line.
        assertThat(quantity(product)).isIn(2, 4);
        assertThat(quantity(unrelated)).isEqualTo(1);
    }

    private int quantity(UUID productId) {
        return reader.getInternal(cart).getItems().stream().filter(line -> line.getProductId().equals(productId))
                .mapToInt(CartItem::getQuantity).findFirst().orElse(0);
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
        assertThat(blocked).as("both Cart mutations must be contending in PostgreSQL").isGreaterThanOrEqualTo(2);
    }

    private HttpResponse<String> consume(UUID cartId, UUID checkoutId, UUID productId, int quantity) {
        try {
            UUID revision = revisions.get(productId);
            String body = "[{\"productId\":\"" + productId + "\",\"quantity\":" + quantity
                    + ",\"revision\":" + (revision == null ? "null" : "\"" + revision + "\"") + "}]";
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/internal/v1/carts/"
                    + cartId + "/consumptions/" + checkoutId)).timeout(Duration.ofSeconds(20))
                    .header("Authorization", "Bearer " + TestIdentity.serviceToken()).header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(body)).build();
            try (HttpClient client = HttpClient.newHttpClient()) {
                return client.send(request, HttpResponse.BodyHandlers.ofString());
            }
        } catch (java.io.IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
