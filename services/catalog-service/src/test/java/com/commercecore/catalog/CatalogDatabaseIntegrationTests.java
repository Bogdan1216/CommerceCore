package com.commercecore.catalog;

import java.time.Instant;
import java.util.UUID;

import com.commercecore.catalog.infrastructure.persistence.Category;
import com.commercecore.catalog.infrastructure.persistence.CategoryRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class CatalogDatabaseIntegrationTests {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final JdbcTemplate jdbcTemplate;
    private final EntityManager entityManager;
    private final CategoryRepository categoryRepository;

    @Autowired
    CatalogDatabaseIntegrationTests(JdbcTemplate jdbcTemplate, EntityManager entityManager,
                                    CategoryRepository categoryRepository) {
        this.jdbcTemplate = jdbcTemplate;
        this.entityManager = entityManager;
        this.categoryRepository = categoryRepository;
    }

    @Test
    void shouldConnectToPostgresAndApplyInitialCatalogMigration() {
        assertThat(jdbcTemplate.queryForObject("SELECT version()", String.class))
                .startsWith("PostgreSQL ");

        assertThat(jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.schemata WHERE schema_name = 'catalog'
                )
                """, Boolean.class)).isTrue();

        assertThat(jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.tables
                    WHERE table_schema = 'public' AND table_name = 'flyway_schema_history'
                )
                """, Boolean.class)).isTrue();

        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM public.flyway_schema_history
                WHERE version = '1' AND success = true
                """, Long.class)).isEqualTo(1L);
    }

    @Test
    void shouldCreateCategoriesTableAndRecordSuccessfulMigration() {
        assertThat(jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.tables
                    WHERE table_schema = 'catalog' AND table_name = 'categories'
                )
                """, Boolean.class)).isTrue();

        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM public.flyway_schema_history
                WHERE version = '2' AND success = true
                """, Long.class)).isEqualTo(1L);
    }

    @Test
    @Transactional
    void shouldPersistAndReloadCategoryUsingFlywaySchema() {
        UUID id = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-01-01T10:00:00.123456Z");
        Instant updatedAt = Instant.parse("2026-01-02T11:00:00.654321Z");
        Category category = new Category(id, "Books", "Books-Unchanged", createdAt, updatedAt);

        entityManager.persist(category);
        entityManager.flush();
        entityManager.clear();

        Category reloaded = entityManager.find(Category.class, id);

        assertThat(reloaded).isNotNull();
        assertThat(reloaded.getId()).isEqualTo(id);
        assertThat(reloaded.getName()).isEqualTo("Books");
        assertThat(reloaded.getSlug()).isEqualTo("Books-Unchanged");
        assertThat(reloaded.getCreatedAt()).isEqualTo(createdAt);
        assertThat(reloaded.getUpdatedAt()).isEqualTo(updatedAt);
    }

    @Test
    @Transactional
    void shouldSaveCategoryAndFindByIdAndSlug() {
        UUID id = UUID.randomUUID();
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        Category category = new Category(id, "Music", "Music-Unchanged", timestamp, timestamp);

        categoryRepository.saveAndFlush(category);
        entityManager.clear();

        Category byId = categoryRepository.findById(id).orElseThrow();
        assertThat(byId.getName()).isEqualTo("Music");
        assertThat(byId.getSlug()).isEqualTo("Music-Unchanged");

        entityManager.clear();

        Category bySlug = categoryRepository.findBySlug("Music-Unchanged").orElseThrow();
        assertThat(bySlug.getId()).isEqualTo(id);
        assertThat(bySlug.getName()).isEqualTo("Music");
        assertThat(bySlug.getSlug()).isEqualTo("Music-Unchanged");
    }

    @Test
    @Transactional
    void shouldReturnEmptyForMissingSlug() {
        assertThat(categoryRepository.findBySlug("missing-category")).isEmpty();
    }
}
