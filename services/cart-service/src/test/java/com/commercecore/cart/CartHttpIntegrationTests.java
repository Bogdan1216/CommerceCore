package com.commercecore.cart;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import com.commercecore.cart.application.AddCartItemCommand;
import com.commercecore.cart.application.AddCartItemService;
import com.commercecore.cart.application.CreateCartService;
import com.commercecore.cart.application.GetCartService;
import com.commercecore.cart.infrastructure.persistence.Cart;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CartHttpIntegrationTests {
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }


    private static final String PATH = "/api/v1/carts";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final int port;
    private final JdbcTemplate jdbcTemplate;
    private final CreateCartService createCartService;
    private final GetCartService getCartService;
    private final AddCartItemService addCartItemService;

    @Autowired
    CartHttpIntegrationTests(@LocalServerPort int port, JdbcTemplate jdbcTemplate,
            CreateCartService createCartService, GetCartService getCartService, AddCartItemService addCartItemService) {
        this.port = port;
        this.jdbcTemplate = jdbcTemplate;
        this.createCartService = createCartService;
        this.getCartService = getCartService;
        this.addCartItemService = addCartItemService;
    }

    @BeforeEach
    void clearCarts() {
        jdbcTemplate.update("DELETE FROM cart.carts");
    }

    @Test
    void shouldCreateEmptyCartWithUsableLocationAndExplicitResponseContract() throws IOException, InterruptedException {
        HttpResponse<String> created = request("POST", PATH, null);

        assertThat(created.statusCode()).isEqualTo(201);
        UUID id = UUID.fromString(JsonPath.read(created.body(), "$.id"));
        String location = created.headers().firstValue("Location").orElseThrow();
        assertThat(location).isEqualTo(PATH + "/" + id);
        assertCartContract(created, id);
        assertThat(JsonPath.<List<?>>read(created.body(), "$.items")).isEmpty();

        HttpResponse<String> loaded = request("GET", location, null);

        assertThat(loaded.statusCode()).isEqualTo(200);
        assertCartContract(loaded, id);
        assertThat(JsonPath.<List<?>>read(loaded.body(), "$.items")).isEmpty();
        assertThat(getCartService.getInternal(id).getItems()).isEmpty();
    }

    @Test
    void shouldAddIncrementReplaceAndRemoveItemsThroughHttp() throws IOException, InterruptedException {
        UUID cartId = createCartService.create(TestIdentity.CUSTOMER).getId();
        UUID firstProduct = UUID.randomUUID();
        UUID secondProduct = UUID.randomUUID();
        String itemPath = PATH + "/" + cartId + "/items";
        Instant createdAt = getCartService.getInternal(cartId).getCreatedAt();

        HttpResponse<String> added = request("POST", itemPath, addBody(firstProduct, 2));

        assertThat(added.statusCode()).isEqualTo(200);
        assertCartContract(added, cartId);
        assertThat(JsonPath.<Integer>read(added.body(), "$.items[0].quantity")).isEqualTo(2);
        HttpResponse<String> increased = request("POST", itemPath, addBody(firstProduct, 3));
        assertThat(increased.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<List<?>>read(increased.body(), "$.items")).hasSize(1);
        assertThat(JsonPath.<Integer>read(increased.body(), "$.items[0].quantity")).isEqualTo(5);
        assertThat(request("POST", itemPath, addBody(secondProduct, 4)).statusCode()).isEqualTo(200);

        HttpResponse<String> updated = request("PUT", itemPath + "/" + firstProduct, "{\"quantity\":7}");

        assertThat(updated.statusCode()).isEqualTo(200);
        assertCartContract(updated, cartId);
        assertThat(getCartService.getInternal(cartId).getItems().stream()
                .filter(item -> item.getProductId().equals(firstProduct)).findFirst().orElseThrow().getQuantity()).isEqualTo(7);
        assertThat(Instant.parse(JsonPath.read(updated.body(), "$.createdAt"))).isEqualTo(createdAt);

        HttpResponse<String> deleted = request("DELETE", itemPath + "/" + firstProduct, null);

        assertThat(deleted.statusCode()).isEqualTo(204);
        assertThat(deleted.body()).isEmpty();
        Cart loaded = getCartService.getInternal(cartId);
        assertThat(loaded.getItems()).singleElement().satisfies(item -> {
            assertThat(item.getProductId()).isEqualTo(secondProduct);
            assertThat(item.getQuantity()).isEqualTo(4);
        });
        HttpResponse<String> response = request("GET", PATH + "/" + cartId, null);
        assertThat(response.statusCode()).isEqualTo(200);
        assertCartContract(response, cartId);
        assertThat(JsonPath.<String>read(response.body(), "$.items[0].productId")).isEqualTo(secondProduct.toString());
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM cart.cart_items", Long.class)).isEqualTo(1);
    }

    @Test
    void shouldPreserveStableItemOrderingInHttpResponse() throws IOException, InterruptedException {
        UUID cartId = createCartService.create(TestIdentity.CUSTOMER).getId();
        UUID firstProduct = UUID.randomUUID();
        UUID secondProduct = UUID.randomUUID();
        addCartItemService.add(new AddCartItemCommand(cartId, secondProduct, 3), TestIdentity.CUSTOMER);
        addCartItemService.add(new AddCartItemCommand(cartId, firstProduct, 2), TestIdentity.CUSTOMER);
        jdbcTemplate.update("UPDATE cart.cart_items SET created_at = '2026-01-01T00:00:00Z' WHERE cart_id = ?", cartId);
        List<String> expectedProducts = jdbcTemplate.queryForList("""
                SELECT product_id::text FROM cart.cart_items WHERE cart_id = ? ORDER BY created_at, id
                """, String.class, cartId);

        HttpResponse<String> response = request("GET", PATH + "/" + cartId, null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertCartContract(response, cartId);
        assertThat(JsonPath.<List<String>>read(response.body(), "$.items[*].productId"))
                .containsExactlyElementsOf(expectedProducts);
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void shouldRejectInvalidHttpInputWithoutChangingPersistedState(String method, String body)
            throws IOException, InterruptedException {
        UUID cartId = createCartService.create(TestIdentity.CUSTOMER).getId();
        UUID productId = UUID.randomUUID();
        addCartItemService.add(new AddCartItemCommand(cartId, productId, 2), TestIdentity.CUSTOMER);
        Cart before = getCartService.getInternal(cartId);
        String path = PATH + "/" + cartId + "/items" + (method.equals("PUT") ? "/" + productId : "");

        assertProblem(request(method, path, body), 400, "Invalid cart input", "INVALID_CART_INPUT");

        Cart loaded = getCartService.getInternal(cartId);
        assertThat(loaded.getUpdatedAt()).isEqualTo(before.getUpdatedAt());
        assertThat(loaded.getItems()).singleElement().satisfies(item -> assertThat(item.getQuantity()).isEqualTo(2));
    }

    static Stream<Arguments> invalidRequests() {
        String product = "\"productId\":\"00000000-0000-0000-0000-000000000001\"";
        return Stream.of(
                Arguments.of("POST", "{}"),
                Arguments.of("POST", "{\"quantity\":1}"),
                Arguments.of("POST", "{\"productId\":null,\"quantity\":1}"),
                Arguments.of("POST", "{" + product + "}"),
                Arguments.of("POST", "{" + product + ",\"quantity\":null}"),
                Arguments.of("POST", "{" + product + ",\"quantity\":0}"),
                Arguments.of("POST", "{" + product + ",\"quantity\":-1}"),
                Arguments.of("PUT", "{}"),
                Arguments.of("PUT", "{\"quantity\":null}"),
                Arguments.of("PUT", "{\"quantity\":0}"),
                Arguments.of("PUT", "{\"quantity\":-1}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST", "PUT", "DELETE"})
    void shouldReturnProblemDetailForMissingCart(String method) throws IOException, InterruptedException {
        String path = PATH + "/" + UUID.randomUUID();
        if (!method.equals("GET")) {
            path += "/items" + (method.equals("POST") ? "" : "/" + UUID.randomUUID());
        }
        String body = method.equals("POST") ? addBody(UUID.randomUUID(), 1)
                : method.equals("PUT") ? "{\"quantity\":1}" : null;

        assertProblem(request(method, path, body), 404, "Cart not found", "CART_NOT_FOUND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PUT", "DELETE"})
    void shouldReturnProblemDetailForMissingCartItem(String method) throws IOException, InterruptedException {
        UUID cartId = createCartService.create(TestIdentity.CUSTOMER).getId();
        String path = PATH + "/" + cartId + "/items/" + UUID.randomUUID();

        assertProblem(request(method, path, method.equals("PUT") ? "{\"quantity\":1}" : null),
                404, "Cart item not found", "CART_ITEM_NOT_FOUND");
        assertThat(getCartService.getInternal(cartId).getItems()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST", "PUT", "DELETE"})
    void shouldReturnBadRequestForMalformedUuid(String method) throws IOException, InterruptedException {
        String path = PATH + "/not-a-uuid";
        if (!method.equals("GET")) {
            path += "/items" + (method.equals("POST") ? "" : "/not-a-uuid");
        }
        String body = method.equals("POST") ? addBody(UUID.randomUUID(), 1)
                : method.equals("PUT") ? "{\"quantity\":1}" : null;

        assertProblem(request(method, path, body), 400, "Bad Request", "INVALID_REQUEST");
    }

    @Test
    void shouldRejectQuantityOverflowWithProblemDetailAndPreserveTheItem() throws IOException, InterruptedException {
        UUID cartId = createCartService.create(TestIdentity.CUSTOMER).getId();
        UUID productId = UUID.randomUUID();
        addCartItemService.add(new AddCartItemCommand(cartId, productId, Integer.MAX_VALUE), TestIdentity.CUSTOMER);

        assertProblem(request("POST", PATH + "/" + cartId + "/items", addBody(productId, 1)),
                400, "Invalid cart quantity", "INVALID_CART_QUANTITY");

        assertThat(getCartService.getInternal(cartId).getItems()).singleElement().satisfies(item -> {
            assertThat(item.getQuantity()).isEqualTo(Integer.MAX_VALUE);
            assertThat(item.getProductId()).isEqualTo(productId);
        });
    }

    @Test
    void shouldRejectMalformedJsonWithoutExposingImplementationDetails() throws IOException, InterruptedException {
        UUID cartId = createCartService.create(TestIdentity.CUSTOMER).getId();

        assertProblem(request("POST", PATH + "/" + cartId + "/items", "{"), 400, "Bad Request", "INVALID_REQUEST");
    }

    private void assertCartContract(HttpResponse<String> response, UUID cartId) {
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        Map<String, Object> cart = JsonPath.read(response.body(), "$");
        assertThat(cart.keySet()).containsExactlyInAnyOrder("id", "items", "createdAt", "updatedAt");
        assertThat(cart.get("id")).isEqualTo(cartId.toString());
        assertThat(Instant.parse((String) cart.get("createdAt"))).isNotNull();
        assertThat(Instant.parse((String) cart.get("updatedAt"))).isNotNull();
        List<Map<String, Object>> items = JsonPath.read(response.body(), "$.items");
        assertThat(items).allSatisfy(item -> {
            assertThat(item.keySet()).containsExactlyInAnyOrder("productId", "quantity", "revision");
            assertThat(UUID.fromString((String) item.get("revision"))).isNotNull();
            assertThat(UUID.fromString((String) item.get("productId"))).isNotNull();
            assertThat((Integer) item.get("quantity")).isPositive();
        });
    }

    private void assertProblem(HttpResponse<String> response, int status, String title, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(JsonPath.<Integer>read(response.body(), "$.status")).isEqualTo(status);
        assertThat(JsonPath.<String>read(response.body(), "$.title")).isEqualTo(title);
        assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo(code);
        assertThat(JsonPath.<String>read(response.body(), "$.detail")).isNotBlank();
        assertThat(response.body()).doesNotContain("stackTrace", "org.hibernate", "SQLException", "cart_items", "Exception");
    }

    private String addBody(UUID productId, int quantity) {
        return "{\"productId\":\"" + productId + "\",\"quantity\":" + quantity + "}";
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
