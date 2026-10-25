package com.commercecore.inventory;

import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;

import com.commercecore.inventory.application.AdjustStockCommand;
import com.commercecore.inventory.application.AdjustStockService;
import com.commercecore.inventory.application.GetInventoryItemService;
import com.commercecore.inventory.application.InitializeInventoryItemCommand;
import com.commercecore.inventory.application.InitializeInventoryItemService;
import com.commercecore.inventory.application.InventoryItemAlreadyExistsException;
import com.commercecore.inventory.application.InvalidInventoryInputException;
import com.commercecore.inventory.application.InventoryItemNotFoundException;
import com.commercecore.inventory.domain.InvalidStockAdjustmentException;
import com.commercecore.inventory.infrastructure.persistence.InventoryItem;
import com.commercecore.inventory.infrastructure.persistence.InventoryItemRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class InventoryDatabaseIntegrationTests {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final JdbcTemplate jdbcTemplate;
    private final EntityManagerFactory entityManagerFactory;
    private final InventoryItemRepository inventoryItemRepository;
    private final EntityManager entityManager;
    private final AdjustStockService adjustStockService;
    private final InitializeInventoryItemService initializeInventoryItemService;
    private final GetInventoryItemService getInventoryItemService;

    @Autowired
    InventoryDatabaseIntegrationTests(JdbcTemplate jdbcTemplate, EntityManagerFactory entityManagerFactory,
                                      InventoryItemRepository inventoryItemRepository, EntityManager entityManager,
                                      AdjustStockService adjustStockService,
                                      InitializeInventoryItemService initializeInventoryItemService,
                                      GetInventoryItemService getInventoryItemService) {
        this.jdbcTemplate = jdbcTemplate;
        this.entityManagerFactory = entityManagerFactory;
        this.inventoryItemRepository = inventoryItemRepository;
        this.entityManager = entityManager;
        this.adjustStockService = adjustStockService;
        this.initializeInventoryItemService = initializeInventoryItemService;
        this.getInventoryItemService = getInventoryItemService;
    }

    @Test
    void shouldConnectToPostgresAndApplyInitialInventoryMigration() {
        assertThat(jdbcTemplate.queryForObject("SELECT version()", String.class)).startsWith("PostgreSQL ");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.schemata WHERE schema_name = 'inventory'
                )
                """, Boolean.class)).isTrue();
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM public.flyway_schema_history
                WHERE version = '1' AND success = true
                """, Long.class)).isEqualTo(1L);
    }

    @Test
    void shouldDisableHibernateSchemaGeneration() {
        // Spring Boot omits this Hibernate property when ddl-auto is none.
        assertThat(entityManagerFactory.getProperties().getOrDefault("hibernate.hbm2ddl.auto", "none"))
                .isEqualTo("none");
    }

    @Test
    void shouldCreateInventoryItemsTableAndRecordSuccessfulMigration() {
        assertThat(jdbcTemplate.queryForObject("SELECT to_regclass('inventory.inventory_items')::text", String.class))
                .isEqualTo("inventory.inventory_items");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM public.flyway_schema_history WHERE version = '2' AND success = true
                """, Long.class)).isEqualTo(1L);
    }

    @ParameterizedTest
    @CsvSource({"10, 3", "0, 0", "5, 5"})
    @Transactional
    void shouldPersistAndReloadInventoryItemForExternalProduct(int onHand, int reserved) {
        UUID id = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-01-01T10:00:00Z");
        Instant updatedAt = Instant.parse("2026-01-02T10:00:00Z");
        inventoryItemRepository.saveAndFlush(new InventoryItem(id, productId, onHand, reserved, createdAt, updatedAt));
        entityManager.clear();

        InventoryItem loaded = inventoryItemRepository.findById(id).orElseThrow();

        assertThat(loaded.getId()).isEqualTo(id);
        assertThat(loaded.getProductId()).isEqualTo(productId);
        assertThat(loaded.getOnHandQuantity()).isEqualTo(onHand);
        assertThat(loaded.getReservedQuantity()).isEqualTo(reserved);
        assertThat(loaded.getCreatedAt()).isEqualTo(createdAt);
        assertThat(loaded.getUpdatedAt()).isEqualTo(updatedAt);
        assertThat(inventoryItemRepository.findByProductId(productId).orElseThrow().getId()).isEqualTo(id);
    }

    @Test
    @Transactional
    void shouldApplyDatabaseDefaultsForZeroStock() {
        UUID id = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO inventory.inventory_items (id, product_id) VALUES (?, ?)", id, productId);

        InventoryItem loaded = inventoryItemRepository.findByProductId(productId).orElseThrow();

        assertThat(loaded.getOnHandQuantity()).isZero();
        assertThat(loaded.getReservedQuantity()).isZero();
        assertThat(loaded.getCreatedAt()).isNotNull();
        assertThat(loaded.getUpdatedAt()).isNotNull();
    }

    @Test
    @Transactional
    void shouldRejectDuplicateProductId() {
        UUID productId = UUID.randomUUID();
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        inventoryItemRepository.saveAndFlush(new InventoryItem(UUID.randomUUID(), productId, 10, 3, timestamp, timestamp));

        assertThatThrownBy(() -> inventoryItemRepository.saveAndFlush(
                new InventoryItem(UUID.randomUUID(), productId, 0, 0, timestamp, timestamp)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_inventory_items_product_id");
    }

    @ParameterizedTest
    @CsvSource({
            "-1, 0, ck_inventory_items_on_hand_non_negative",
            "5, -1, ck_inventory_items_reserved_non_negative",
            "5, 6, ck_inventory_items_reserved_not_above_on_hand"})
    @Transactional
    void shouldRejectInvalidQuantitiesInDatabase(int onHand, int reserved, String constraint) {
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO inventory.inventory_items (id, product_id, on_hand_quantity, reserved_quantity)
                VALUES (?, ?, ?, ?)
                """, UUID.randomUUID(), UUID.randomUUID(), onHand, reserved))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }

    @Test
    @Transactional
    void shouldFindOnlyInventoryItemForRequestedProduct() {
        UUID firstProductId = UUID.randomUUID();
        UUID secondProductId = UUID.randomUUID();
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        InventoryItem first = inventoryItemRepository.saveAndFlush(
                new InventoryItem(UUID.randomUUID(), firstProductId, 10, 3, timestamp, timestamp));
        InventoryItem second = inventoryItemRepository.saveAndFlush(
                new InventoryItem(UUID.randomUUID(), secondProductId, 5, 5, timestamp, timestamp));
        entityManager.clear();

        assertThat(inventoryItemRepository.findByProductId(firstProductId).orElseThrow().getId()).isEqualTo(first.getId());
        assertThat(inventoryItemRepository.findByProductId(secondProductId).orElseThrow().getId()).isEqualTo(second.getId());
        assertThat(inventoryItemRepository.findByProductId(UUID.randomUUID())).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"10, 2, 5, 15", "10, 2, -5, 5", "10, 7, -3, 7", "5, 0, -5, 0"})
    void shouldAdjustAndCommitStockWhilePreservingIdentity(int onHand, int reserved, int delta, int expected) {
        InventoryItem original = persistStockItem(onHand, reserved);
        try {
            Instant before = Instant.now();

            InventoryItem adjusted = adjustStockService.adjust(new AdjustStockCommand(original.getProductId(), delta));

            assertThat(adjusted.getOnHandQuantity()).isEqualTo(expected);
            assertThat(adjusted.getUpdatedAt()).isBetween(before, Instant.now()).isAfter(original.getUpdatedAt());
            InventoryItem loaded = inventoryItemRepository.findByProductId(original.getProductId()).orElseThrow();
            assertThat(loaded.getOnHandQuantity()).isEqualTo(expected);
            assertThat(loaded.getId()).isEqualTo(original.getId());
            assertThat(loaded.getProductId()).isEqualTo(original.getProductId());
            assertThat(loaded.getCreatedAt()).isEqualTo(original.getCreatedAt());
            assertThat(loaded.getReservedQuantity()).isEqualTo(reserved);
            assertThat(loaded.getUpdatedAt()).isBetween(adjusted.getUpdatedAt().minusNanos(1_000),
                    adjusted.getUpdatedAt().plusNanos(1_000));
        } finally {
            inventoryItemRepository.deleteById(original.getId());
        }
    }

    @ParameterizedTest
    @CsvSource({"10, 7, -4", "5, 0, -6", "2147483647, 0, 1"})
    void shouldRejectInvalidAdjustmentWithoutChangingPersistedState(int onHand, int reserved, int delta) {
        InventoryItem original = persistStockItem(onHand, reserved);
        try {
            assertThatThrownBy(() -> adjustStockService.adjust(new AdjustStockCommand(original.getProductId(), delta)))
                    .isInstanceOf(InvalidStockAdjustmentException.class);

            assertThat(inventoryItemRepository.findById(original.getId()).orElseThrow())
                    .usingRecursiveComparison().isEqualTo(original);
        } finally {
            inventoryItemRepository.deleteById(original.getId());
        }
    }

    @Test
    void shouldRejectAdjustmentForUnknownProduct() {
        UUID productId = UUID.randomUUID();
        long countBefore = inventoryItemRepository.count();

        assertThatThrownBy(() -> adjustStockService.adjust(new AdjustStockCommand(productId, 5)))
                .isInstanceOf(InventoryItemNotFoundException.class).hasMessageContaining(productId.toString());
        assertThat(inventoryItemRepository.findByProductId(productId)).isEmpty();
        assertThat(inventoryItemRepository.count()).isEqualTo(countBefore);
    }

    @ParameterizedTest
    @MethodSource("invalidAdjustmentCommands")
    void shouldRejectInvalidAdjustmentInputWithoutChangingPersistedState(AdjustStockCommand command) {
        InventoryItem original = persistStockItem(10, 2);
        try {
            AdjustStockCommand input = command != null && command.productId() != null
                    ? new AdjustStockCommand(original.getProductId(), command.quantityDelta()) : command;

            assertThatThrownBy(() -> adjustStockService.adjust(input)).isInstanceOf(InvalidInventoryInputException.class);
            assertThat(inventoryItemRepository.findById(original.getId()).orElseThrow())
                    .usingRecursiveComparison().isEqualTo(original);
        } finally {
            inventoryItemRepository.deleteById(original.getId());
        }
    }

    static Stream<AdjustStockCommand> invalidAdjustmentCommands() {
        return Stream.of(null, new AdjustStockCommand(null, 5), new AdjustStockCommand(UUID.randomUUID(), 0));
    }

    @Test
    void shouldAdjustOnlyRequestedInventoryItem() {
        InventoryItem first = persistStockItem(10, 2);
        InventoryItem other = persistStockItem(20, 5);
        try {
            adjustStockService.adjust(new AdjustStockCommand(first.getProductId(), 5));

            assertThat(inventoryItemRepository.findById(first.getId()).orElseThrow().getOnHandQuantity()).isEqualTo(15);
            assertThat(inventoryItemRepository.findById(other.getId()).orElseThrow())
                    .usingRecursiveComparison().isEqualTo(other);
        } finally {
            inventoryItemRepository.deleteById(first.getId());
            inventoryItemRepository.deleteById(other.getId());
        }
    }

    @ParameterizedTest
    @MethodSource("invalidInitializationCommands")
    void shouldRejectInvalidInitializationCommand(InitializeInventoryItemCommand command) {
        long countBefore = inventoryItemRepository.count();

        assertThatThrownBy(() -> initializeInventoryItemService.initialize(command))
                .isInstanceOf(InvalidInventoryInputException.class);
        assertThat(inventoryItemRepository.count()).isEqualTo(countBefore);
    }

    static Stream<InitializeInventoryItemCommand> invalidInitializationCommands() {
        return Stream.of(null, new InitializeInventoryItemCommand(null, 1),
                new InitializeInventoryItemCommand(UUID.randomUUID(), -1));
    }

    @Test
    void shouldRejectInitializationForExistingProductWithSpecificException() {
        InventoryItem original = persistStockItem(10, 2);
        try {
            assertThatThrownBy(() -> initializeInventoryItemService.initialize(
                    new InitializeInventoryItemCommand(original.getProductId(), 5)))
                    .isInstanceOf(InventoryItemAlreadyExistsException.class);
            assertThat(getInventoryItemService.get(original.getProductId()))
                    .usingRecursiveComparison().isEqualTo(original);
        } finally {
            inventoryItemRepository.deleteById(original.getId());
        }
    }

    @Test
    void shouldRejectNullProductIdForInventoryRetrieval() {
        assertThatThrownBy(() -> getInventoryItemService.get(null)).isInstanceOf(InvalidInventoryInputException.class);
    }

    private InventoryItem persistStockItem(int onHand, int reserved) {
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        return inventoryItemRepository.saveAndFlush(
                new InventoryItem(UUID.randomUUID(), UUID.randomUUID(), onHand, reserved, timestamp, timestamp));
    }
}
