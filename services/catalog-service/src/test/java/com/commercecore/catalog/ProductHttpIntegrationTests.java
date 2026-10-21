package com.commercecore.catalog;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;

import com.commercecore.catalog.infrastructure.persistence.Category;
import com.commercecore.catalog.infrastructure.persistence.CategoryRepository;
import com.commercecore.catalog.infrastructure.persistence.Product;
import com.commercecore.catalog.infrastructure.persistence.ProductRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
class ProductHttpIntegrationTests {

    private static final String VALID_REQUEST = """
            {"categoryId":"CATEGORY_ID","sku":" Book-SKU ","name":" Java Book ",
             "slug":" Java-Book ","description":" A description ","price":29.9000,"currency":"USD"}
            """;

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final int port;
    private final CategoryRepository categoryRepository;
    private final ProductRepository productRepository;

    @Autowired
    ProductHttpIntegrationTests(@LocalServerPort int port, CategoryRepository categoryRepository,
                                ProductRepository productRepository) {
        this.port = port;
        this.categoryRepository = categoryRepository;
        this.productRepository = productRepository;
    }

    @BeforeEach
    void clearCatalog() {
        productRepository.deleteAllInBatch();
        categoryRepository.deleteAllInBatch();
    }

    @Test
    void shouldCreateProductAndReturnPersistedState() throws IOException, InterruptedException {
        UUID categoryId = createCategory();

        HttpResponse<String> response = post(VALID_REQUEST.replace("CATEGORY_ID", categoryId.toString()));

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        assertThat(response.headers().firstValue("Location")).isEmpty();
        UUID id = UUID.fromString(JsonPath.read(response.body(), "$.id"));
        assertThat(JsonPath.<String>read(response.body(), "$.categoryId")).isEqualTo(categoryId.toString());
        assertThat(JsonPath.<String>read(response.body(), "$.sku")).isEqualTo(" Book-SKU ");
        assertThat(JsonPath.<String>read(response.body(), "$.name")).isEqualTo(" Java Book ");
        assertThat(JsonPath.<String>read(response.body(), "$.slug")).isEqualTo(" Java-Book ");
        assertThat(JsonPath.<String>read(response.body(), "$.description")).isEqualTo(" A description ");
        assertThat(JsonPath.parse(response.body()).read("$.price", BigDecimal.class))
                .isEqualByComparingTo(new BigDecimal("29.9000"));
        assertThat(JsonPath.<String>read(response.body(), "$.currency")).isEqualTo("USD");
        Instant createdAt = Instant.parse(JsonPath.read(response.body(), "$.createdAt"));
        Instant updatedAt = Instant.parse(JsonPath.read(response.body(), "$.updatedAt"));

        Product persisted = productRepository.findById(id).orElseThrow();
        assertThat(persisted.getCategory().getId()).isEqualTo(categoryId);
        assertThat(persisted.getSku()).isEqualTo(" Book-SKU ");
        assertThat(persisted.getName()).isEqualTo(" Java Book ");
        assertThat(persisted.getSlug()).isEqualTo(" Java-Book ");
        assertThat(persisted.getDescription()).isEqualTo(" A description ");
        assertThat(persisted.getPrice()).isEqualTo(new BigDecimal("29.9000"));
        assertThat(persisted.getCurrency()).isEqualTo("USD");
        assertThat(persisted.getCreatedAt()).isBetween(createdAt.minusNanos(1_000), createdAt.plusNanos(1_000));
        assertThat(persisted.getUpdatedAt()).isBetween(updatedAt.minusNanos(1_000), updatedAt.plusNanos(1_000));
    }

