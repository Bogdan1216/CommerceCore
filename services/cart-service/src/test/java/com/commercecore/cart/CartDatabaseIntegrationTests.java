package com.commercecore.cart;

import java.time.Instant;
import java.util.UUID;

import com.commercecore.cart.application.AddCartItemCommand;
import com.commercecore.cart.application.AddCartItemService;
import com.commercecore.cart.application.CartNotFoundException;
import com.commercecore.cart.application.CreateCartService;
import com.commercecore.cart.application.GetCartService;
import com.commercecore.cart.application.InvalidCartInputException;
import com.commercecore.cart.application.RemoveCartItemService;
import com.commercecore.cart.application.UpdateCartItemQuantityCommand;
import com.commercecore.cart.application.UpdateCartItemQuantityService;
import com.commercecore.cart.domain.CartItemNotFoundException;
import com.commercecore.cart.domain.InvalidCartQuantityException;
import com.commercecore.cart.infrastructure.persistence.Cart;
import com.commercecore.cart.infrastructure.persistence.CartItem;
import com.commercecore.cart.infrastructure.persistence.CartRepository;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
class CartDatabaseIntegrationTests {


    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final JdbcTemplate jdbcTemplate;
    private final EntityManagerFactory entityManagerFactory;
    private final Environment environment;
    private final CartRepository cartRepository;
    private final CreateCartService createCartService;
    private final GetCartService getCartService;
    private final AddCartItemService addCartItemService;
    private final UpdateCartItemQuantityService updateService;
    private final RemoveCartItemService removeService;

    @Autowired
    CartDatabaseIntegrationTests(JdbcTemplate jdbcTemplate, EntityManagerFactory entityManagerFactory,
            Environment environment, CartRepository cartRepository, CreateCartService createCartService,
            GetCartService getCartService, AddCartItemService addCartItemService,
            UpdateCartItemQuantityService updateService, RemoveCartItemService removeService) {
        this.jdbcTemplate = jdbcTemplate;
        this.entityManagerFactory = entityManagerFactory;
        this.environment = environment;
        this.cartRepository = cartRepository;
        this.createCartService = createCartService;
        this.getCartService = getCartService;
        this.addCartItemService = addCartItemService;
        this.updateService = updateService;
        this.removeService = removeService;
    }

    @BeforeEach
    void clearCarts() {
        jdbcTemplate.update("DELETE FROM cart.carts");
    }

