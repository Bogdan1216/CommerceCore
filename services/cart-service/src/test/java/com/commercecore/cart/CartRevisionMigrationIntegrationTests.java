package com.commercecore.cart;

import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class CartRevisionMigrationIntegrationTests {
    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Test
    void shouldUpgradePopulatedCartsWithoutInventingHistoricalConsumptionRevisions() {
        Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .target("4").load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        UUID cartId = UUID.randomUUID();
        UUID itemId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID checkoutId = UUID.randomUUID();
        jdbc.update("INSERT INTO cart.carts(id, owner_user_id) VALUES (?, ?)", cartId, UUID.randomUUID());
        jdbc.update("INSERT INTO cart.cart_items(id, cart_id, product_id, quantity) VALUES (?, ?, ?, 2)", itemId, cartId, productId);
        jdbc.update("INSERT INTO cart.cart_consumptions(checkout_id, cart_id) VALUES (?, ?)", checkoutId, cartId);
        jdbc.update("INSERT INTO cart.cart_consumption_lines(checkout_id, product_id, quantity) VALUES (?, ?, 1)", checkoutId, productId);

        Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()).load().migrate();

        assertThat(jdbc.queryForObject("SELECT revision FROM cart.cart_items", UUID.class)).isEqualTo(itemId);
        assertThat(jdbc.queryForObject("SELECT quantity FROM cart.cart_items", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT revision FROM cart.cart_consumption_lines", UUID.class)).singleElement().isNull();
    }
}
