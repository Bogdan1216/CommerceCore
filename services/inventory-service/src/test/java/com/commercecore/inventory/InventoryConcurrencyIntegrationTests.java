package com.commercecore.inventory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.IntStream;

import com.commercecore.inventory.application.AdjustStockCommand;
import com.commercecore.inventory.application.AdjustStockService;
import com.commercecore.inventory.application.CommitReservationService;
import com.commercecore.inventory.application.ReleaseReservationService;
import com.commercecore.inventory.application.ReserveStockCommand;
import com.commercecore.inventory.application.ReserveStockService;
import com.commercecore.inventory.domain.InvalidReservationStateException;
import com.commercecore.inventory.domain.InvalidStockAdjustmentException;
import com.commercecore.inventory.domain.InvalidStockReservationException;
import com.commercecore.inventory.domain.ReservationStatus;
import com.commercecore.inventory.infrastructure.persistence.InventoryItem;
import com.commercecore.inventory.infrastructure.persistence.InventoryItemRepository;
import com.commercecore.inventory.infrastructure.persistence.InventoryReservation;
import com.commercecore.inventory.infrastructure.persistence.InventoryReservationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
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
@Timeout(90)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.datasource.hikari.maximum-pool-size=25",
        "spring.datasource.hikari.connection-timeout=10000",
        "spring.datasource.hikari.connection-init-sql=SET statement_timeout TO '30s'"})
class InventoryConcurrencyIntegrationTests {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final InventoryItemRepository itemRepository;
    private final InventoryReservationRepository reservationRepository;
    private final ReserveStockService reserveStockService;
    private final AdjustStockService adjustStockService;
    private final ReleaseReservationService releaseReservationService;
    private final CommitReservationService commitReservationService;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    InventoryConcurrencyIntegrationTests(InventoryItemRepository itemRepository,
            InventoryReservationRepository reservationRepository, ReserveStockService reserveStockService,
            AdjustStockService adjustStockService, ReleaseReservationService releaseReservationService,
            CommitReservationService commitReservationService, JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager) {
        this.itemRepository = itemRepository;
        this.reservationRepository = reservationRepository;
        this.reserveStockService = reserveStockService;
        this.adjustStockService = adjustStockService;
        this.releaseReservationService = releaseReservationService;
        this.commitReservationService = commitReservationService;
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @BeforeEach
    void clearInventory() {
        reservationRepository.deleteAllInBatch();
        itemRepository.deleteAllInBatch();
    }

    @ParameterizedTest
    @CsvSource({"2, 7, 1, 7", "20, 1, 10, 10"})
    void shouldPreventOversellingUnderCompetingReservations(int requests, int quantity, int successes, int reserved)
            throws InterruptedException, ExecutionException, TimeoutException {
        InventoryItem item = createItem(10);
        List<Callable<Outcome>> operations = IntStream.range(0, requests)
                .mapToObj(index -> (Callable<Outcome>) () -> reserve(item.getProductId(), quantity)).toList();

        List<Outcome> outcomes = runCompetingTransactions(() -> holdItem(item.getId()), operations);

        assertThat(outcomes).filteredOn(outcome -> outcome == Outcome.SUCCEEDED).hasSize(successes);
        assertThat(outcomes).filteredOn(outcome -> outcome == Outcome.INSUFFICIENT_STOCK).hasSize(requests - successes);
        assertStock(item.getProductId(), 10, reserved);
        assertThat(reservationRepository.findAll()).hasSize(successes)
                .allSatisfy(reservation -> {
                    assertThat(reservation.getProductId()).isEqualTo(item.getProductId());
                    assertThat(reservation.getQuantity()).isEqualTo(quantity);
                    assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.ACTIVE);
                });
    }

