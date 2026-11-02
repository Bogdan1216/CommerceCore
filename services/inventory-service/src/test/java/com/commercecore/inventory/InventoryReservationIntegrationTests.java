package com.commercecore.inventory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;

import com.commercecore.inventory.application.CommitReservationService;
import com.commercecore.inventory.application.InvalidInventoryInputException;
import com.commercecore.inventory.application.InventoryItemNotFoundException;
import com.commercecore.inventory.application.ReleaseReservationService;
import com.commercecore.inventory.application.ReserveStockCommand;
import com.commercecore.inventory.application.ReserveStockService;
import com.commercecore.inventory.domain.InvalidReservationStateException;
import com.commercecore.inventory.domain.InvalidStockReservationException;
import com.commercecore.inventory.domain.ReservationStatus;
import com.commercecore.inventory.infrastructure.persistence.InventoryItem;
import com.commercecore.inventory.infrastructure.persistence.InventoryItemRepository;
import com.commercecore.inventory.infrastructure.persistence.InventoryReservation;
import com.commercecore.inventory.infrastructure.persistence.InventoryReservationRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InventoryReservationIntegrationTests {
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }


    private static final String PATH = "/api/v1/inventory-reservations";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final int port;
    private final InventoryItemRepository itemRepository;
    private final InventoryReservationRepository reservationRepository;
    private final ReserveStockService reserveStockService;
    private final ReleaseReservationService releaseReservationService;
    private final CommitReservationService commitReservationService;
    private final JdbcTemplate jdbcTemplate;

    @Autowired
    InventoryReservationIntegrationTests(@LocalServerPort int port, InventoryItemRepository itemRepository,
            InventoryReservationRepository reservationRepository, ReserveStockService reserveStockService,
            ReleaseReservationService releaseReservationService, CommitReservationService commitReservationService,
            JdbcTemplate jdbcTemplate) {
        this.port = port;
        this.itemRepository = itemRepository;
        this.reservationRepository = reservationRepository;
        this.reserveStockService = reserveStockService;
        this.releaseReservationService = releaseReservationService;
        this.commitReservationService = commitReservationService;
        this.jdbcTemplate = jdbcTemplate;
    }

    @BeforeEach
    void clearInventory() {
        reservationRepository.deleteAllInBatch();
        itemRepository.deleteAllInBatch();
    }

    @Test
    void shouldApplyReservationMigration() {
        assertThat(jdbcTemplate.queryForObject("SELECT to_regclass('inventory.inventory_reservations')::text", String.class))
                .isEqualTo("inventory.inventory_reservations");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM public.flyway_schema_history WHERE version = '3' AND success = true
                """, Long.class)).isEqualTo(1L);
    }

    @ParameterizedTest
    @ValueSource(ints = {4, 10})
    void shouldReservePartOrAllAvailableStock(int quantity) {
        InventoryItem item = createItem(10);

        InventoryReservation reservation = reserveStockService.reserve(new ReserveStockCommand(item.getProductId(), quantity));

        assertStock(item.getProductId(), 10, quantity);
        InventoryReservation loaded = reservationRepository.findById(reservation.getId()).orElseThrow();
        assertThat(loaded.getProductId()).isEqualTo(item.getProductId());
        assertThat(loaded.getQuantity()).isEqualTo(quantity);
        assertThat(loaded.getStatus()).isEqualTo(ReservationStatus.ACTIVE);
        assertThat(loaded.getCreatedAt()).isNotNull();
        assertThat(loaded.getUpdatedAt()).isNotNull();
    }

    @Test
    void shouldRejectInsufficientStockWithoutCreatingReservation() {
        InventoryItem original = createItem(10);
        reserveStockService.reserve(new ReserveStockCommand(original.getProductId(), 7));
        InventoryItem before = itemRepository.findById(original.getId()).orElseThrow();

        assertThatThrownBy(() -> reserveStockService.reserve(new ReserveStockCommand(original.getProductId(), 4)))
                .isInstanceOf(InvalidStockReservationException.class);

        assertThat(itemRepository.findById(original.getId()).orElseThrow()).usingRecursiveComparison().isEqualTo(before);
        assertThat(reservationRepository.count()).isEqualTo(1);
    }

    @ParameterizedTest
    @MethodSource("invalidCommands")
    void shouldRejectInvalidReservationInputWithoutChangingStock(ReserveStockCommand command) {
        InventoryItem original = createItem(10);

        assertThatThrownBy(() -> reserveStockService.reserve(command)).isInstanceOf(InvalidInventoryInputException.class);

        assertThat(itemRepository.findById(original.getId()).orElseThrow()).usingRecursiveComparison().isEqualTo(original);
        assertThat(reservationRepository.count()).isZero();
    }

    static Stream<ReserveStockCommand> invalidCommands() {
        return Stream.of(null, new ReserveStockCommand(null, 1),
                new ReserveStockCommand(UUID.randomUUID(), 0), new ReserveStockCommand(UUID.randomUUID(), -1));
    }

    @Test
    void shouldRejectReservationForMissingInventory() {
        assertThatThrownBy(() -> reserveStockService.reserve(new ReserveStockCommand(UUID.randomUUID(), 1)))
                .isInstanceOf(InventoryItemNotFoundException.class);
        assertThat(reservationRepository.count()).isZero();
    }

    @Test
    void shouldAccumulateSequentialReservationsAndKeepProductsIndependent() {
        InventoryItem first = createItem(10);
        InventoryItem other = createItem(20);
        InventoryReservation committed = reserveStockService.reserve(new ReserveStockCommand(first.getProductId(), 3));
        InventoryReservation released = reserveStockService.reserve(new ReserveStockCommand(first.getProductId(), 4));
        assertStock(first.getProductId(), 10, 7);

        commitReservationService.commit(committed.getId());

        assertStock(first.getProductId(), 7, 4);
        releaseReservationService.release(released.getId());
        assertStock(first.getProductId(), 7, 0);
        assertThat(itemRepository.findById(other.getId()).orElseThrow()).usingRecursiveComparison().isEqualTo(other);
    }

    @ParameterizedTest
    @CsvSource({"release, release", "commit, release", "commit, commit", "release, commit"})
    void shouldRejectEveryTransitionFromTerminalState(String firstAction, String rejectedAction) {
        InventoryItem item = createItem(10);
        InventoryReservation reservation = reserveStockService.reserve(new ReserveStockCommand(item.getProductId(), 4));
        finish(firstAction, reservation.getId());
        InventoryItem beforeItem = itemRepository.findById(item.getId()).orElseThrow();
        InventoryReservation beforeReservation = reservationRepository.findById(reservation.getId()).orElseThrow();

        assertThatThrownBy(() -> finish(rejectedAction, reservation.getId())).isInstanceOf(InvalidReservationStateException.class);

        assertThat(itemRepository.findById(item.getId()).orElseThrow()).usingRecursiveComparison().isEqualTo(beforeItem);
        assertThat(reservationRepository.findById(reservation.getId()).orElseThrow())
                .usingRecursiveComparison().isEqualTo(beforeReservation);
    }

    @Test
    void shouldRollbackStockWhenReservationInsertFails() {
        InventoryItem original = createItem(10);
        jdbcTemplate.execute("""
                ALTER TABLE inventory.inventory_reservations
                ADD CONSTRAINT ck_test_reject_reservation CHECK (quantity <> 4)
                """);
        try {
            assertThatThrownBy(() -> reserveStockService.reserve(new ReserveStockCommand(original.getProductId(), 4)))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(itemRepository.findById(original.getId()).orElseThrow())
                    .usingRecursiveComparison().isEqualTo(original);
            assertThat(reservationRepository.count()).isZero();
        } finally {
            jdbcTemplate.execute("ALTER TABLE inventory.inventory_reservations DROP CONSTRAINT ck_test_reject_reservation");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"release", "commit"})
    void shouldRollbackReservationTransitionWhenReservedStockIsInsufficient(String action) {
        InventoryItem item = createItem(10);
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        InventoryReservation original = reservationRepository.saveAndFlush(
                new InventoryReservation(UUID.randomUUID(), item.getProductId(), 4, timestamp, timestamp));

        assertThatThrownBy(() -> finish(action, original.getId())).isInstanceOf(InvalidStockReservationException.class);

        assertThat(itemRepository.findById(item.getId()).orElseThrow()).usingRecursiveComparison().isEqualTo(item);
        assertThat(reservationRepository.findById(original.getId()).orElseThrow())
                .usingRecursiveComparison().isEqualTo(original);
    }

    @ParameterizedTest
    @ValueSource(strings = {"release", "commit"})
    void shouldRejectNullReservationId(String action) {
        assertThatThrownBy(() -> finish(action, null)).isInstanceOf(InvalidInventoryInputException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"release", "commit"})
    void shouldExposeReservationLifecycleThroughHttp(String action) throws IOException, InterruptedException {
        InventoryItem item = createItem(10);
        HttpResponse<String> created = request("POST", PATH,
                "{\"productId\":\"" + item.getProductId() + "\",\"quantity\":4}");
        assertThat(created.statusCode()).isEqualTo(201);
        UUID id = UUID.fromString(JsonPath.read(created.body(), "$.id"));
        String location = created.headers().firstValue("Location").orElseThrow();
        assertThat(location).isEqualTo(PATH + "/" + id);
        assertThat(JsonPath.<String>read(created.body(), "$.productId")).isEqualTo(item.getProductId().toString());
        assertThat(JsonPath.<Integer>read(created.body(), "$.quantity")).isEqualTo(4);
        assertThat(JsonPath.<String>read(created.body(), "$.status")).isEqualTo("ACTIVE");
        assertThat(Instant.parse(JsonPath.read(created.body(), "$.createdAt"))).isNotNull();
        assertStock(item.getProductId(), 10, 4);

        HttpResponse<String> completed = request("POST", location + "/" + action, null);

        assertThat(completed.statusCode()).isEqualTo(200);
        String expected = action.equals("release") ? "RELEASED" : "COMMITTED";
        assertThat(JsonPath.<String>read(completed.body(), "$.status")).isEqualTo(expected);
        assertStock(item.getProductId(), action.equals("release") ? 10 : 6, 0);
        HttpResponse<String> retrieved = request("GET", location, null);
        assertThat(retrieved.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(retrieved.body(), "$.status")).isEqualTo(expected);
        assertThat(Instant.parse(JsonPath.read(retrieved.body(), "$.updatedAt"))).isNotNull();
        assertThat(retrieved.body()).doesNotContain("hibernate", "handler");
        assertProblem(request("POST", location + "/" + action, null), 409, "Invalid reservation state");
    }

    @Test
    void shouldExposeInsufficientStockAsConflict() throws IOException, InterruptedException {
        InventoryItem item = createItem(2);

        assertProblem(request("POST", PATH, "{\"productId\":\"" + item.getProductId() + "\",\"quantity\":3}"),
                409, "Invalid stock reservation");
        assertStock(item.getProductId(), 2, 0);
        assertThat(reservationRepository.count()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "null"})
    void shouldRejectInvalidHttpQuantity(String quantity) throws IOException, InterruptedException {
        InventoryItem item = createItem(10);

        assertProblem(request("POST", PATH, "{\"productId\":\"" + item.getProductId() + "\",\"quantity\":" + quantity + "}"),
                400, "Invalid inventory input");
        assertStock(item.getProductId(), 10, 0);
        assertThat(reservationRepository.count()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/release", "/commit"})
    void shouldReturnNotFoundForUnknownReservation(String suffix) throws IOException, InterruptedException {
        assertProblem(request(suffix.isEmpty() ? "GET" : "POST", PATH + "/" + UUID.randomUUID() + suffix, null),
                404, "Reservation not found");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/release", "/commit"})
    void shouldRejectMalformedReservationId(String suffix) throws IOException, InterruptedException {
        assertProblem(request(suffix.isEmpty() ? "GET" : "POST", PATH + "/not-a-uuid" + suffix, null),
                400, "Bad Request");
    }

    @ParameterizedTest
    @MethodSource("invalidDatabaseReservations")
    void shouldEnforceReservationDatabaseConstraints(UUID productId, Integer quantity, String status) {
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO inventory.inventory_reservations (id, product_id, quantity, status) VALUES (?, ?, ?, ?)
                """, UUID.randomUUID(), productId, quantity, status)).isInstanceOf(DataIntegrityViolationException.class);
    }

    static Stream<Arguments> invalidDatabaseReservations() {
        UUID productId = UUID.randomUUID();
        return Stream.of(Arguments.of(productId, 0, "ACTIVE"), Arguments.of(productId, -1, "ACTIVE"),
                Arguments.of(null, 1, "ACTIVE"), Arguments.of(productId, null, "ACTIVE"),
                Arguments.of(productId, 1, null), Arguments.of(productId, 1, "EXPIRED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"created_at", "updated_at"})
    void shouldRequireReservationTimestamps(String column) {
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO inventory.inventory_reservations (id, product_id, quantity, status, " + column
                        + ") VALUES (?, ?, 1, 'ACTIVE', NULL)", UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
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

    private InventoryReservation finish(String action, UUID id) {
        return action.equals("release") ? releaseReservationService.release(id) : commitReservationService.commit(id);
    }

    private void assertProblem(HttpResponse<String> response, int status, String title) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(JsonPath.<Integer>read(response.body(), "$.status")).isEqualTo(status);
        assertThat(JsonPath.<String>read(response.body(), "$.title")).isEqualTo(title);
        String code = switch (title) {
            case "Invalid reservation state" -> "INVALID_RESERVATION_STATE";
            case "Invalid stock reservation" -> "INVALID_STOCK_RESERVATION";
            case "Reservation not found" -> "RESERVATION_NOT_FOUND";
            case "Invalid inventory input" -> "INVALID_INVENTORY_INPUT";
            case "Bad Request" -> "INVALID_REQUEST";
            default -> null;
        };
        if (code != null) {
            assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo(code);
        }
        assertThat(response.body()).doesNotContain("stackTrace", "org.hibernate", "SQLException", "inventory_reservations");
    }

    private HttpResponse<String> request(String method, String path, String body) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder().header("Authorization", TestIdentity.bearer()).uri(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10));
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        HttpRequest request = builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
