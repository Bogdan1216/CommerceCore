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

import com.commercecore.inventory.infrastructure.persistence.InventoryItem;
import com.commercecore.inventory.infrastructure.persistence.InventoryItemRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InventoryHttpIntegrationTests {
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }


    private static final String PATH = "/api/v1/inventory-items";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final int port;
    private final InventoryItemRepository inventoryItemRepository;

    @Autowired
    InventoryHttpIntegrationTests(@LocalServerPort int port, InventoryItemRepository inventoryItemRepository) {
        this.port = port;
        this.inventoryItemRepository = inventoryItemRepository;
    }

    @BeforeEach
    void clearInventory() {
        inventoryItemRepository.deleteAllInBatch();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 12})
    void shouldInitializeExternalProductAndRetrieveItsPersistedState(int quantity) throws IOException, InterruptedException {
        UUID productId = UUID.randomUUID();

        HttpResponse<String> created = initialize(productId, quantity);

        assertThat(created.statusCode()).isEqualTo(201);
        String location = created.headers().firstValue("Location").orElseThrow();
        assertThat(location).isEqualTo(PATH + "/" + productId);
        UUID id = UUID.fromString(JsonPath.read(created.body(), "$.id"));
        assertState(created, productId, quantity, 0);
        InventoryItem persisted = inventoryItemRepository.findByProductId(productId).orElseThrow();
        assertThat(persisted.getId()).isEqualTo(id);
        assertThat(persisted.getOnHandQuantity()).isEqualTo(quantity);
        assertThat(persisted.getReservedQuantity()).isZero();
        assertThat(persisted.getCreatedAt()).isNotNull();
        assertThat(persisted.getUpdatedAt()).isNotNull();

        HttpResponse<String> retrieved = request("GET", location, null);

        assertThat(retrieved.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(retrieved.body(), "$.id")).isEqualTo(id.toString());
        assertState(retrieved, productId, quantity, 0);
    }

    @Test
    void shouldReturnAvailableQuantityFromCurrentReservedStock() throws IOException, InterruptedException {
        InventoryItem item = persistItem(10, 3);

        HttpResponse<String> response = request("GET", PATH + "/" + item.getProductId(), null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertState(response, item.getProductId(), 10, 3);
    }

    @Test
    void shouldRejectDuplicateInitializationWithoutChangingOriginal() throws IOException, InterruptedException {
        UUID productId = UUID.randomUUID();
        assertThat(initialize(productId, 10).statusCode()).isEqualTo(201);
        InventoryItem original = inventoryItemRepository.findByProductId(productId).orElseThrow();

        assertProblem(initialize(productId, 20), 409, "Inventory item already exists");

        assertUnchanged(original);
        assertThat(inventoryItemRepository.count()).isEqualTo(1);
    }

    @Test
    void shouldInitializeIndependentProducts() throws IOException, InterruptedException {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        assertThat(initialize(first, 5).statusCode()).isEqualTo(201);
        assertThat(initialize(second, 20).statusCode()).isEqualTo(201);

        InventoryItem firstItem = inventoryItemRepository.findByProductId(first).orElseThrow();
        InventoryItem secondItem = inventoryItemRepository.findByProductId(second).orElseThrow();
        assertThat(firstItem.getId()).isNotEqualTo(secondItem.getId());
        assertThat(firstItem.getOnHandQuantity()).isEqualTo(5);
        assertThat(secondItem.getOnHandQuantity()).isEqualTo(20);
    }

    @ParameterizedTest
    @MethodSource("invalidInitializationRequests")
    void shouldRejectInvalidInitializationWithoutCreatingRow(String body) throws IOException, InterruptedException {
        assertProblem(request("POST", PATH, body), 400, null);
        assertThat(inventoryItemRepository.count()).isZero();
    }

    static Stream<String> invalidInitializationRequests() {
        String product = UUID.randomUUID().toString();
        return Stream.of("{}", "{\"productId\":null,\"initialOnHandQuantity\":1}",
                "{\"productId\":\"not-a-uuid\",\"initialOnHandQuantity\":1}",
                "{\"productId\":\"" + product + "\"}",
                "{\"productId\":\"" + product + "\",\"initialOnHandQuantity\":null}",
                "{\"productId\":\"" + product + "\",\"initialOnHandQuantity\":-1}", "{");
    }

    @ParameterizedTest
    @CsvSource({"5, 15", "-5, 5", "-10, 0"})
    void shouldAdjustStockThroughHttp(int delta, int expected) throws IOException, InterruptedException {
        InventoryItem original = persistItem(10, 0);

        HttpResponse<String> response = adjust(original.getProductId(), delta);

        assertThat(response.statusCode()).isEqualTo(200);
        assertState(response, original.getProductId(), expected, 0);
        InventoryItem loaded = inventoryItemRepository.findByProductId(original.getProductId()).orElseThrow();
        assertThat(loaded.getOnHandQuantity()).isEqualTo(expected);
        assertThat(loaded.getId()).isEqualTo(original.getId());
        assertThat(loaded.getCreatedAt()).isEqualTo(original.getCreatedAt());
        assertThat(loaded.getUpdatedAt()).isAfter(original.getUpdatedAt());
    }

    @ParameterizedTest
    @CsvSource({"10, 7, -4", "5, 0, -6", "2147483647, 0, 1"})
    void shouldRejectAdjustmentConflictingWithCurrentStock(int onHand, int reserved, int delta)
            throws IOException, InterruptedException {
        InventoryItem original = persistItem(onHand, reserved);

        assertProblem(adjust(original.getProductId(), delta), 409, "Invalid stock adjustment");

        assertUnchanged(original);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"delta\":null}", "{\"delta\":0}"})
    void shouldRejectInvalidAdjustmentInput(String body) throws IOException, InterruptedException {
        InventoryItem original = persistItem(10, 2);

        assertProblem(request("POST", PATH + "/" + original.getProductId() + "/adjustments", body),
                400, "Invalid inventory input");
        assertUnchanged(original);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST"})
    void shouldReturnNotFoundForMissingInventory(String method) throws IOException, InterruptedException {
        String path = PATH + "/" + UUID.randomUUID() + (method.equals("POST") ? "/adjustments" : "");

        assertProblem(request(method, path, method.equals("POST") ? "{\"delta\":1}" : null),
                404, "Inventory item not found");
        assertThat(inventoryItemRepository.count()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST"})
    void shouldRejectMalformedProductPath(String method) throws IOException, InterruptedException {
        String path = PATH + "/not-a-uuid" + (method.equals("POST") ? "/adjustments" : "");

        assertProblem(request(method, path, method.equals("POST") ? "{\"delta\":1}" : null), 400, "Bad Request");
    }

    private InventoryItem persistItem(int onHand, int reserved) {
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        return inventoryItemRepository.saveAndFlush(new InventoryItem(UUID.randomUUID(), UUID.randomUUID(),
                onHand, reserved, timestamp, timestamp));
    }

    private void assertUnchanged(InventoryItem original) {
        assertThat(inventoryItemRepository.findById(original.getId()).orElseThrow())
                .usingRecursiveComparison().isEqualTo(original);
    }

    private void assertState(HttpResponse<String> response, UUID productId, int onHand, int reserved) {
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        assertThat(JsonPath.<String>read(response.body(), "$.productId")).isEqualTo(productId.toString());
        assertThat(JsonPath.<Integer>read(response.body(), "$.onHandQuantity")).isEqualTo(onHand);
        assertThat(JsonPath.<Integer>read(response.body(), "$.reservedQuantity")).isEqualTo(reserved);
        assertThat(JsonPath.<Integer>read(response.body(), "$.availableQuantity")).isEqualTo(onHand - reserved);
        assertThat(Instant.parse(JsonPath.read(response.body(), "$.createdAt"))).isNotNull();
        assertThat(Instant.parse(JsonPath.read(response.body(), "$.updatedAt"))).isNotNull();
        assertThat(response.body()).doesNotContain("hibernate", "hibernateLazyInitializer", "handler");
    }

    private void assertProblem(HttpResponse<String> response, int status, String title) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(JsonPath.<Integer>read(response.body(), "$.status")).isEqualTo(status);
        if (title != null) {
            assertThat(JsonPath.<String>read(response.body(), "$.title")).isEqualTo(title);
            String code = switch (title) {
                case "Inventory item not found" -> "INVENTORY_ITEM_NOT_FOUND";
                case "Inventory item already exists" -> "INVENTORY_ITEM_ALREADY_EXISTS";
                case "Invalid stock adjustment" -> "INVALID_STOCK_ADJUSTMENT";
                case "Invalid inventory input" -> "INVALID_INVENTORY_INPUT";
                case "Bad Request" -> "INVALID_REQUEST";
                default -> null;
            };
            if (code != null) {
                assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo(code);
            }
        }
        assertThat(response.body()).doesNotContain("stackTrace", "org.hibernate", "SQLException", "inventory_items");
    }

    private HttpResponse<String> initialize(UUID productId, int quantity) throws IOException, InterruptedException {
        return request("POST", PATH, "{\"productId\":\"" + productId + "\",\"initialOnHandQuantity\":" + quantity + "}");
    }

    private HttpResponse<String> adjust(UUID productId, int delta) throws IOException, InterruptedException {
        return request("POST", PATH + "/" + productId + "/adjustments", "{\"delta\":" + delta + "}");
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