    @ParameterizedTest
    @CsvSource({"commit, commit", "release, release", "commit, release"})
    void shouldApplyOnlyOneCompetingTerminalTransition(String firstAction, String secondAction)
            throws InterruptedException, ExecutionException, TimeoutException {
        InventoryItem item = createItem(10);
        InventoryReservation target = reserveStockService.reserve(new ReserveStockCommand(item.getProductId(), 4));
        InventoryReservation untouched = reserveStockService.reserve(new ReserveStockCommand(item.getProductId(), 4));
        InventoryReservation untouchedBefore = reservationRepository.findById(untouched.getId()).orElseThrow();

        List<Outcome> outcomes = runCompetingTransactions(() -> holdReservation(target.getId()), List.of(
                () -> finish(firstAction, target.getId()), () -> finish(secondAction, target.getId())));

        assertThat(outcomes).containsExactlyInAnyOrder(Outcome.SUCCEEDED, Outcome.INVALID_STATE);
        InventoryReservation completed = reservationRepository.findById(target.getId()).orElseThrow();
        assertThat(completed.getStatus()).isIn(ReservationStatus.COMMITTED, ReservationStatus.RELEASED);
        assertStock(item.getProductId(), completed.getStatus() == ReservationStatus.COMMITTED ? 6 : 10, 4);
        assertThat(reservationRepository.findById(untouched.getId()).orElseThrow())
                .usingRecursiveComparison().isEqualTo(untouchedBefore);
        assertThat(reservationRepository.count()).isEqualTo(2);
    }

