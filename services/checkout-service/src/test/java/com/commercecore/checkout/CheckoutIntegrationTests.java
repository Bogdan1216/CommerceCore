package com.commercecore.checkout;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.commercecore.checkout.application.CheckoutUnavailableException;
import com.commercecore.checkout.application.InitiateCheckoutService;
import com.commercecore.checkout.application.InsufficientStockException;
import com.commercecore.checkout.domain.CheckoutLine;
import com.commercecore.checkout.domain.CheckoutSession;
import com.commercecore.checkout.domain.CheckoutStatus;
import com.commercecore.checkout.infrastructure.http.CartClient;
import com.commercecore.checkout.infrastructure.http.CatalogClient;
import com.commercecore.checkout.infrastructure.http.InventoryClient;
import com.commercecore.checkout.infrastructure.http.OrderClient;
import com.commercecore.checkout.infrastructure.http.PaymentClient;
import com.commercecore.checkout.infrastructure.persistence.CheckoutStore;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Testcontainers
@Timeout(90)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CheckoutIntegrationTests {
    @org.springframework.test.context.DynamicPropertySource
    static void identityProperties(org.springframework.test.context.DynamicPropertyRegistry registry) {
        TestIdentity.configure(registry);
    }

    private static final UUID CART = UUID.fromString("00000000-0000-0000-0000-000000000010");
    private static final UUID FIRST = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID SECOND = UUID.fromString("80000000-0000-0000-0000-000000000002");
    private static final UUID FIRST_REVISION = UUID.randomUUID();
    private static final UUID SECOND_REVISION = UUID.randomUUID();

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @MockitoBean private CartClient carts;
    @MockitoBean private CatalogClient catalog;
    @MockitoBean private InventoryClient inventory;
    @MockitoBean private OrderClient orders;
    @MockitoBean private PaymentClient payments;

    private final int port;
    private final JdbcTemplate jdbc;
    private final CheckoutStore store;
    private final InitiateCheckoutService service;
    private final TransactionTemplate transactions;
    private final List<CheckoutLine> reservations = new CopyOnWriteArrayList<>();

    @Autowired
    CheckoutIntegrationTests(@LocalServerPort int port, JdbcTemplate jdbc, CheckoutStore store,
            InitiateCheckoutService service, PlatformTransactionManager transactionManager) {
        this.port = port;
        this.jdbc = jdbc;
        this.store = store;
        this.service = service;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @BeforeEach
    void setup() {
        jdbc.update("DELETE FROM checkout.checkout_lines");
        jdbc.update("DELETE FROM checkout.checkout_sessions");
        reservations.clear();
        when(carts.get(org.mockito.ArgumentMatchers.eq(CART), org.mockito.ArgumentMatchers.anyString())).thenAnswer(invocation -> {
            outsideTransaction();
            return new CartClient.Cart(CART, List.of(new CartClient.Item(SECOND, 3, SECOND_REVISION), new CartClient.Item(FIRST, 2, FIRST_REVISION)));
        });
        when(catalog.get(FIRST)).thenReturn(new CatalogClient.Product(FIRST, "Authoritative first",
                new BigDecimal("1.2345"), "RON"));
        when(catalog.get(SECOND)).thenReturn(new CatalogClient.Product(SECOND, "Authoritative second",
                new BigDecimal("2.0000"), "RON"));
        doAnswer(invocation -> {
            outsideTransaction();
            CheckoutLine line = invocation.getArgument(0);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout.checkout_lines WHERE reservation_id = ?",
                    Long.class, line.reservationId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM checkout.checkout_sessions
                    WHERE order_id IS NOT NULL AND payment_attempt_id IS NOT NULL AND amount IS NOT NULL
                    """, Long.class)).isEqualTo(1);
            reservations.add(line);
            return null;
        }).when(inventory).reserve(any());
        doAnswer(invocation -> { outsideTransaction(); return null; }).when(orders).ensure(any());
        when(payments.initialize(any())).thenAnswer(invocation -> payment(invocation.getArgument(0)));
    }

    @Test
    void shouldCreateFromDurableAuthoritativePlanAndReplayWithoutNewEffects() throws Exception {
        HttpResponse<String> first = post("checkout-1", "{\"cartId\":\"" + CART + "\"}");
        assertThat(first.statusCode()).isEqualTo(201);
        UUID id = UUID.fromString(JsonPath.read(first.body(), "$.checkoutId"));
        CheckoutSession plan = store.get(id);
        assertThat(plan.status()).isEqualTo(CheckoutStatus.PAYMENT_PENDING);
        assertThat(plan.amount()).isEqualByComparingTo("8.4690");
        assertThat(plan.currency()).isEqualTo("RON");
        assertThat(plan.lines()).extracting(CheckoutLine::productId).containsExactly(FIRST, SECOND);
        assertThat(plan.lines()).extracting(CheckoutLine::quantity).containsExactly(2, 3);
        assertThat(plan.lines()).extracting(CheckoutLine::cartItemRevision).containsExactly(FIRST_REVISION, SECOND_REVISION);
        assertThat(plan.lines()).extracting(CheckoutLine::productName)
                .containsExactly("Authoritative first", "Authoritative second");
        assertThat(reservations).containsExactlyElementsOf(plan.lines());
        assertThat(JsonPath.<String>read(first.body(), "$.orderId")).isEqualTo(plan.orderId().toString());
        assertThat(JsonPath.<String>read(first.body(), "$.paymentAttemptId")).isEqualTo(plan.paymentAttemptId().toString());
        assertThat(JsonPath.<String>read(first.body(), "$.stripePaymentIntentId")).isEqualTo("pi_checkoutTest");
        assertThat(JsonPath.<String>read(first.body(), "$.clientSecret")).isEqualTo("test-only-client-token");
        assertThat(first.headers().firstValue("Location")).contains("/api/v1/checkouts/" + id);

        HttpResponse<String> replay = post("checkout-1", "{\"cartId\":\"" + CART + "\"}");
        assertThat(replay.statusCode()).isEqualTo(200);
        assertThat(replay.body()).isEqualTo(first.body());
        verify(carts, times(1)).get(org.mockito.ArgumentMatchers.eq(CART), org.mockito.ArgumentMatchers.anyString());
        verify(inventory, times(2)).reserve(any());
        verify(orders, times(1)).ensure(any());
        verify(payments, times(2)).initialize(any());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout.checkout_sessions", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForList("""
                SELECT column_name FROM information_schema.columns WHERE table_schema = 'checkout'
                """, String.class)).doesNotContain("client_secret", "payload");

        HttpResponse<String> status = request("GET", "/api/v1/checkouts/" + id, null, null);
        assertThat(status.statusCode()).isEqualTo(200);
        assertThat(status.body()).doesNotContain("clientSecret", "test-only-client-token");
        assertThat(JsonPath.<Boolean>read(status.body(), "$.restartAllowed")).isFalse();
        verify(payments, times(2)).initialize(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "invalid key", "too-long"})
    void shouldRejectInvalidIdempotencyKeys(String key) throws Exception {
        String value = key.equals("too-long") ? "x".repeat(129) : key;
        HttpResponse<String> response = post(value, "{\"cartId\":\"" + CART + "\"}");
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo("INVALID_CHECKOUT_INPUT");
        verify(carts, never()).get(any(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void shouldRejectMissingKeyAndMalformedCartAndUnknownPricingFields() throws Exception {
        assertThat(post(null, "{\"cartId\":\"" + CART + "\"}").statusCode()).isEqualTo(400);
        assertThat(post("bad-cart", "{\"cartId\":\"not-a-uuid\"}").statusCode()).isEqualTo(400);
        assertThat(post("null-cart", "{\"cartId\":null}").statusCode()).isEqualTo(400);
        assertThat(post("injected-price", "{\"cartId\":\"" + CART + "\",\"amount\":1,\"currency\":\"USD\"}")
                .statusCode()).isEqualTo(400);
        verify(carts, never()).get(any(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void shouldRejectEmptyCartBeforePlanningSideEffects() throws Exception {
        when(carts.get(org.mockito.ArgumentMatchers.eq(CART), org.mockito.ArgumentMatchers.anyString())).thenReturn(new CartClient.Cart(CART, List.of()));
        HttpResponse<String> rejected = post("empty", "{\"cartId\":\"" + CART + "\"}");
        assertThat(rejected.statusCode()).isEqualTo(409);
        UUID id = UUID.fromString(JsonPath.read(rejected.body(), "$.checkoutId"));
        CheckoutSession failed = store.get(id);
        assertThat(failed.status()).isEqualTo(CheckoutStatus.FAILED);
        assertThat(failed.orderId()).isNull();
        assertThat(failed.paymentAttemptId()).isNull();
        assertThat(JsonPath.<Boolean>read(request("GET", "/api/v1/checkouts/" + id, null, null).body(), "$.restartAllowed")).isTrue();
        assertNoDistributedEffects();
    }

    @Test
    void shouldRejectMixedCurrenciesBeforeReservation() throws Exception {
        when(catalog.get(SECOND)).thenReturn(new CatalogClient.Product(SECOND, "Other", BigDecimal.ONE, "EUR"));
        assertThat(post("mixed", "{\"cartId\":\"" + CART + "\"}").statusCode()).isEqualTo(409);
        assertNoDistributedEffects();
    }

    @Test
    void shouldRejectUnrepresentableTotalsWithoutRounding() throws Exception {
        when(catalog.get(FIRST)).thenReturn(new CatalogClient.Product(FIRST, "Expensive",
                new BigDecimal("999999999999999.9999"), "RON"));
        assertThat(post("overflow", "{\"cartId\":\"" + CART + "\"}").statusCode()).isEqualTo(409);
        assertNoDistributedEffects();
    }

    @Test
    void shouldRejectKeyReuseForAnotherCart() throws Exception {
        service.initiate("same-key", CART, TestIdentity.CUSTOMER, TestIdentity.token(TestIdentity.CUSTOMER, "USER"));
        HttpResponse<String> response = post("same-key", "{\"cartId\":\"" + UUID.randomUUID() + "\"}");
        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo("CHECKOUT_CONFLICT");
        assertThat(response.body()).doesNotContain("checkoutId");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout.checkout_sessions", Long.class)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"inventory", "order", "payment"})
    void shouldResumeAmbiguousFailuresWithTheSameRemoteIdentities(String failedBoundary) throws Exception {
        AtomicBoolean failOnce = new AtomicBoolean(true);
        if (failedBoundary.equals("inventory")) {
            doAnswer(invocation -> {
                outsideTransaction();
                reservations.add(invocation.getArgument(0));
                if (failOnce.getAndSet(false)) throw new CheckoutUnavailableException("Inventory response lost");
                return null;
            }).when(inventory).reserve(any());
        } else if (failedBoundary.equals("order")) {
            doAnswer(invocation -> {
                outsideTransaction();
                if (failOnce.getAndSet(false)) throw new CheckoutUnavailableException("Order response lost");
                return null;
            }).when(orders).ensure(any());
        } else {
            doAnswer(invocation -> {
                outsideTransaction();
                if (failOnce.getAndSet(false)) throw new CheckoutUnavailableException("Payment response lost");
                return payment(invocation.getArgument(0));
            }).when(payments).initialize(any());
        }
        assertThat(post("retry", "{\"cartId\":\"" + CART + "\"}").statusCode()).isEqualTo(503);
        UUID id = jdbc.queryForObject("SELECT id FROM checkout.checkout_sessions", UUID.class);
        CheckoutSession before = store.get(id);
        assertThat(post("retry", "{\"cartId\":\"" + CART + "\"}").statusCode())
                .isEqualTo(failedBoundary.equals("payment") ? 200 : 201);
        CheckoutSession after = store.get(id);
        assertThat(after.lines()).isEqualTo(before.lines());
        assertThat(after.orderId()).isEqualTo(before.orderId());
        assertThat(after.paymentAttemptId()).isEqualTo(before.paymentAttemptId());
        assertThat(after.status()).isEqualTo(CheckoutStatus.PAYMENT_PENDING);
        verify(carts, times(1)).get(org.mockito.ArgumentMatchers.eq(CART), org.mockito.ArgumentMatchers.anyString());
        if (!failedBoundary.equals("inventory")) verify(inventory, times(2)).reserve(any());
        verify(inventory, never()).release(any());
    }

    @Test
    void shouldCompensateAllIdentitiesAndNeverCreateOrderOrPaymentAfterStockRejection() throws Exception {
        doAnswer(invocation -> {
            CheckoutLine line = invocation.getArgument(0);
            if (line.productId().equals(SECOND)) throw new InsufficientStockException("Insufficient stock");
            reservations.add(line);
            return null;
        }).when(inventory).reserve(any());
        HttpResponse<String> rejected = post("stock", "{\"cartId\":\"" + CART + "\"}");
        assertThat(rejected.statusCode()).isEqualTo(409);
        CheckoutSession session = store.get(jdbc.queryForObject("SELECT id FROM checkout.checkout_sessions", UUID.class));
        assertThat(session.status()).isEqualTo(CheckoutStatus.FAILED);
        assertThat(JsonPath.<String>read(rejected.body(), "$.checkoutId")).isEqualTo(session.id().toString());
        HttpResponse<String> failed = request("GET", "/api/v1/checkouts/" + session.id(), null, null);
        assertThat(JsonPath.<Boolean>read(failed.body(), "$.restartAllowed")).isTrue();
        for (CheckoutLine line : session.lines()) verify(inventory).release(line.reservationId());
        verify(orders, never()).ensure(any());
        verify(payments, never()).initialize(any());
        assertThat(post("stock", "{\"cartId\":\"" + CART + "\"}").statusCode()).isEqualTo(409);
    }

    @Test
    void shouldRetainCompensationRequiredWhenAnyReleaseFails() throws Exception {
        doThrow(new InsufficientStockException("Stock rejected")).when(inventory).reserve(any());
        doThrow(new CheckoutUnavailableException("Release unavailable")).when(inventory).release(any());
        HttpResponse<String> response = post("compensation", "{\"cartId\":\"" + CART + "\"}");
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
        assertThat(jdbc.queryForObject("SELECT status FROM checkout.checkout_sessions", String.class))
                .isEqualTo("COMPENSATION_REQUIRED");
        verify(inventory, times(2)).release(any());
        assertThat(post("compensation", "{\"cartId\":\"" + CART + "\"}").statusCode()).isEqualTo(503);
        verify(orders, never()).ensure(any());
        verify(payments, never()).initialize(any());
    }

    @Test
    void shouldRejectOuterTransactionBeforeAnyRemoteCall() {
        assertThatThrownBy(() -> transactions.execute(status -> service.initiate("outer", CART, TestIdentity.CUSTOMER, TestIdentity.token(TestIdentity.CUSTOMER, "USER"))))
                .isInstanceOf(IllegalTransactionStateException.class);
        verify(carts, never()).get(any(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void shouldPersistOnlyOnePlanForConcurrentIdenticalRequests() throws Exception {
        CountDownLatch planners = new CountDownLatch(2);
        doAnswer(invocation -> {
            outsideTransaction();
            planners.countDown();
            assertThat(planners.await(10, TimeUnit.SECONDS)).isTrue();
            return new CartClient.Cart(CART, List.of(new CartClient.Item(SECOND, 3, null), new CartClient.Item(FIRST, 2, null)));
        }).when(carts).get(org.mockito.ArgumentMatchers.eq(CART), org.mockito.ArgumentMatchers.anyString());
        CompletableFuture<HttpResponse<String>> first = CompletableFuture.supplyAsync(() -> uncheckedPost("concurrent"));
        CompletableFuture<HttpResponse<String>> second = CompletableFuture.supplyAsync(() -> uncheckedPost("concurrent"));
        HttpResponse<String> one = first.get(30, TimeUnit.SECONDS);
        HttpResponse<String> two = second.get(30, TimeUnit.SECONDS);
        assertThat(one.statusCode()).isIn(200, 201);
        assertThat(two.statusCode()).isIn(200, 201);
        assertThat(JsonPath.<String>read(one.body(), "$.checkoutId"))
                .isEqualTo(JsonPath.read(two.body(), "$.checkoutId"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout.checkout_sessions", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM checkout.checkout_lines", Long.class)).isEqualTo(2);
        assertThat(reservations.stream().map(CheckoutLine::reservationId).distinct()).hasSize(2);
    }

    @Test
    void shouldReturnProblemDetailsForUnknownOrMalformedCheckoutIdentity() throws Exception {
        HttpResponse<String> missing = request("GET", "/api/v1/checkouts/" + UUID.randomUUID(), null, null);
        assertThat(missing.statusCode()).isEqualTo(404);
        assertThat(missing.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
        assertThat(request("GET", "/api/v1/checkouts/not-a-uuid", null, null).statusCode()).isEqualTo(400);
        verify(payments, never()).initialize(any());
    }

    private HttpResponse<String> uncheckedPost(String key) {
        try {
            return post(key, "{\"cartId\":\"" + CART + "\"}");
        } catch (java.io.IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    private PaymentClient.Result payment(CheckoutSession session) {
        outsideTransaction();
        assertThat(store.get(session.id()).status().progress())
                .isGreaterThanOrEqualTo(CheckoutStatus.PAYMENT_PENDING.progress());
        return new PaymentClient.Result(session.paymentAttemptId(), "pi_checkoutTest", "test-only-client-token",
                session.amount(), session.currency(), "PENDING");
    }

    private void outsideTransaction() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    private void assertNoDistributedEffects() {
        verify(inventory, never()).reserve(any());
        verify(orders, never()).ensure(any());
        verify(payments, never()).initialize(any());
    }

    private HttpResponse<String> post(String key, String body) throws java.io.IOException, InterruptedException {
        return request("POST", "/api/v1/checkouts", key, body);
    }

    private HttpResponse<String> request(String method, String path, String key, String body)
            throws java.io.IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Authorization", TestIdentity.bearer())
                .timeout(Duration.ofSeconds(25)).header("Content-Type", "application/json");
        if (key != null) builder.header("Idempotency-Key", key);
        builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
