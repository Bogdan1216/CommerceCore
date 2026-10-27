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
import java.util.Map;
import java.util.UUID;

import com.commercecore.catalog.infrastructure.persistence.Category;
import com.commercecore.catalog.infrastructure.persistence.CategoryRepository;
import com.commercecore.catalog.infrastructure.persistence.Product;
import com.commercecore.catalog.infrastructure.persistence.ProductRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
class CatalogPaginationHttpIntegrationTests {
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }

    private static final Instant TIMESTAMP = Instant.parse("2026-01-01T00:00:00Z");
    private static final UUID CATEGORY_ID = UUID.fromString("00000000-0000-0000-0000-000000000100");
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Container @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final int port;
    private final CategoryRepository categories;
    private final ProductRepository products;

    @Autowired
    CatalogPaginationHttpIntegrationTests(@LocalServerPort int port, CategoryRepository categories,
            ProductRepository products) {
        this.port = port;
        this.categories = categories;
        this.products = products;
    }

    @BeforeEach
    void clearCatalog() {
        products.deleteAllInBatch();
        categories.deleteAllInBatch();
    }

    @ParameterizedTest
    @ValueSource(strings = {"categories", "products", "filtered-products"})
    void shouldPageInNameThenIdOrderIncludingTiesTotalsAndLastPartialPage(String scope) throws Exception {
        populate(scope);
        String path = scope.equals("filtered-products")
                ? "/api/v1/products?categoryId=" + CATEGORY_ID + "&" : "/api/v1/" + scope + "?";
        List<String> expected = (scope.equals("filtered-products") ? List.of(2, 3, 1) : List.of(4, 2, 3, 5, 1))
                .stream().map(this::id).map(UUID::toString).toList();
        int totalPages = (expected.size() + 1) / 2;
        for (int page = 0; page < totalPages; page++) {
            HttpResponse<String> response = get(path + "page=" + page + "&size=2");
            assertPage(response, page, 2, expected.size(), totalPages);
            assertThat(JsonPath.<List<String>>read(response.body(), "$.items[*].id"))
                    .containsExactlyElementsOf(expected.subList(page * 2, Math.min(page * 2 + 2, expected.size())));
        }
        HttpResponse<String> beyondLast = get(path + "page=" + totalPages + "&size=2");
        assertPage(beyondLast, totalPages, 2, expected.size(), totalPages);
        assertThat(JsonPath.<List<Object>>read(beyondLast.body(), "$.items")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"categories", "products"})
    void shouldReturnExplicitDefaultsAndAllowMaximumPageSize(String resource) throws Exception {
        populate(resource);
        for (int index = 6; index <= 21; index++) {
            if (resource.equals("categories")) {
                categories.saveAndFlush(new Category(id(index), "Category " + index, "category-" + index, TIMESTAMP, TIMESTAMP));
            } else {
                Category owner = categories.findById(CATEGORY_ID).orElseThrow();
                products.saveAndFlush(new Product(id(index), owner, "SKU-" + index, "Product " + index,
                        "product-" + index, null, BigDecimal.TEN, "EUR", TIMESTAMP, TIMESTAMP));
            }
        }
        HttpResponse<String> defaults = get("/api/v1/" + resource);
        assertPage(defaults, 0, 20, 21, 2);
        assertThat(JsonPath.<List<Object>>read(defaults.body(), "$.items")).hasSize(20);
        HttpResponse<String> maximum = get("/api/v1/" + resource + "?size=100");
        assertPage(maximum, 0, 100, 21, 1);
        assertThat(JsonPath.<List<Object>>read(maximum.body(), "$.items")).hasSize(21);
    }

    @ParameterizedTest
    @ValueSource(strings = {"categories", "products"})
    void shouldReturnAnEmptyPageWithZeroTotals(String resource) throws Exception {
        HttpResponse<String> response = get("/api/v1/" + resource);
        assertPage(response, 0, 20, 0, 0);
        assertThat(JsonPath.<List<Object>>read(response.body(), "$.items")).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"categories,page=-1", "categories,size=0", "categories,size=-1", "categories,size=101",
            "categories,page=abc", "categories,size=abc", "categories,page=2147483647&size=2",
            "products,page=-1", "products,size=0", "products,size=-1", "products,size=101",
            "products,page=abc", "products,size=abc", "products,page=2147483647&size=2"})
    void shouldRejectInvalidPaginationAsBadRequestProblem(String resource, String query) throws Exception {
        HttpResponse<String> response = get("/api/v1/" + resource + "?" + query);
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(JsonPath.<Integer>read(response.body(), "$.status")).isEqualTo(400);
        assertThat(JsonPath.<String>read(response.body(), "$.code"))
                .isEqualTo(query.contains("abc") ? "INVALID_REQUEST" : "INVALID_PAGINATION");
        assertThat(JsonPath.<String>read(response.body(), "$.detail")).isNotBlank();
        assertThat(response.body()).doesNotContain("stackTrace", "SQLException", "org.hibernate");
    }

    @ParameterizedTest
    @ValueSource(strings = {"categories", "products"})
    void shouldRemoveAllLegacyCrudRoutes(String resource) throws Exception {
        for (String method : List.of("GET", "POST", "PUT", "DELETE")) {
            String path = "/api/" + resource + (method.equals("PUT") || method.equals("DELETE") ? "/" + id(1) : "");
            assertThat(request(method, path).statusCode()).as("legacy %s %s", method, path).isEqualTo(403);
        }
        assertThat(get("/api/" + resource + "/" + id(1)).statusCode()).isEqualTo(403);
    }

    private void populate(String scope) {
        List<String> names = List.of("Zulu", "Book", "Book", "Album", "Camera");
        if (scope.equals("categories")) {
            for (int index = 0; index < names.size(); index++) {
                categories.saveAndFlush(new Category(id(index + 1), names.get(index), "category-" + index, TIMESTAMP, TIMESTAMP));
            }
            return;
        }
        Category selected = categories.saveAndFlush(new Category(CATEGORY_ID, "Selected", "selected", TIMESTAMP, TIMESTAMP));
        Category other = categories.saveAndFlush(new Category(id(101), "Other", "other", TIMESTAMP, TIMESTAMP));
        for (int index = 0; index < names.size(); index++) {
            products.saveAndFlush(new Product(id(index + 1), index < 3 ? selected : other,
                    "SKU-" + index, names.get(index), "product-" + index, null, BigDecimal.TEN, "EUR", TIMESTAMP, TIMESTAMP));
        }
    }

    private UUID id(int number) {
        return new UUID(0, number);
    }

    private void assertPage(HttpResponse<String> response, int page, int size, int total, int pages) {
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<Map<String, Object>>read(response.body(), "$").keySet())
                .containsExactlyInAnyOrder("items", "page", "size", "totalElements", "totalPages");
        assertThat(JsonPath.<Integer>read(response.body(), "$.page")).isEqualTo(page);
        assertThat(JsonPath.<Integer>read(response.body(), "$.size")).isEqualTo(size);
        assertThat(JsonPath.<Integer>read(response.body(), "$.totalElements")).isEqualTo(total);
        assertThat(JsonPath.<Integer>read(response.body(), "$.totalPages")).isEqualTo(pages);
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return request("GET", path);
    }

    private HttpResponse<String> request(String method, String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Authorization", TestIdentity.bearer())
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                .method(method, method.equals("GET") || method.equals("DELETE") ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString("{}")).build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