    @Test
    void shouldCreateProductWithNullDescriptionAndZeroPrice() throws IOException, InterruptedException {
        String body = VALID_REQUEST.replace("CATEGORY_ID", createCategory().toString())
                .replace("\" A description \"", "null").replace("29.9000", "0");

        HttpResponse<String> response = post(body);

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(JsonPath.<Object>read(response.body(), "$.description")).isNull();
        UUID id = UUID.fromString(JsonPath.read(response.body(), "$.id"));
        assertThat(productRepository.findById(id).orElseThrow().getPrice()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void shouldReturnNotFoundProblemForUnknownCategoryWithoutPersistingProduct() throws IOException, InterruptedException {
        HttpResponse<String> response = post(VALID_REQUEST.replace("CATEGORY_ID", UUID.randomUUID().toString()));

        assertProblem(response, 404, "Category not found");
        assertThat(productRepository.count()).isZero();
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void shouldReturnBadRequestProblemForInvalidProductFields(String body) throws IOException, InterruptedException {
        HttpResponse<String> response = post(body.replace("CATEGORY_ID", createCategory().toString()));

        assertProblem(response, 400, "Invalid product input");
        assertThat(productRepository.count()).isZero();
    }

    static Stream<String> invalidRequests() {
        return Stream.of(
                VALID_REQUEST.replace("\"CATEGORY_ID\"", "null"),
                VALID_REQUEST.replace(" Book-SKU ", " "),
                VALID_REQUEST.replace(" Book-SKU ", "s".repeat(65)),
                VALID_REQUEST.replace(" Java Book ", " "),
                VALID_REQUEST.replace(" Java Book ", "n".repeat(181)),
                VALID_REQUEST.replace(" Java-Book ", " "),
                VALID_REQUEST.replace(" Java-Book ", "s".repeat(201)),
                VALID_REQUEST.replace("29.9000", "null"),
                VALID_REQUEST.replace("29.9000", "-0.0001"),
                VALID_REQUEST.replace("USD", "eur"),
                VALID_REQUEST.replace("USD", "EU"),
                VALID_REQUEST.replace("USD", "EURO"),
                VALID_REQUEST.replace("USD", "E1R"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"sku", "slug"})
    void shouldReturnConflictForDuplicateProductIdentifier(String identifier) throws IOException, InterruptedException {
        String body = VALID_REQUEST.replace("CATEGORY_ID", createCategory().toString());
        HttpResponse<String> first = post(body);
        assertThat(first.statusCode()).isEqualTo(201);
        String duplicate = identifier.equals("sku")
                ? body.replace(" Java-Book ", "another-book") : body.replace(" Book-SKU ", "ANOTHER-SKU");

        HttpResponse<String> response = post(duplicate);

        assertProblem(response, 409, identifier.equals("sku") ? "Duplicate product SKU" : "Duplicate product slug");
        assertThat(productRepository.count()).isEqualTo(1);
        UUID id = UUID.fromString(JsonPath.read(first.body(), "$.id"));
        assertThat(productRepository.findBySku(" Book-SKU ").orElseThrow().getId()).isEqualTo(id);
        assertThat(productRepository.findBySlug(" Java-Book ").orElseThrow().getId()).isEqualTo(id);
    }

    @Test
    void shouldGetExistingProductById() throws IOException, InterruptedException {
        UUID categoryId = createCategory();
        UUID id = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-01-01T10:00:00Z");
        Instant updatedAt = Instant.parse("2026-01-02T11:00:00Z");
        Category category = categoryRepository.findById(categoryId).orElseThrow();
        productRepository.saveAndFlush(new Product(id, category, "BOOK-001", "Java Book", "java-book",
                "A Java guide", new BigDecimal("29.9000"), "USD", createdAt, updatedAt));

        HttpResponse<String> response = get(id.toString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        assertThat(JsonPath.<String>read(response.body(), "$.id")).isEqualTo(id.toString());
        assertThat(JsonPath.<String>read(response.body(), "$.categoryId")).isEqualTo(categoryId.toString());
        assertThat(JsonPath.<String>read(response.body(), "$.sku")).isEqualTo("BOOK-001");
        assertThat(JsonPath.<String>read(response.body(), "$.name")).isEqualTo("Java Book");
        assertThat(JsonPath.<String>read(response.body(), "$.slug")).isEqualTo("java-book");
        assertThat(JsonPath.<String>read(response.body(), "$.description")).isEqualTo("A Java guide");
        assertThat(JsonPath.parse(response.body()).read("$.price", BigDecimal.class))
                .isEqualByComparingTo(new BigDecimal("29.9000"));
        assertThat(JsonPath.<String>read(response.body(), "$.currency")).isEqualTo("USD");
        assertThat(Instant.parse(JsonPath.read(response.body(), "$.createdAt"))).isEqualTo(createdAt);
        assertThat(Instant.parse(JsonPath.read(response.body(), "$.updatedAt"))).isEqualTo(updatedAt);
    }

    @Test
    void shouldReturnNotFoundProblemForUnknownProductId() throws IOException, InterruptedException {
        HttpResponse<String> response = get(UUID.randomUUID().toString());

        assertProblem(response, 404, "Product not found");
        assertThat(JsonPath.<String>read(response.body(), "$.detail"))
                .isEqualTo("No product exists with the requested ID.");
    }

    @Test
    void shouldReturnBadRequestProblemForMalformedProductId() throws IOException, InterruptedException {
        assertProblem(get("not-a-uuid"), 400, "Bad Request");
    }

    private HttpResponse<String> get(String id) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/products/" + id))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private UUID createCategory() {
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        return categoryRepository.saveAndFlush(new Category(UUID.randomUUID(), "Books", "books", timestamp, timestamp))
                .getId();
    }

    private void assertProblem(HttpResponse<String> response, int status, String title) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(JsonPath.<Integer>read(response.body(), "$.status")).isEqualTo(status);
        assertThat(JsonPath.<String>read(response.body(), "$.title")).isEqualTo(title);
        assertThat(response.body()).doesNotContain("stackTrace", "org.hibernate", "SQLException");
    }

    private HttpResponse<String> post(String body) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/products"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