    @Test
    void shouldApplyFlywayMigrationsWithoutHibernateSchemaGeneration() {
        assertThat(jdbcTemplate.queryForObject("SELECT version()", String.class)).startsWith("PostgreSQL ");
        assertThat(jdbcTemplate.queryForList("""
                SELECT version FROM public.flyway_schema_history WHERE success ORDER BY installed_rank
                """, String.class)).containsExactly("1", "2", "3", "4", "5");
        assertThat(jdbcTemplate.queryForObject("SELECT to_regclass('cart.carts')::text", String.class))
                .isEqualTo("cart.carts");
        assertThat(jdbcTemplate.queryForObject("SELECT to_regclass('cart.cart_items')::text", String.class))
                .isEqualTo("cart.cart_items");
        assertThat(entityManagerFactory.getProperties().getOrDefault("hibernate.hbm2ddl.auto", "none"))
                .isEqualTo("none");
        assertThat(environment.getProperty("spring.jpa.open-in-view", Boolean.class)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void shouldRejectNonpositiveQuantityInDatabase(int quantity) {
        UUID cartId = createCartService.create(TestIdentity.CUSTOMER).getId();

        assertThatThrownBy(() -> insertItem(cartId, UUID.randomUUID(), UUID.randomUUID(), quantity))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_cart_items_quantity_positive");
        assertThat(itemCount()).isZero();
    }

    @Test
    void shouldEnforceUniqueProductPerCartAndLocalOwnership() {
        UUID cartId = createCartService.create(TestIdentity.CUSTOMER).getId();
        UUID productId = UUID.randomUUID();
        insertItem(cartId, UUID.randomUUID(), productId, 2);

        assertThatThrownBy(() -> insertItem(cartId, UUID.randomUUID(), productId, 3))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_cart_items_cart_product");
        assertThatThrownBy(() -> insertItem(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_cart_items_cart");
        assertThat(itemCount()).isEqualTo(1);

        jdbcTemplate.update("DELETE FROM cart.carts WHERE id = ?", cartId);

        assertThat(itemCount()).isZero();
    }

    @Test
    void shouldCreateAndRetrieveAnEmptyCart() {
        Cart created = createCartService.create(TestIdentity.CUSTOMER);

        assertThat(created.getId()).isNotNull();
        assertThat(created.getCreatedAt()).isNotNull();
        assertThat(created.getUpdatedAt()).isEqualTo(created.getCreatedAt());
        Cart loaded = getCartService.getInternal(created.getId());
        assertThat(loaded.getId()).isEqualTo(created.getId());
        assertThat(loaded.getItems()).isEmpty();
        assertThat(cartRepository.count()).isEqualTo(1);
    }

    @Test
    void shouldRetrieveOrderedItemsInOneQueryWithoutAnOpenPersistenceContext() {
        UUID cartId = createCartService.create(TestIdentity.CUSTOMER).getId();
        UUID first = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID second = UUID.fromString("80000000-0000-0000-0000-000000000001");
        UUID earlier = UUID.randomUUID();
        insertItem(cartId, second, UUID.randomUUID(), 3);
        insertItem(cartId, first, UUID.randomUUID(), 2);
        insertItem(cartId, earlier, UUID.randomUUID(), 1);
        jdbcTemplate.update("UPDATE cart.cart_items SET created_at = '2025-01-01T00:00:00Z' WHERE id = ?", earlier);
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();

        Cart loaded = getCartService.getInternal(cartId);

        assertThat(loaded.getItems()).extracting(CartItem::getId).containsExactly(earlier, first, second);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
        assertThatThrownBy(() -> loaded.getItems().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void shouldAddExternalProductsAndIncrementAnExistingLineWithoutChangingItsIdentity() {
        Cart initial = oldEmptyCart();
        UUID productId = UUID.randomUUID();
        addCartItemService.add(new AddCartItemCommand(initial.getId(), productId, 2), TestIdentity.CUSTOMER);
        CartItem before = getCartService.getInternal(initial.getId()).getItems().getFirst();

        Cart increased = addCartItemService.add(new AddCartItemCommand(initial.getId(), productId, 3), TestIdentity.CUSTOMER);

        assertThat(increased.getItems()).singleElement().satisfies(item -> {
            assertThat(item.getId()).isEqualTo(before.getId());
            assertThat(item.getProductId()).isEqualTo(productId);
            assertThat(item.getQuantity()).isEqualTo(5);
            assertThat(item.getCreatedAt()).isEqualTo(before.getCreatedAt());
        });
        Cart loaded = getCartService.getInternal(initial.getId());
        assertThat(loaded.getCreatedAt()).isEqualTo(initial.getCreatedAt());
        assertThat(loaded.getUpdatedAt()).isAfter(initial.getUpdatedAt());
        assertThat(loaded.getItems().getFirst().getQuantity()).isEqualTo(5);
        UUID otherProduct = UUID.randomUUID();
        addCartItemService.add(new AddCartItemCommand(initial.getId(), otherProduct, 4), TestIdentity.CUSTOMER);
        assertThat(getCartService.getInternal(initial.getId()).getItems()).extracting(CartItem::getProductId)
                .containsExactlyInAnyOrder(productId, otherProduct);
        assertThat(itemCount()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void shouldRejectInvalidAddWithoutChangingPersistedState(int quantity) {
        Cart before = cartWithItem(2);
        UUID productId = before.getItems().getFirst().getProductId();

        assertThatThrownBy(() -> addCartItemService.add(new AddCartItemCommand(before.getId(), productId, quantity), TestIdentity.CUSTOMER))
                .isInstanceOf(InvalidCartQuantityException.class);

        assertUnchanged(before);
        assertThatThrownBy(() -> addCartItemService.add(new AddCartItemCommand(before.getId(), UUID.randomUUID(), quantity), TestIdentity.CUSTOMER))
                .isInstanceOf(InvalidCartQuantityException.class);
        assertUnchanged(before);
    }

    @Test
    void shouldRejectOverflowWithoutChangingTheCartOrItsItem() {
        Cart before = cartWithItem(Integer.MAX_VALUE);
        UUID productId = before.getItems().getFirst().getProductId();

        assertThatThrownBy(() -> addCartItemService.add(new AddCartItemCommand(before.getId(), productId, 1), TestIdentity.CUSTOMER))
                .isInstanceOf(InvalidCartQuantityException.class).hasCauseInstanceOf(ArithmeticException.class);

        assertUnchanged(before);
    }

    @ParameterizedTest
    @ValueSource(ints = {7, 1})
    void shouldReplaceQuantityAndPreserveItemIdentity(int quantity) {
        Cart before = cartWithItem(2);
        CartItem original = before.getItems().getFirst();

        Cart updated = updateService.update(new UpdateCartItemQuantityCommand(before.getId(), original.getProductId(), quantity), TestIdentity.CUSTOMER);

        assertThat(updated.getItems()).singleElement().satisfies(item -> {
            assertThat(item.getId()).isEqualTo(original.getId());
            assertThat(item.getQuantity()).isEqualTo(quantity);
            assertThat(item.getCreatedAt()).isEqualTo(original.getCreatedAt());
        });
        assertThat(getCartService.getInternal(before.getId()).getItems().getFirst().getQuantity()).isEqualTo(quantity);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void shouldRejectNonpositiveReplacementWithoutDeletingTheItem(int quantity) {
        Cart before = cartWithItem(2);

        assertThatThrownBy(() -> updateService.update(new UpdateCartItemQuantityCommand(before.getId(),
                before.getItems().getFirst().getProductId(), quantity), TestIdentity.CUSTOMER)).isInstanceOf(InvalidCartQuantityException.class);

        assertUnchanged(before);
    }

    @Test
    void shouldRemoveOnlyTheRequestedLineFromTheRequestedCart() {
        Cart before = cartWithItem(2);
        UUID removedProduct = before.getItems().getFirst().getProductId();
        UUID retainedProduct = UUID.randomUUID();
        addCartItemService.add(new AddCartItemCommand(before.getId(), retainedProduct, 4), TestIdentity.CUSTOMER);
        Cart other = createCartService.create(TestIdentity.CUSTOMER);
        addCartItemService.add(new AddCartItemCommand(other.getId(), removedProduct, 9), TestIdentity.CUSTOMER);
        CartItem retained = getCartService.getInternal(before.getId()).getItems().stream()
                .filter(item -> item.getProductId().equals(retainedProduct)).findFirst().orElseThrow();

        removeService.remove(before.getId(), removedProduct, TestIdentity.CUSTOMER);

        assertThat(getCartService.getInternal(before.getId()).getItems()).singleElement()
                .usingRecursiveComparison().ignoringFields("cart").isEqualTo(retained);
        assertThat(getCartService.getInternal(other.getId()).getItems()).singleElement().satisfies(item -> {
            assertThat(item.getProductId()).isEqualTo(removedProduct);
            assertThat(item.getQuantity()).isEqualTo(9);
        });
        assertThat(itemCount()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"get", "add", "update", "remove"})
    void shouldRejectMissingCart(String operation) {
        UUID cartId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();

        assertThatThrownBy(() -> {
            switch (operation) {
                case "get" -> getCartService.getInternal(cartId);
                case "add" -> addCartItemService.add(new AddCartItemCommand(cartId, productId, 1), TestIdentity.CUSTOMER);
                case "update" -> updateService.update(new UpdateCartItemQuantityCommand(cartId, productId, 1), TestIdentity.CUSTOMER);
                case "remove" -> removeService.remove(cartId, productId, TestIdentity.CUSTOMER);
                default -> throw new AssertionError("Unknown operation");
            }
        }).isInstanceOf(CartNotFoundException.class).hasMessageContaining(cartId.toString());
        assertThat(itemCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"update", "remove"})
    void shouldRejectMissingItemWithoutChangingOtherItems(String operation) {
        Cart before = cartWithItem(2);
        UUID missingProduct = UUID.randomUUID();

        assertThatThrownBy(() -> {
            if (operation.equals("update")) {
                updateService.update(new UpdateCartItemQuantityCommand(before.getId(), missingProduct, 1), TestIdentity.CUSTOMER);
            } else {
                removeService.remove(before.getId(), missingProduct, TestIdentity.CUSTOMER);
            }
        }).isInstanceOf(CartItemNotFoundException.class).hasMessageContaining(missingProduct.toString());
        assertUnchanged(before);
    }

    @Test
    void shouldRejectMissingCommandsAndIdentifiersAtTheApplicationBoundary() {
        UUID cartId = createCartService.create(TestIdentity.CUSTOMER).getId();
        UUID productId = UUID.randomUUID();

        assertThatThrownBy(() -> getCartService.getInternal(null)).isInstanceOf(InvalidCartInputException.class);
        assertThatThrownBy(() -> addCartItemService.add(null, TestIdentity.CUSTOMER)).isInstanceOf(InvalidCartInputException.class);
        assertThatThrownBy(() -> addCartItemService.add(new AddCartItemCommand(null, productId, 1), TestIdentity.CUSTOMER))
                .isInstanceOf(InvalidCartInputException.class);
        assertThatThrownBy(() -> addCartItemService.add(new AddCartItemCommand(cartId, null, 1), TestIdentity.CUSTOMER))
                .isInstanceOf(InvalidCartInputException.class);
        assertThatThrownBy(() -> updateService.update(null, TestIdentity.CUSTOMER)).isInstanceOf(InvalidCartInputException.class);
        assertThatThrownBy(() -> updateService.update(new UpdateCartItemQuantityCommand(null, productId, 1), TestIdentity.CUSTOMER))
                .isInstanceOf(InvalidCartInputException.class);
        assertThatThrownBy(() -> updateService.update(new UpdateCartItemQuantityCommand(cartId, null, 1), TestIdentity.CUSTOMER))
                .isInstanceOf(InvalidCartInputException.class);
        assertThatThrownBy(() -> removeService.remove(null, productId, TestIdentity.CUSTOMER)).isInstanceOf(InvalidCartInputException.class);
        assertThatThrownBy(() -> removeService.remove(cartId, null, TestIdentity.CUSTOMER)).isInstanceOf(InvalidCartInputException.class);
        assertThat(itemCount()).isZero();
    }

    private Cart cartWithItem(int quantity) {
        Cart cart = oldEmptyCart();
        addCartItemService.add(new AddCartItemCommand(cart.getId(), UUID.randomUUID(), quantity), TestIdentity.CUSTOMER);
        return getCartService.getInternal(cart.getId());
    }

    private Cart oldEmptyCart() {
        Instant timestamp = Instant.parse("2026-01-01T00:00:00Z");
        return cartRepository.saveAndFlush(new Cart(TestIdentity.CUSTOMER, UUID.randomUUID(), timestamp, timestamp));
    }

    private void assertUnchanged(Cart before) {
        Cart loaded = getCartService.getInternal(before.getId());
        assertThat(loaded.getCreatedAt()).isEqualTo(before.getCreatedAt());
        assertThat(loaded.getUpdatedAt()).isEqualTo(before.getUpdatedAt());
        assertThat(loaded.getItems()).usingRecursiveFieldByFieldElementComparatorIgnoringFields("cart")
                .containsExactlyElementsOf(before.getItems());
    }

    private long itemCount() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM cart.cart_items", Long.class);
    }

    private void insertItem(UUID cartId, UUID id, UUID productId, int quantity) {
        jdbcTemplate.update("""
                INSERT INTO cart.cart_items (id, cart_id, product_id, quantity, revision, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z')
                """, id, cartId, productId, quantity, id);
    }
}
