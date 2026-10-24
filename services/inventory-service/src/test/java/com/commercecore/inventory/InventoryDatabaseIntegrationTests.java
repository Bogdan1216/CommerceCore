package com.commercecore.inventory;

import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class InventoryDatabaseIntegrationTests {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final JdbcTemplate jdbcTemplate;
    private final EntityManagerFactory entityManagerFactory;

    @Autowired
    InventoryDatabaseIntegrationTests(JdbcTemplate jdbcTemplate, EntityManagerFactory entityManagerFactory) {
        this.jdbcTemplate = jdbcTemplate;
        this.entityManagerFactory = entityManagerFactory;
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
    void shouldDisableHibernateSchemaGenerationAndLeaveInventorySchemaEmpty() {
        // Spring Boot omits this Hibernate property when ddl-auto is none.
        assertThat(entityManagerFactory.getProperties().getOrDefault("hibernate.hbm2ddl.auto", "none"))
                .isEqualTo("none");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM information_schema.tables WHERE table_schema = 'inventory'
                """, Long.class)).isZero();
    }
}
