package com.commercecore.catalog;

import java.io.IOException;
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
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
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
class CategoryHttpIntegrationTests {
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }


    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final int port;
    private final CategoryRepository categoryRepository;

    @Autowired
    CategoryHttpIntegrationTests(@LocalServerPort int port, CategoryRepository categoryRepository) {
        this.port = port;
        this.categoryRepository = categoryRepository;
    }

    @BeforeEach
    void clearCategories() {
        categoryRepository.deleteAllInBatch();
    }

    @Test
    void shouldCreateCategoryAndReturnPersistedState() throws IOException, InterruptedException {
        HttpResponse<String> response = post("""
                {"name":" Laptops ","slug":" Laptops-Unchanged "}
                """);

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(response.headers().firstValue("Location")).isEmpty();
        UUID id = UUID.fromString(JsonPath.read(response.body(), "$.id"));
        assertThat(JsonPath.<String>read(response.body(), "$.name")).isEqualTo(" Laptops ");
        assertThat(JsonPath.<String>read(response.body(), "$.slug")).isEqualTo(" Laptops-Unchanged ");
        Instant createdAt = Instant.parse(JsonPath.read(response.body(), "$.createdAt"));
        Instant updatedAt = Instant.parse(JsonPath.read(response.body(), "$.updatedAt"));

        Category persisted = categoryRepository.findById(id).orElseThrow();
        assertThat(persisted.getName()).isEqualTo(" Laptops ");
        assertThat(persisted.getSlug()).isEqualTo(" Laptops-Unchanged ");
        // PostgreSQL stores timestamp values at microsecond precision.
        assertThat(persisted.getCreatedAt()).isBetween(createdAt.minusNanos(1_000), createdAt.plusNanos(1_000));
        assertThat(persisted.getUpdatedAt()).isBetween(updatedAt.minusNanos(1_000), updatedAt.plusNanos(1_000));
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void shouldReturnBadRequestProblemForInvalidFields(String body) throws IOException, InterruptedException {
        long countBefore = categoryRepository.count();

        HttpResponse<String> response = post(body);

        assertProblem(response, 400, "Invalid category input", "INVALID_CATEGORY_INPUT");
        assertThat(categoryRepository.count()).isEqualTo(countBefore);
    }

    static Stream<String> invalidRequests() {
        return Stream.of(
                "{\"name\":\" \",\"slug\":\"laptops\"}",
                "{\"name\":\"Laptops\",\"slug\":\" \"}",
                "{\"name\":\"" + "n".repeat(121) + "\",\"slug\":\"laptops\"}",
                "{\"name\":\"Laptops\",\"slug\":\"" + "s".repeat(141) + "\"}");
    }

    @Test
    void shouldReturnConflictWithoutCreatingDuplicateRow() throws IOException, InterruptedException {
        String body = "{\"name\":\"Books\",\"slug\":\"duplicate-http-books\"}";
        assertThat(post(body).statusCode()).isEqualTo(201);
        long countBefore = categoryRepository.count();

        HttpResponse<String> duplicate = post(body);

        assertProblem(duplicate, 409, "Duplicate category slug", "DUPLICATE_CATEGORY_SLUG");
        assertThat(categoryRepository.count()).isEqualTo(countBefore);
    }

    @Test
    void shouldGetExistingCategoryById() throws IOException, InterruptedException {
        UUID id = UUID.randomUUID();
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        categoryRepository.saveAndFlush(new Category(id, "Cameras", "Cameras-Unchanged", timestamp, timestamp));

        HttpResponse<String> response = get("/api/v1/categories/" + id);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(response.body(), "$.id")).isEqualTo(id.toString());
        assertThat(JsonPath.<String>read(response.body(), "$.name")).isEqualTo("Cameras");
        assertThat(JsonPath.<String>read(response.body(), "$.slug")).isEqualTo("Cameras-Unchanged");
        assertThat(Instant.parse(JsonPath.read(response.body(), "$.createdAt"))).isEqualTo(timestamp);
        assertThat(Instant.parse(JsonPath.read(response.body(), "$.updatedAt"))).isEqualTo(timestamp);
    }

    @Test
    void shouldReturnNotFoundProblemForUnknownCategoryId() throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/v1/categories/" + UUID.randomUUID());

        assertProblem(response, 404, "Category not found", "CATEGORY_NOT_FOUND");
        assertThat(JsonPath.<String>read(response.body(), "$.detail"))
                .isEqualTo("No category exists with the requested ID.");
    }

    @Test
    void shouldReturnBadRequestProblemForMalformedCategoryId() throws IOException, InterruptedException {
        assertProblem(get("/api/v1/categories/not-a-uuid"), 400, "Bad Request", "INVALID_REQUEST");
    }

    @Test
    void shouldReturnEmptyPageWhenCatalogIsEmpty() throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/v1/categories");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<List<Object>>read(response.body(), "$.items")).isEmpty();
    }

    @Test
    void shouldListAllCategoriesInServiceOrderWithResponseFields() throws IOException, InterruptedException {
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        UUID cameraId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID firstBookId = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID secondBookId = UUID.fromString("00000000-0000-0000-0000-000000000003");
        categoryRepository.saveAllAndFlush(List.of(
                new Category(cameraId, "Cameras", "cameras", timestamp, timestamp),
                new Category(secondBookId, "Books", "books-second", timestamp, timestamp),
                new Category(firstBookId, "Books", "books-first", timestamp, timestamp)));

        HttpResponse<String> response = get("/api/v1/categories");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        assertThat(JsonPath.<List<String>>read(response.body(), "$.items[*].id"))
                .containsExactly(firstBookId.toString(), secondBookId.toString(), cameraId.toString());
        assertThat(JsonPath.<List<String>>read(response.body(), "$.items[*].name"))
                .containsExactly("Books", "Books", "Cameras");
        assertThat(JsonPath.<List<String>>read(response.body(), "$.items[*].slug"))
                .containsExactly("books-first", "books-second", "cameras");
        assertThat(JsonPath.<List<String>>read(response.body(), "$.items[*].createdAt"))
                .containsExactly(timestamp.toString(), timestamp.toString(), timestamp.toString());
        assertThat(JsonPath.<List<String>>read(response.body(), "$.items[*].updatedAt"))
                .containsExactly(timestamp.toString(), timestamp.toString(), timestamp.toString());
    }

    @Test
    void shouldUpdateCategoryAndReturnPersistedState() throws IOException, InterruptedException {
        UUID id = UUID.randomUUID();
        Instant originalTimestamp = Instant.parse("2026-01-01T10:00:00Z");
        categoryRepository.saveAndFlush(new Category(id, "Laptops", "laptops", originalTimestamp, originalTimestamp));
        Instant before = Instant.now();

        HttpResponse<String> response = put(id.toString(), """
                {"name":" Gaming Laptops ","slug":" Gaming-Laptops "}
                """);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        assertThat(JsonPath.<String>read(response.body(), "$.id")).isEqualTo(id.toString());
        assertThat(JsonPath.<String>read(response.body(), "$.name")).isEqualTo(" Gaming Laptops ");
        assertThat(JsonPath.<String>read(response.body(), "$.slug")).isEqualTo(" Gaming-Laptops ");
        assertThat(Instant.parse(JsonPath.read(response.body(), "$.createdAt"))).isEqualTo(originalTimestamp);
        Instant updatedAt = Instant.parse(JsonPath.read(response.body(), "$.updatedAt"));
        assertThat(updatedAt).isBetween(before, Instant.now()).isAfter(originalTimestamp);

        Category persisted = categoryRepository.findById(id).orElseThrow();
        assertThat(persisted.getName()).isEqualTo(" Gaming Laptops ");
        assertThat(persisted.getSlug()).isEqualTo(" Gaming-Laptops ");
        assertThat(persisted.getCreatedAt()).isEqualTo(originalTimestamp);
        assertThat(persisted.getUpdatedAt()).isBetween(updatedAt.minusNanos(1_000), updatedAt.plusNanos(1_000));
    }

    @Test
    void shouldReturnNotFoundProblemWhenUpdatingUnknownCategory() throws IOException, InterruptedException {
        HttpResponse<String> response = put(UUID.randomUUID().toString(), """
                {"name":"Books","slug":"books"}
                """);

        assertProblem(response, 404, "Category not found", "CATEGORY_NOT_FOUND");
        assertThat(JsonPath.<String>read(response.body(), "$.detail"))
                .isEqualTo("No category exists with the requested ID.");
    }

    @Test
    void shouldReturnBadRequestProblemWhenUpdatingMalformedCategoryId() throws IOException, InterruptedException {
        assertProblem(put("not-a-uuid", "{\"name\":\"Books\",\"slug\":\"books\"}"), 400, "Bad Request", "INVALID_REQUEST");
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void shouldReturnBadRequestProblemForInvalidUpdateFields(String body) throws IOException, InterruptedException {
        UUID id = UUID.randomUUID();
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        categoryRepository.saveAndFlush(new Category(id, "Laptops", "laptops", timestamp, timestamp));

        assertProblem(put(id.toString(), body), 400, "Invalid category input", "INVALID_CATEGORY_INPUT");

        Category persisted = categoryRepository.findById(id).orElseThrow();
        assertThat(persisted.getName()).isEqualTo("Laptops");
        assertThat(persisted.getSlug()).isEqualTo("laptops");
    }

    @Test
    void shouldReturnConflictForUpdateWithoutChangingOriginalCategory() throws IOException, InterruptedException {
        UUID id = UUID.randomUUID();
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        categoryRepository.saveAllAndFlush(List.of(
                new Category(id, "Books", "books", timestamp, timestamp),
                new Category(UUID.randomUUID(), "Music", "music", timestamp, timestamp)));

        HttpResponse<String> response = put(id.toString(), "{\"name\":\"Changed\",\"slug\":\"music\"}");

        assertProblem(response, 409, "Duplicate category slug", "DUPLICATE_CATEGORY_SLUG");
        Category persisted = categoryRepository.findById(id).orElseThrow();
        assertThat(persisted.getName()).isEqualTo("Books");
        assertThat(persisted.getSlug()).isEqualTo("books");
        assertThat(persisted.getUpdatedAt()).isEqualTo(timestamp);
    }

    @Test
    void shouldUpdateCategoryKeepingItsCurrentSlug() throws IOException, InterruptedException {
        UUID id = UUID.randomUUID();
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        categoryRepository.saveAndFlush(new Category(id, "Books", "books", timestamp, timestamp));

        HttpResponse<String> response = put(id.toString(), "{\"name\":\"New Books\",\"slug\":\"books\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(response.body(), "$.name")).isEqualTo("New Books");
        assertThat(JsonPath.<String>read(response.body(), "$.slug")).isEqualTo("books");
        assertThat(categoryRepository.findById(id).orElseThrow().getName()).isEqualTo("New Books");
    }

    @Test
    void shouldDeleteCategoryAndReturnNoContent() throws IOException, InterruptedException {
        UUID id = UUID.randomUUID();
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        categoryRepository.saveAndFlush(new Category(id, "Books", "books", timestamp, timestamp));

        HttpResponse<String> response = delete(id.toString());

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(response.body()).isEmpty();
        assertThat(categoryRepository.findById(id)).isEmpty();
    }

    @Test
    void shouldReturnNotFoundProblemWhenDeletingUnknownCategory() throws IOException, InterruptedException {
        HttpResponse<String> response = delete(UUID.randomUUID().toString());

        assertProblem(response, 404, "Category not found", "CATEGORY_NOT_FOUND");
        assertThat(JsonPath.<String>read(response.body(), "$.detail"))
                .isEqualTo("No category exists with the requested ID.");
    }

    @Test
    void shouldReturnBadRequestProblemWhenDeletingMalformedCategoryId() throws IOException, InterruptedException {
        assertProblem(delete("not-a-uuid"), 400, "Bad Request", "INVALID_REQUEST");
    }

    @Test
    void shouldDeleteOnlyRequestedCategoryThroughHttp() throws IOException, InterruptedException {
        UUID deletedId = UUID.randomUUID();
        UUID retainedId = UUID.randomUUID();
        Instant timestamp = Instant.parse("2026-01-01T10:00:00Z");
        categoryRepository.saveAllAndFlush(List.of(
                new Category(deletedId, "Books", "books", timestamp, timestamp),
                new Category(retainedId, "Music", "music", timestamp, timestamp)));

        HttpResponse<String> response = delete(deletedId.toString());

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(categoryRepository.findById(deletedId)).isEmpty();
        Category retained = categoryRepository.findById(retainedId).orElseThrow();
        assertThat(retained.getName()).isEqualTo("Music");
        assertThat(retained.getSlug()).isEqualTo("music");
    }

    private HttpResponse<String> delete(String id) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder().header("Authorization", TestIdentity.bearer())
                .uri(URI.create("http://localhost:" + port + "/api/v1/categories/" + id))
                .timeout(Duration.ofSeconds(10))
                .DELETE()
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private HttpResponse<String> put(String id, String body) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder().header("Authorization", TestIdentity.bearer())
                .uri(URI.create("http://localhost:" + port + "/api/v1/categories/" + id))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder().header("Authorization", TestIdentity.bearer())
                .uri(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private void assertProblem(HttpResponse<String> response, int status, String title, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow())
                .startsWith("application/problem+json");
        assertThat(JsonPath.<Integer>read(response.body(), "$.status")).isEqualTo(status);
        assertThat(JsonPath.<String>read(response.body(), "$.title")).isEqualTo(title);
        assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo(code);
        assertThat(response.body()).doesNotContain("stackTrace", "org.hibernate", "SQLException");
    }

    private HttpResponse<String> post(String body) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder().header("Authorization", TestIdentity.bearer())
                .uri(URI.create("http://localhost:" + port + "/api/v1/categories"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
