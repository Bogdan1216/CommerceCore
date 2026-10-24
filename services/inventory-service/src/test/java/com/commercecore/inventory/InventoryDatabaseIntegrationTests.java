package com.commercecore.inventory;

import java.time.Instant;
import java.util.UUID;

import com.commercecore.inventory.infrastructure.persistence.InventoryItem;
import com.commercecore.inventory.infrastructure.persistence.InventoryItemRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

    @Autowired
    InventoryDatabaseIntegrationTests(JdbcTemplate jdbcTemplate, EntityManagerFactory entityManagerFactory,
                                      InventoryItemRepository inventoryItemRepository, EntityManager entityManager) {
        this.jdbcTemplate = jdbcTemplate;
        this.entityManagerFactory = entityManagerFactory;
        this.inventoryItemRepository = inventoryItemRepository;
        this.entityManager = entityManager;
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
}
