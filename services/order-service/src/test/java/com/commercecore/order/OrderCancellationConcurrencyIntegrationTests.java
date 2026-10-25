package com.commercecore.order;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;

import com.commercecore.order.application.CancelOrderService;
import com.commercecore.order.application.CreateOrderCommand;
import com.commercecore.order.application.CreateOrderItemCommand;
import com.commercecore.order.application.CreateOrderService;
import com.commercecore.order.application.GetOrderService;
import com.commercecore.order.domain.InvalidOrderStateException;
import com.commercecore.order.domain.OrderStatus;
import com.commercecore.order.infrastructure.persistence.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.datasource.hikari.connection-init-sql=SET statement_timeout TO '10s'")
class OrderCancellationConcurrencyIntegrationTests {


    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final CreateOrderService createOrderService;
    private final CancelOrderService cancelOrderService;
    private final GetOrderService getOrderService;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    OrderCancellationConcurrencyIntegrationTests(CreateOrderService createOrderService,
            CancelOrderService cancelOrderService, GetOrderService getOrderService, JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager) {
        this.createOrderService = createOrderService;
        this.cancelOrderService = cancelOrderService;
        this.getOrderService = getOrderService;
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Test
    @Timeout(40)
    void shouldAllowOnlyOneCompetingCancellation() throws InterruptedException, ExecutionException, TimeoutException {
        Order created = createOrderService.create(new CreateOrderCommand(TestIdentity.CUSTOMER, "EUR", List.of(
                new CreateOrderItemCommand(UUID.randomUUID(), "Product", new BigDecimal("10.50"), 2))));
        UUID orderId = created.getId();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        List<Future<Boolean>> futures = new ArrayList<>();
        try {
            transactionTemplate.executeWithoutResult(status -> {
                jdbcTemplate.queryForObject("SELECT id FROM orders.orders WHERE id = ? FOR UPDATE", UUID.class, orderId);
                for (int index = 0; index < 2; index++) {
                    futures.add(executor.submit(() -> {
                        ready.countDown();
                        if (!start.await(5, TimeUnit.SECONDS)) {
                            throw new AssertionError("Cancellation start signal timed out");
                        }
                        try {
                            cancelOrderService.cancel(orderId, TestIdentity.CUSTOMER);
                            return true;
                        } catch (InvalidOrderStateException exception) {
                            return false;
                        }
                    }));
                }
                awaitReady(ready);
                start.countDown();
                awaitDatabaseContention();
            });

            assertThat(List.of(futures.get(0).get(10, TimeUnit.SECONDS), futures.get(1).get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
            Order persisted = getOrderService.getInternal(orderId);
            assertThat(persisted.getStatus()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(persisted.getTotalAmount()).isEqualByComparingTo("21.00");
            assertThat(persisted.getItems()).hasSize(1);
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(12, TimeUnit.SECONDS)).isTrue();
        }
    }

    private void awaitReady(CountDownLatch ready) {
        try {
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted waiting for cancellation workers", exception);
        }
    }

    private void awaitDatabaseContention() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            jdbcTemplate.execute("SELECT pg_stat_clear_snapshot()");
            Long blocked = jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM pg_stat_activity
                    WHERE datname = current_database() AND wait_event_type = 'Lock'
                    """, Long.class);
            if (blocked == 2) {
                return;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
        throw new AssertionError("Both cancellations must contend on the PostgreSQL row lock");
    }
}
