package com.commercecore.catalog;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }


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
    void shouldRejectDeletingCategoryWithProductsWithoutChangingCatalog() throws IOException, InterruptedException {
        Product product = persistProduct("BOOK-001", "java-book");
        UUID categoryId = product.getCategory().getId();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/categories/" + categoryId))
                .header("Authorization", TestIdentity.bearer()).timeout(Duration.ofSeconds(10)).DELETE().build();

        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertProblem(response, 409, "Category in use", "CATEGORY_IN_USE");
        }

        assertThat(categoryRepository.existsById(categoryId)).isTrue();
        assertProductUnchanged(product);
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

        assertProblem(response, 404, "Category not found", "CATEGORY_NOT_FOUND");
        assertThat(productRepository.count()).isZero();
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void shouldReturnBadRequestProblemForInvalidProductFields(String body) throws IOException, InterruptedException {
        HttpResponse<String> response = post(body.replace("CATEGORY_ID", createCategory().toString()));

        assertProblem(response, 400, "Invalid product input", "INVALID_PRODUCT_INPUT");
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
                VALID_REQUEST.replace("29.9000", "1.23456"),
                VALID_REQUEST.replace("29.9000", "1000000000000000"),
                VALID_REQUEST.replace("USD", "eur"),
                VALID_REQUEST.replace("USD", "EU"),
                VALID_REQUEST.replace("USD", "EURO"),
                VALID_REQUEST.replace("USD", "E1R"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.0001", "999999999999999.9999", "1.23000"})
    void shouldPreserveExactlyRepresentablePrices(String price) throws IOException, InterruptedException {
        String body = VALID_REQUEST.replace("CATEGORY_ID", createCategory().toString())
                .replace("29.9000", price);

        HttpResponse<String> response = post(body);

        assertThat(response.statusCode()).isEqualTo(201);
        UUID id = UUID.fromString(JsonPath.read(response.body(), "$.id"));
        assertThat(productRepository.findById(id).orElseThrow().getPrice())
                .isEqualByComparingTo(new BigDecimal(price));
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

        assertProblem(response, 409, identifier.equals("sku") ? "Duplicate product SKU" : "Duplicate product slug",
                identifier.equals("sku") ? "DUPLICATE_PRODUCT_SKU" : "DUPLICATE_PRODUCT_SLUG");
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

        assertProblem(response, 404, "Product not found", "PRODUCT_NOT_FOUND");
        assertThat(JsonPath.<String>read(response.body(), "$.detail"))
                .isEqualTo("No product exists with the requested ID.");
    }

    @Test
    void shouldReturnBadRequestProblemForMalformedProductId() throws IOException, InterruptedException {
        assertProblem(get("not-a-uuid"), 400, "Bad Request", "INVALID_REQUEST");
    }

    @Test
    void shouldReturnEmptyPageForEmptyCatalog() throws IOException, InterruptedException {
        assertEmptyProductPage(getPath("/api/v1/products"));
    }

    @Test
    void shouldReturnEmptyPageForCategoryWithoutProducts() throws IOException, InterruptedException {
        assertEmptyProductPage(getPath("/api/v1/products?categoryId=" + createCategory()));
    }

    @Test
    void shouldReturnEmptyPageForUnknownCategory() throws IOException, InterruptedException {
        assertEmptyProductPage(getPath("/api/v1/products?categoryId=" + UUID.randomUUID()));
    }

    @Test
    void shouldReturnBadRequestProblemForMalformedCategoryFilter() throws IOException, InterruptedException {
        assertProblem(getPath("/api/v1/products?categoryId=not-a-uuid"), 400, "Bad Request", "INVALID_REQUEST");
    }

    @ParameterizedTest
    @ValueSource(strings = {"all", "category"})
    void shouldListProductsInServiceOrderWithResponseFields(String scope) throws IOException, InterruptedException {
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        Category books = categoryRepository.findById(createCategory()).orElseThrow();
        Category music = categoryRepository.saveAndFlush(
                new Category(UUID.randomUUID(), "Music", "music", timestamp, timestamp));
        Product guide = new Product(UUID.fromString("00000000-0000-0000-0000-000000000001"), books,
                "GUIDE-1", "Guide", "guide", "Guide description", new BigDecimal("29.9000"), "USD", timestamp, timestamp);
        Product firstBook = new Product(UUID.fromString("00000000-0000-0000-0000-000000000002"), books,
                "BOOK-1", "Book", "book-one", "First book", new BigDecimal("19.5000"), "EUR", timestamp, timestamp);
        Product secondBook = new Product(UUID.fromString("00000000-0000-0000-0000-000000000003"), books,
                "BOOK-2", "Book", "book-two", null, BigDecimal.ZERO, "RON", timestamp, timestamp);
        Product album = new Product(UUID.fromString("00000000-0000-0000-0000-000000000004"), music,
                "ALBUM-1", "Album", "album", "Album description", BigDecimal.TEN, "USD", timestamp, timestamp);
        productRepository.saveAllAndFlush(List.of(guide, secondBook, firstBook, album));
        List<Product> expected = scope.equals("all")
                ? List.of(album, firstBook, secondBook, guide) : List.of(firstBook, secondBook, guide);

        HttpResponse<String> response = getPath(scope.equals("all")
                ? "/api/v1/products" : "/api/v1/products?categoryId=" + books.getId());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        assertThat(JsonPath.<List<String>>read(response.body(), "$.items[*].id"))
                .containsExactlyElementsOf(expected.stream().map(product -> product.getId().toString()).toList());
        for (int index = 0; index < expected.size(); index++) {
            Product product = expected.get(index);
            String path = "$.items[" + index + "]";
            assertThat(JsonPath.<String>read(response.body(), path + ".categoryId"))
                    .isEqualTo(product.getCategory().getId().toString());
            assertThat(JsonPath.<String>read(response.body(), path + ".sku")).isEqualTo(product.getSku());
            assertThat(JsonPath.<String>read(response.body(), path + ".name")).isEqualTo(product.getName());
            assertThat(JsonPath.<String>read(response.body(), path + ".slug")).isEqualTo(product.getSlug());
            assertThat(JsonPath.<String>read(response.body(), path + ".description")).isEqualTo(product.getDescription());
            assertThat(JsonPath.parse(response.body()).read(path + ".price", BigDecimal.class))
                    .isEqualByComparingTo(product.getPrice());
            assertThat(JsonPath.<String>read(response.body(), path + ".currency")).isEqualTo(product.getCurrency());
            assertThat(Instant.parse(JsonPath.read(response.body(), path + ".createdAt"))).isEqualTo(timestamp);
            assertThat(Instant.parse(JsonPath.read(response.body(), path + ".updatedAt"))).isEqualTo(timestamp);
        }
    }

    @Test
    void shouldUpdateProductAndMoveItToAnotherCategory() throws IOException, InterruptedException {
        Product original = persistProduct("BOOK-001", "java-book");
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        Category destination = categoryRepository.saveAndFlush(
                new Category(UUID.randomUUID(), "Technology", "technology", timestamp, timestamp));
        String body = VALID_REQUEST.replace("CATEGORY_ID", destination.getId().toString());
        Instant before = Instant.now();

        HttpResponse<String> response = put(original.getId().toString(), body);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        assertThat(JsonPath.<String>read(response.body(), "$.id")).isEqualTo(original.getId().toString());
        assertThat(JsonPath.<String>read(response.body(), "$.categoryId")).isEqualTo(destination.getId().toString());
        assertThat(JsonPath.<String>read(response.body(), "$.sku")).isEqualTo(" Book-SKU ");
        assertThat(JsonPath.<String>read(response.body(), "$.name")).isEqualTo(" Java Book ");
        assertThat(JsonPath.<String>read(response.body(), "$.slug")).isEqualTo(" Java-Book ");
        assertThat(JsonPath.<String>read(response.body(), "$.description")).isEqualTo(" A description ");
        assertThat(JsonPath.parse(response.body()).read("$.price", BigDecimal.class))
                .isEqualByComparingTo(new BigDecimal("29.9000"));
        assertThat(JsonPath.<String>read(response.body(), "$.currency")).isEqualTo("USD");
        assertThat(Instant.parse(JsonPath.read(response.body(), "$.createdAt"))).isEqualTo(original.getCreatedAt());
        Instant updatedAt = Instant.parse(JsonPath.read(response.body(), "$.updatedAt"));
        assertThat(updatedAt).isAfter(original.getUpdatedAt()).isBetween(before, Instant.now());
        Product persisted = productRepository.findById(original.getId()).orElseThrow();
        assertThat(persisted.getCategory().getId()).isEqualTo(destination.getId());
        assertThat(persisted.getSku()).isEqualTo(" Book-SKU ");
        assertThat(persisted.getName()).isEqualTo(" Java Book ");
        assertThat(persisted.getSlug()).isEqualTo(" Java-Book ");
        assertThat(persisted.getDescription()).isEqualTo(" A description ");
        assertThat(persisted.getPrice()).isEqualTo(new BigDecimal("29.9000"));
        assertThat(persisted.getCurrency()).isEqualTo("USD");
        assertThat(persisted.getCreatedAt()).isEqualTo(original.getCreatedAt());
        assertThat(persisted.getUpdatedAt()).isBetween(updatedAt.minusNanos(1_000), updatedAt.plusNanos(1_000));
    }

    @Test
    void shouldReturnNotFoundProblemWhenUpdatingUnknownProduct() throws IOException, InterruptedException {
        String body = VALID_REQUEST.replace("CATEGORY_ID", createCategory().toString());

        assertProblem(put(UUID.randomUUID().toString(), body), 404, "Product not found", "PRODUCT_NOT_FOUND");
        assertThat(productRepository.count()).isZero();
    }

    @Test
    void shouldLeaveProductUnchangedWhenUpdatingToUnknownCategory() throws IOException, InterruptedException {
        Product original = persistProduct("BOOK-001", "java-book");
        String body = VALID_REQUEST.replace("CATEGORY_ID", UUID.randomUUID().toString());

        assertProblem(put(original.getId().toString(), body), 404, "Category not found", "CATEGORY_NOT_FOUND");
        assertProductUnchanged(original);
    }

    @Test
    void shouldReturnBadRequestProblemWhenUpdatingMalformedProductId() throws IOException, InterruptedException {
        String body = VALID_REQUEST.replace("CATEGORY_ID", createCategory().toString());

        assertProblem(put("not-a-uuid", body), 400, "Bad Request", "INVALID_REQUEST");
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void shouldRejectInvalidUpdateWithoutChangingProduct(String body) throws IOException, InterruptedException {
        Product original = persistProduct("BOOK-001", "java-book");

        HttpResponse<String> response = put(original.getId().toString(),
                body.replace("CATEGORY_ID", original.getCategory().getId().toString()));

        assertProblem(response, 400, "Invalid product input", "INVALID_PRODUCT_INPUT");
        assertProductUnchanged(original);
    }

    @Test
    void shouldKeepOwnIdentifiersAndClearDescription() throws IOException, InterruptedException {
        Product original = persistProduct(" Book-SKU ", " Java-Book ");
        String body = VALID_REQUEST.replace("CATEGORY_ID", original.getCategory().getId().toString())
                .replace("\" A description \"", "null");

        HttpResponse<String> response = put(original.getId().toString(), body);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(response.body(), "$.sku")).isEqualTo(original.getSku());
        assertThat(JsonPath.<String>read(response.body(), "$.slug")).isEqualTo(original.getSlug());
        assertThat(JsonPath.<Object>read(response.body(), "$.description")).isNull();
        Product persisted = productRepository.findById(original.getId()).orElseThrow();
        assertThat(persisted.getDescription()).isNull();
        assertThat(persisted.getName()).isEqualTo(" Java Book ");
        assertThat(productRepository.count()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"sku", "slug"})
    void shouldRejectDuplicateUpdateWithoutChangingProduct(String identifier) throws IOException, InterruptedException {
        Product original = persistProduct("BOOK-001", "java-book");
        Category category = original.getCategory();
        Instant timestamp = original.getCreatedAt();
        Product other = productRepository.saveAndFlush(new Product(UUID.randomUUID(), category,
                " Book-SKU ", "Other Book", " Java-Book ", null, BigDecimal.TEN, "EUR", timestamp, timestamp));
        String body = VALID_REQUEST.replace("CATEGORY_ID", category.getId().toString());
        body = identifier.equals("sku")
                ? body.replace(" Java-Book ", "unique-slug") : body.replace(" Book-SKU ", "UNIQUE-SKU");

        HttpResponse<String> response = put(original.getId().toString(), body);

        assertProblem(response, 409, identifier.equals("sku") ? "Duplicate product SKU" : "Duplicate product slug",
                identifier.equals("sku") ? "DUPLICATE_PRODUCT_SKU" : "DUPLICATE_PRODUCT_SLUG");
        assertProductUnchanged(original);
        assertProductUnchanged(other);
        assertThat(productRepository.count()).isEqualTo(2);
    }

    @Test
    void shouldDeleteProductAndReturnNoContentWhilePreservingCategory() throws IOException, InterruptedException {
        Product product = persistProduct("DELETE-SKU", "delete-product");

        HttpResponse<String> response = delete(product.getId().toString());

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(response.body()).isEmpty();
        assertThat(productRepository.findById(product.getId())).isEmpty();
        assertThat(categoryRepository.findById(product.getCategory().getId())).isPresent();
    }

    @Test
    void shouldReturnNotFoundProblemWhenDeletingUnknownProduct() throws IOException, InterruptedException {
        HttpResponse<String> response = delete(UUID.randomUUID().toString());

        assertProblem(response, 404, "Product not found", "PRODUCT_NOT_FOUND");
        assertThat(JsonPath.<String>read(response.body(), "$.detail"))
                .isEqualTo("No product exists with the requested ID.");
    }

    @Test
    void shouldReturnBadRequestProblemWhenDeletingMalformedProductId() throws IOException, InterruptedException {
        assertProblem(delete("not-a-uuid"), 400, "Bad Request", "INVALID_REQUEST");
    }

    @Test
    void shouldDeleteOnlyRequestedProductThroughHttp() throws IOException, InterruptedException {
        Product deleted = persistProduct("DELETE-SKU", "delete-product");
        Product retained = productRepository.saveAndFlush(new Product(UUID.randomUUID(), deleted.getCategory(),
                "RETAIN-SKU", "Retained Book", "retained-book", "Retained description", new BigDecimal("20.0000"),
                "USD", deleted.getCreatedAt(), deleted.getUpdatedAt()));

        HttpResponse<String> response = delete(deleted.getId().toString());

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(response.body()).isEmpty();
        assertThat(productRepository.findById(deleted.getId())).isEmpty();
        assertProductUnchanged(retained);
        assertThat(categoryRepository.findById(deleted.getCategory().getId())).isPresent();
    }

    private HttpResponse<String> delete(String id) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder().header("Authorization", TestIdentity.bearer())
                .uri(URI.create("http://localhost:" + port + "/api/v1/products/" + id))
                .timeout(Duration.ofSeconds(10))
                .DELETE()
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private Product persistProduct(String sku, String slug) {
        Category category = categoryRepository.findById(createCategory()).orElseThrow();
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        return productRepository.saveAndFlush(new Product(UUID.randomUUID(), category, sku, "Original Book", slug,
                "Original description", new BigDecimal("10.0000"), "EUR", timestamp, timestamp));
    }

    private void assertProductUnchanged(Product original) {
        Product persisted = productRepository.findById(original.getId()).orElseThrow();
        assertThat(persisted.getCategory().getId()).isEqualTo(original.getCategory().getId());
        assertThat(persisted).usingRecursiveComparison().ignoringFields("category")
                .withComparatorForType(BigDecimal::compareTo, BigDecimal.class).isEqualTo(original);
    }

    private HttpResponse<String> put(String id, String body) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder().header("Authorization", TestIdentity.bearer())
                .uri(URI.create("http://localhost:" + port + "/api/v1/products/" + id))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private void assertEmptyProductPage(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<List<Object>>read(response.body(), "$.items")).isEmpty();
        assertThat(JsonPath.<Integer>read(response.body(), "$.totalElements")).isZero();
        assertThat(JsonPath.<Integer>read(response.body(), "$.totalPages")).isZero();
    }

    private HttpResponse<String> get(String id) throws IOException, InterruptedException {
        return getPath("/api/v1/products/" + id);
    }

    private HttpResponse<String> getPath(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder().header("Authorization", TestIdentity.bearer())
                .uri(URI.create("http://localhost:" + port + path))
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

    private void assertProblem(HttpResponse<String> response, int status, String title, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(JsonPath.<Integer>read(response.body(), "$.status")).isEqualTo(status);
        assertThat(JsonPath.<String>read(response.body(), "$.title")).isEqualTo(title);
        assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo(code);
        assertThat(response.body()).doesNotContain("stackTrace", "org.hibernate", "SQLException");
    }

    private HttpResponse<String> post(String body) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder().header("Authorization", TestIdentity.bearer())
                .uri(URI.create("http://localhost:" + port + "/api/v1/products"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
