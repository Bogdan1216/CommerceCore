package com.commercecore.order;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import com.commercecore.order.application.CancelOrderService;
import com.commercecore.order.application.CreateOrderCommand;
import com.commercecore.order.application.CreateOrderItemCommand;
import com.commercecore.order.application.CreateOrderService;
import com.commercecore.order.application.GetOrderService;
import com.commercecore.order.application.OrderNotFoundException;
import com.commercecore.order.domain.InvalidOrderInputException;
import com.commercecore.order.domain.InvalidOrderStateException;
import com.commercecore.order.domain.OrderStatus;
import com.commercecore.order.infrastructure.persistence.Order;
import com.commercecore.order.infrastructure.persistence.OrderItem;
import com.commercecore.order.infrastructure.persistence.OrderRepository;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class OrderDatabaseIntegrationTests {


    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final JdbcTemplate jdbcTemplate;
    private final EntityManagerFactory entityManagerFactory;
    private final Environment environment;
    private final OrderRepository orderRepository;
    private final CreateOrderService createOrderService;
    private final GetOrderService getOrderService;
    private final CancelOrderService cancelOrderService;

    @Autowired
    OrderDatabaseIntegrationTests(JdbcTemplate jdbcTemplate, EntityManagerFactory entityManagerFactory,
            Environment environment, OrderRepository orderRepository, CreateOrderService createOrderService,
            GetOrderService getOrderService, CancelOrderService cancelOrderService) {
        this.jdbcTemplate = jdbcTemplate;
        this.entityManagerFactory = entityManagerFactory;
        this.environment = environment;
        this.orderRepository = orderRepository;
        this.createOrderService = createOrderService;
        this.getOrderService = getOrderService;
        this.cancelOrderService = cancelOrderService;
    }

    @BeforeEach
    void clearOrders() {
        jdbcTemplate.update("DELETE FROM orders.orders");
    }

    @Test
    void shouldApplyMigrationsWithoutHibernateSchemaGenerationOrOpenView() {
        assertThat(jdbcTemplate.queryForObject("SELECT version()", String.class)).startsWith("PostgreSQL ");
        assertThat(jdbcTemplate.queryForList("""
                SELECT version FROM public.flyway_schema_history WHERE success ORDER BY installed_rank
                """, String.class)).containsExactly("1", "2", "3", "4", "5");
        assertThat(jdbcTemplate.queryForObject("SELECT to_regclass('orders.orders')::text", String.class))
                .isEqualTo("orders.orders");
        assertThat(jdbcTemplate.queryForObject("SELECT to_regclass('orders.order_items')::text", String.class))
                .isEqualTo("orders.order_items");
        assertThat(entityManagerFactory.getProperties().getOrDefault("hibernate.hbm2ddl.auto", "none")).isEqualTo("none");
        assertThat(environment.getProperty("spring.jpa.open-in-view", Boolean.class)).isFalse();
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_schema = 'orders' AND table_name IN ('orders', 'order_items') AND is_nullable = 'NO'
                """, Long.class)).isEqualTo(13);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void shouldRejectNonpositiveQuantityInDatabase(int quantity) {
        UUID orderId = createSingleItemOrder().getId();

        assertThatThrownBy(() -> insertItem(orderId, UUID.randomUUID(), "Product", BigDecimal.ONE, quantity))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_order_items_quantity_positive");
        assertThat(itemCount()).isEqualTo(1);
    }

    @Test
    void shouldRejectNegativePriceInDatabase() {
        UUID orderId = createSingleItemOrder().getId();

        assertThatThrownBy(() -> insertItem(orderId, UUID.randomUUID(), "Product", new BigDecimal("-0.0001"), 1))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_order_items_unit_price_nonnegative");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"eur", "EU", "E1R"})
    void shouldRejectInvalidDatabaseCurrency(String currency) {
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO orders.orders (customer_id, id, status, currency) VALUES (?, ?, 'CREATED', ?)
                """, TestIdentity.CUSTOMER, UUID.randomUUID(), currency)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(orderRepository.count()).isZero();
    }

    @Test
    void shouldEnforceUniqueProductAndLocalForeignKey() {
        Order order = createSingleItemOrder();
        UUID productId = order.getItems().getFirst().getProductId();

        assertThatThrownBy(() -> insertItem(order.getId(), productId, "Duplicate", BigDecimal.ONE, 1))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_order_items_order_product");
        assertThatThrownBy(() -> insertItem(UUID.randomUUID(), UUID.randomUUID(), "Orphan", BigDecimal.ONE, 1))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_order_items_order");
        assertThat(itemCount()).isEqualTo(1);

        jdbcTemplate.update("DELETE FROM orders.orders WHERE id = ?", order.getId());

        assertThat(itemCount()).isZero();
    }

    @ParameterizedTest
    @MethodSource("missingDatabaseFields")
    void shouldRejectMissingSnapshotFields(UUID productId, String name, BigDecimal price, Integer quantity) {
        UUID orderId = createSingleItemOrder().getId();

        assertThatThrownBy(() -> insertItem(orderId, productId, name, price, quantity))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(itemCount()).isEqualTo(1);
    }

    static Stream<Arguments> missingDatabaseFields() {
        return Stream.of(
                Arguments.of(null, "Name", BigDecimal.ONE, 1),
                Arguments.of(UUID.randomUUID(), null, BigDecimal.ONE, 1),
                Arguments.of(UUID.randomUUID(), "Name", null, 1),
                Arguments.of(UUID.randomUUID(), "Name", BigDecimal.ONE, null));
    }

    @Test
    void shouldCreateAndRetrieveASingleItemSnapshot() {
        UUID productId = UUID.randomUUID();
        CreateOrderItemCommand snapshot = new CreateOrderItemCommand(productId, " Original product ", new BigDecimal("10.5000"), 2);

        Order created = createOrderService.create(new CreateOrderCommand(TestIdentity.CUSTOMER, "RON", List.of(snapshot)));
        Order loaded = getOrderService.getInternal(created.getId());

        assertThat(loaded.getId()).isNotNull();
        assertThat(loaded.getStatus()).isEqualTo(OrderStatus.CREATED);
        assertThat(loaded.getCurrency()).isEqualTo("RON");
        assertThat(loaded.getCreatedAt()).isNotNull();
        assertThat(loaded.getUpdatedAt()).isEqualTo(loaded.getCreatedAt());
        assertThat(loaded.getItems()).singleElement().satisfies(item -> {
            assertThat(item.getId()).isNotNull();
            assertThat(item.getProductId()).isEqualTo(productId);
            assertThat(item.getProductName()).isEqualTo(snapshot.productName());
            assertThat(item.getUnitPrice()).isEqualByComparingTo("10.5000");
            assertThat(item.getQuantity()).isEqualTo(2);
            assertThat(item.getCreatedAt()).isNotNull();
            assertThat(item.getLineTotal()).isEqualByComparingTo("21.00");
        });
        assertThat(loaded.getTotalAmount()).isEqualByComparingTo("21.00");
    }

    @Test
    void shouldDeriveExactTotalsFromMultipleImmutableSnapshots() {
        List<CreateOrderItemCommand> submitted = new ArrayList<>(List.of(
                new CreateOrderItemCommand(UUID.randomUUID(), "First", new BigDecimal("10.50"), 2),
                new CreateOrderItemCommand(UUID.randomUUID(), "Second", new BigDecimal("3.25"), 4)));
        CreateOrderCommand command = new CreateOrderCommand(TestIdentity.CUSTOMER, "EUR", submitted);
        submitted.clear();

        Order order = createOrderService.create(command);
        Order loaded = getOrderService.getInternal(order.getId());

        assertThat(loaded.getItems()).hasSize(2);
        assertThat(loaded.getItems()).extracting(OrderItem::getLineTotal)
                .usingComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .containsExactlyInAnyOrder(new BigDecimal("21.0000"), new BigDecimal("13.0000"));
        assertThat(loaded.getTotalAmount()).isEqualByComparingTo("34.00");
        assertThatThrownBy(() -> loaded.getItems().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> command.items().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThat(itemCount()).isEqualTo(2);
    }

    @Test
    void shouldAllowZeroPriceAndExactlyRepresentableTrailingZeroes() {
        Order free = createOrderService.create(new CreateOrderCommand(TestIdentity.CUSTOMER, "USD", List.of(
                new CreateOrderItemCommand(UUID.randomUUID(), "Free", BigDecimal.ZERO, 1))));
        Order precise = createOrderService.create(new CreateOrderCommand(TestIdentity.CUSTOMER, "EUR", List.of(
                new CreateOrderItemCommand(UUID.randomUUID(), "Precise", new BigDecimal("0.12340"), 3))));

        assertThat(getOrderService.getInternal(free.getId()).getTotalAmount()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(getOrderService.getInternal(precise.getId()).getTotalAmount()).isEqualByComparingTo("0.3702");
    }

    @ParameterizedTest
    @MethodSource("invalidOrders")
    void shouldRejectInvalidCreationWithoutPersistingAPartialAggregate(CreateOrderCommand command) {
        assertThatThrownBy(() -> createOrderService.create(command)).isInstanceOf(InvalidOrderInputException.class);

        assertThat(orderRepository.count()).isZero();
        assertThat(itemCount()).isZero();
    }

    static Stream<Arguments> invalidOrders() {
        UUID productId = UUID.randomUUID();
        CreateOrderItemCommand valid = new CreateOrderItemCommand(productId, "Product", BigDecimal.ONE, 1);
        List<Arguments> cases = new ArrayList<>();
        cases.add(Arguments.of((Object) null));
        cases.add(Arguments.of(new CreateOrderCommand(TestIdentity.CUSTOMER, "EUR", null)));
        cases.add(Arguments.of(new CreateOrderCommand(TestIdentity.CUSTOMER, "EUR", List.of())));
        cases.add(Arguments.of(new CreateOrderCommand(TestIdentity.CUSTOMER, "EUR", Arrays.asList(valid, null))));
        for (String currency : Arrays.asList(null, "", " ", "eur", "EU", "EURO", "E1R")) {
            cases.add(Arguments.of(new CreateOrderCommand(TestIdentity.CUSTOMER, currency, List.of(valid))));
        }
        cases.add(Arguments.of(new CreateOrderCommand(TestIdentity.CUSTOMER, "EUR", List.of(valid, valid))));
        List<CreateOrderItemCommand> invalidItems = List.of(
                new CreateOrderItemCommand(null, "Product", BigDecimal.ONE, 1),
                new CreateOrderItemCommand(UUID.randomUUID(), null, BigDecimal.ONE, 1),
                new CreateOrderItemCommand(UUID.randomUUID(), " \t", BigDecimal.ONE, 1),
                new CreateOrderItemCommand(UUID.randomUUID(), "n".repeat(181), BigDecimal.ONE, 1),
                new CreateOrderItemCommand(UUID.randomUUID(), "Product", null, 1),
                new CreateOrderItemCommand(UUID.randomUUID(), "Product", new BigDecimal("-0.01"), 1),
                new CreateOrderItemCommand(UUID.randomUUID(), "Product", new BigDecimal("1.23456"), 1),
                new CreateOrderItemCommand(UUID.randomUUID(), "Product", new BigDecimal("1000000000000000"), 1),
                new CreateOrderItemCommand(UUID.randomUUID(), "Product", BigDecimal.ONE, 0),
                new CreateOrderItemCommand(UUID.randomUUID(), "Product", BigDecimal.ONE, -1));
        for (CreateOrderItemCommand invalid : invalidItems) {
            cases.add(Arguments.of(new CreateOrderCommand(TestIdentity.CUSTOMER, "EUR", List.of(valid, invalid))));
        }
        return cases.stream();
    }

    @Test
    void shouldFetchOrderedSnapshotsWithOneQueryAndNoOpenPersistenceContext() {
        UUID orderId = createSingleItemOrder().getId();
        jdbcTemplate.update("DELETE FROM orders.order_items WHERE order_id = ?", orderId);
        UUID first = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID second = UUID.fromString("80000000-0000-0000-0000-000000000001");
        insertItemWithId(orderId, second, "Second");
        insertItemWithId(orderId, first, "First");
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();

        Order loaded = getOrderService.getInternal(orderId);

        assertThat(loaded.getItems()).extracting(OrderItem::getId).containsExactly(first, second);
        assertThat(loaded.getTotalAmount()).isEqualByComparingTo("2");
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"get", "cancel"})
    void shouldRejectMissingOrNullOrderIds(String operation) {
        UUID missing = UUID.randomUUID();
        assertThatThrownBy(() -> {
            if (operation.equals("get")) {
                getOrderService.getInternal(missing);
            } else {
                cancelOrderService.cancel(missing, TestIdentity.CUSTOMER);
            }
        }).isInstanceOf(OrderNotFoundException.class).hasMessageContaining(missing.toString());
        assertThatThrownBy(() -> {
            if (operation.equals("get")) {
                getOrderService.getInternal(null);
            } else {
                cancelOrderService.cancel(null, TestIdentity.CUSTOMER);
            }
        }).isInstanceOf(InvalidOrderInputException.class);
    }

    @Test
    void shouldCancelOnceWithoutChangingCommercialSnapshots() {
        UUID orderId = createSingleItemOrder().getId();
        jdbcTemplate.update("UPDATE orders.orders SET updated_at = '2026-01-01T00:00:00Z' WHERE id = ?", orderId);
        Order before = getOrderService.getInternal(orderId);

        Order cancelled = cancelOrderService.cancel(orderId, TestIdentity.CUSTOMER);

        assertThat(cancelled.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        Order persisted = getOrderService.getInternal(orderId);
        assertThat(persisted.getId()).isEqualTo(before.getId());
        assertThat(persisted.getCurrency()).isEqualTo(before.getCurrency());
        assertThat(persisted.getCreatedAt()).isEqualTo(before.getCreatedAt());
        assertThat(persisted.getUpdatedAt()).isAfter(before.getUpdatedAt());
        assertSameSnapshots(persisted, before);

        assertThatThrownBy(() -> cancelOrderService.cancel(orderId, TestIdentity.CUSTOMER)).isInstanceOf(InvalidOrderStateException.class);

        Order afterRejectedCancellation = getOrderService.getInternal(orderId);
        assertThat(afterRejectedCancellation.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(afterRejectedCancellation.getUpdatedAt()).isEqualTo(persisted.getUpdatedAt());
        assertSameSnapshots(afterRejectedCancellation, persisted);
    }

    private void assertSameSnapshots(Order actual, Order expected) {
        assertThat(actual.getItems()).usingRecursiveFieldByFieldElementComparatorIgnoringFields("order")
                .containsExactlyElementsOf(expected.getItems());
        assertThat(actual.getTotalAmount()).isEqualByComparingTo(expected.getTotalAmount());
    }

    private Order createSingleItemOrder() {
        return createOrderService.create(new CreateOrderCommand(TestIdentity.CUSTOMER, "EUR", List.of(
                new CreateOrderItemCommand(UUID.randomUUID(), "Product", new BigDecimal("10.50"), 2))));
    }

    private long itemCount() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM orders.order_items", Long.class);
    }

    private void insertItem(UUID orderId, UUID productId, String name, BigDecimal price, Integer quantity) {
        jdbcTemplate.update("""
                INSERT INTO orders.order_items (id, order_id, product_id, product_name, unit_price, quantity)
                VALUES (?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), orderId, productId, name, price, quantity);
    }

    private void insertItemWithId(UUID orderId, UUID id, String name) {
        jdbcTemplate.update("""
                INSERT INTO orders.order_items (id, order_id, product_id, product_name, unit_price, quantity, created_at)
                VALUES (?, ?, ?, ?, 1, 1, '2026-01-01T00:00:00Z')
                """, id, orderId, UUID.randomUUID(), name);
    }
}
