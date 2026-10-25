package com.commercecore.payment;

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

import com.commercecore.payment.application.CreatePaymentAttemptCommand;
import com.commercecore.payment.application.CreatePaymentAttemptService;
import com.commercecore.payment.application.GetPaymentAttemptService;
import com.commercecore.payment.application.MarkPaymentFailedService;
import com.commercecore.payment.application.MarkPaymentSucceededService;
import com.commercecore.payment.domain.InvalidPaymentStateException;
import com.commercecore.payment.domain.PaymentStatus;
import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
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
class PaymentConcurrencyIntegrationTests {


    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final CreatePaymentAttemptService createService;
    private final GetPaymentAttemptService getService;
    private final MarkPaymentSucceededService succeededService;
    private final MarkPaymentFailedService failedService;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    PaymentConcurrencyIntegrationTests(CreatePaymentAttemptService createService, GetPaymentAttemptService getService,
            MarkPaymentSucceededService succeededService, MarkPaymentFailedService failedService,
            JdbcTemplate jdbcTemplate, PlatformTransactionManager transactionManager) {
        this.createService = createService;
        this.getService = getService;
        this.succeededService = succeededService;
        this.failedService = failedService;
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Test
    @Timeout(40)
    void shouldApplyExactlyOneCompetingSuccessOrFailure() throws InterruptedException, ExecutionException, TimeoutException {
        UUID id = createService.create(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, UUID.randomUUID(), new BigDecimal("34.00"), "EUR")).getId();
        PaymentAttempt before = getService.getInternal(id);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        List<Future<Outcome>> futures = new ArrayList<>();
        try {
            transactionTemplate.executeWithoutResult(status -> {
                jdbcTemplate.queryForObject("SELECT id FROM payment.payment_attempts WHERE id = ? FOR UPDATE", UUID.class, id);
                for (PaymentStatus target : List.of(PaymentStatus.SUCCEEDED, PaymentStatus.FAILED)) {
                    futures.add(executor.submit(() -> {
                        ready.countDown();
                        if (!start.await(5, TimeUnit.SECONDS)) {
                            throw new AssertionError("Payment transition start signal timed out");
                        }
                        try {
                            if (target == PaymentStatus.SUCCEEDED) {
                                succeededService.markSucceeded(id);
                            } else {
                                failedService.markFailed(id);
                            }
                            return Outcome.SUCCESS;
                        } catch (InvalidPaymentStateException exception) {
                            return Outcome.INVALID_STATE;
                        }
                    }));
                }
                awaitReady(ready);
                start.countDown();
                awaitDatabaseContention();
            });

            List<Outcome> outcomes = List.of(futures.get(0).get(10, TimeUnit.SECONDS), futures.get(1).get(10, TimeUnit.SECONDS));
            assertThat(outcomes).containsExactlyInAnyOrder(Outcome.SUCCESS, Outcome.INVALID_STATE);
            PaymentAttempt persisted = getService.getInternal(id);
            assertThat(persisted.getStatus()).isEqualTo(outcomes.getFirst() == Outcome.SUCCESS
                    ? PaymentStatus.SUCCEEDED : PaymentStatus.FAILED);
            assertThat(persisted).usingRecursiveComparison().ignoringFields("status", "updatedAt").isEqualTo(before);
            assertThat(persisted.getUpdatedAt()).isAfterOrEqualTo(before.getUpdatedAt());
            assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM payment.payment_attempts", Long.class)).isEqualTo(1);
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
            throw new AssertionError("Interrupted waiting for payment workers", exception);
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
        throw new AssertionError("Both payment transitions must contend on the PostgreSQL row lock");
    }

    private enum Outcome {
        SUCCESS,
        INVALID_STATE
    }
}