    @Test
    void shouldSerializeAdjustmentAgainstReservation()
            throws InterruptedException, ExecutionException, TimeoutException {
        InventoryItem item = createItem(10);

        List<Outcome> outcomes = runCompetingTransactions(() -> holdItem(item.getId()), List.of(
                () -> adjust(item.getProductId(), -5), () -> reserve(item.getProductId(), 7)));

        if (outcomes.get(0) == Outcome.SUCCEEDED) {
            assertThat(outcomes.get(1)).isEqualTo(Outcome.INSUFFICIENT_STOCK);
            assertStock(item.getProductId(), 5, 0);
            assertThat(reservationRepository.count()).isZero();
        } else {
            assertThat(outcomes).containsExactly(Outcome.INVALID_ADJUSTMENT, Outcome.SUCCEEDED);
            assertStock(item.getProductId(), 10, 7);
            assertThat(reservationRepository.findAll()).singleElement().satisfies(reservation -> {
                assertThat(reservation.getQuantity()).isEqualTo(7);
                assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.ACTIVE);
            });
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"release", "commit"})
    void shouldNotLoseAdjustmentRacingWithReservationCompletion(String action)
            throws InterruptedException, ExecutionException, TimeoutException {
        InventoryItem item = createItem(10);
        InventoryReservation reservation = reserveStockService.reserve(new ReserveStockCommand(item.getProductId(), 4));

        List<Outcome> outcomes = runCompetingTransactions(() -> holdItem(item.getId()), List.of(
                () -> adjust(item.getProductId(), 5), () -> finish(action, reservation.getId())));

        assertThat(outcomes).containsOnly(Outcome.SUCCEEDED).hasSize(2);
        assertStock(item.getProductId(), action.equals("release") ? 15 : 11, 0);
        assertThat(reservationRepository.findById(reservation.getId()).orElseThrow().getStatus())
                .isEqualTo(action.equals("release") ? ReservationStatus.RELEASED : ReservationStatus.COMMITTED);
        assertThat(reservationRepository.count()).isEqualTo(1);
    }

    @Test
    void shouldKeepCompetingOperationsOnDifferentProductsIndependent()
            throws InterruptedException, ExecutionException, TimeoutException {
        InventoryItem first = createItem(10);
        InventoryItem second = createItem(20);

        List<Outcome> outcomes = runCompetingTransactions(() -> {
            holdItem(first.getId());
            holdItem(second.getId());
        }, List.of(() -> reserve(first.getProductId(), 7), () -> reserve(second.getProductId(), 12)));

        assertThat(outcomes).containsOnly(Outcome.SUCCEEDED).hasSize(2);
        assertStock(first.getProductId(), 10, 7);
        assertStock(second.getProductId(), 20, 12);
        assertThat(reservationRepository.findAll()).hasSize(2)
                .extracting(InventoryReservation::getProductId)
                .containsExactlyInAnyOrder(first.getProductId(), second.getProductId());
    }

    private List<Outcome> runCompetingTransactions(Runnable holdRows, List<Callable<Outcome>> operations)
            throws InterruptedException, ExecutionException, TimeoutException {
        ExecutorService executor = Executors.newFixedThreadPool(operations.size());
        CountDownLatch ready = new CountDownLatch(operations.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Outcome>> futures = new ArrayList<>();
        try {
            transactionTemplate.executeWithoutResult(status -> {
                holdRows.run();
                for (Callable<Outcome> operation : operations) {
                    futures.add(executor.submit(() -> {
                        ready.countDown();
                        if (!start.await(10, TimeUnit.SECONDS)) {
                            throw new AssertionError("Worker start signal timed out");
                        }
                        return operation.call();
                    }));
                }
                awaitWorkers(ready);
                start.countDown();
                awaitBlockedTransactions(operations.size());
            });
            List<Outcome> outcomes = new ArrayList<>();
            for (Future<Outcome> future : futures) {
                outcomes.add(future.get(30, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(35, TimeUnit.SECONDS)).as("Worker executor terminated").isTrue();
        }
    }

    private void awaitWorkers(CountDownLatch ready) {
        try {
            assertThat(ready.await(10, TimeUnit.SECONDS)).as("All competing workers are ready").isTrue();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while waiting for workers", exception);
        }
    }

    private void awaitBlockedTransactions(int expected) {
        // Hold the rows until PostgreSQL confirms every worker is contending, rather than relying on scheduling.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        long blocked = 0;
        while (System.nanoTime() < deadline) {
            jdbcTemplate.execute("SELECT pg_stat_clear_snapshot()");
            blocked = jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM pg_stat_activity
                    WHERE datname = current_database() AND wait_event_type = 'Lock'
                    """, Long.class);
            if (blocked == expected) {
                return;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
        throw new AssertionError("Expected " + expected + " competing PostgreSQL transactions; observed " + blocked);
    }

    private void holdItem(UUID id) {
        jdbcTemplate.queryForObject("SELECT id FROM inventory.inventory_items WHERE id = ? FOR UPDATE", UUID.class, id);
    }

    private void holdReservation(UUID id) {
        jdbcTemplate.queryForObject("SELECT id FROM inventory.inventory_reservations WHERE id = ? FOR UPDATE", UUID.class, id);
    }

    private Outcome reserve(UUID productId, int quantity) {
        try {
            reserveStockService.reserve(new ReserveStockCommand(productId, quantity));
            return Outcome.SUCCEEDED;
        } catch (InvalidStockReservationException exception) {
            return Outcome.INSUFFICIENT_STOCK;
        }
    }

    private Outcome finish(String action, UUID reservationId) {
        try {
            if (action.equals("commit")) {
                commitReservationService.commit(reservationId);
            } else {
                releaseReservationService.release(reservationId);
            }
            return Outcome.SUCCEEDED;
        } catch (InvalidReservationStateException exception) {
            return Outcome.INVALID_STATE;
        }
    }

    private Outcome adjust(UUID productId, int delta) {
        try {
            adjustStockService.adjust(new AdjustStockCommand(productId, delta));
            return Outcome.SUCCEEDED;
        } catch (InvalidStockAdjustmentException exception) {
            return Outcome.INVALID_ADJUSTMENT;
        }
    }

    private InventoryItem createItem(int onHand) {
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        return itemRepository.saveAndFlush(new InventoryItem(UUID.randomUUID(), UUID.randomUUID(), onHand, 0,
                timestamp, timestamp));
    }

    private void assertStock(UUID productId, int onHand, int reserved) {
        InventoryItem item = itemRepository.findByProductId(productId).orElseThrow();
        assertThat(item.getOnHandQuantity()).isEqualTo(onHand);
        assertThat(item.getReservedQuantity()).isEqualTo(reserved);
        assertThat(item.getOnHandQuantity() - item.getReservedQuantity()).isGreaterThanOrEqualTo(0);
    }

    private enum Outcome {
        SUCCEEDED,
        INSUFFICIENT_STOCK,
        INVALID_STATE,
        INVALID_ADJUSTMENT
    }
}
