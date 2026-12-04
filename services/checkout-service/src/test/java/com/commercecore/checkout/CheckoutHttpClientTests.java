package com.commercecore.checkout;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.commercecore.checkout.application.CheckoutConflictException;
import com.commercecore.checkout.application.CheckoutUnavailableException;
import com.commercecore.checkout.application.InsufficientStockException;
import com.commercecore.checkout.application.FulfillmentIntegrityException;
import com.commercecore.checkout.domain.CheckoutLine;
import com.commercecore.checkout.domain.CheckoutSession;
import com.commercecore.checkout.domain.CheckoutStatus;
import com.commercecore.checkout.infrastructure.http.CartClient;
import com.commercecore.checkout.infrastructure.http.CatalogClient;
import com.commercecore.checkout.infrastructure.http.InventoryClient;
import com.commercecore.checkout.infrastructure.http.OrderClient;
import com.commercecore.checkout.infrastructure.http.PaymentClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class CheckoutHttpClientTests {
    private final UUID cart = UUID.randomUUID();
    private final UUID product = UUID.randomUUID();
    private final UUID revision = UUID.randomUUID();

    @Test
    void shouldReadTheExistingCartContract() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        CartClient client = new CartClient(builder, "http://cart");
        String token = TestIdentity.token(TestIdentity.CUSTOMER, "USER");
        server.expect(requestTo("http://cart/api/v1/carts/" + cart)).andExpect(method(HttpMethod.GET))
                .andExpect(request -> assertThat(("Bearer " + token).equals(
                        request.getHeaders().getFirst("Authorization"))).isTrue())
                .andRespond(withSuccess("{\"id\":\"" + cart + "\",\"items\":[{\"productId\":\"" + product
                        + "\",\"quantity\":3,\"revision\":\"" + revision
                        + "\"}],\"createdAt\":\"2026-01-01T00:00:00Z\"}", MediaType.APPLICATION_JSON));
        assertThat(client.get(cart, token).items()).containsExactly(new CartClient.Item(product, 3, revision));
        server.verify();
    }

    @Test
    void shouldReadCatalogPriceWithoutFloatingPointConversion() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        CatalogClient client = new CatalogClient(builder, "http://catalog");
        server.expect(requestTo("http://catalog/api/v1/products/" + product))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist("Authorization"))
                .andRespond(withSuccess("{\"id\":\"" + product
                        + "\",\"name\":\"Catalog name\",\"price\":123456789012345.1234,\"currency\":\"RON\",\"sku\":\"SKU-1\"}",
                        MediaType.APPLICATION_JSON));
        assertThat(client.get(product).price()).isEqualByComparingTo("123456789012345.1234");
        server.verify();
    }

    @Test
    void shouldSendCallerKnownReservationAndIdempotentRelease() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        InventoryClient client = new InventoryClient(builder, "http://inventory");
        CheckoutLine line = line();
        server.expect(requestTo("http://inventory/internal/v1/inventory-reservations/" + line.reservationId()))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().json("{\"productId\":\"" + product + "\",\"quantity\":3}"))
                .andRespond(withSuccess("{\"id\":\"" + line.reservationId() + "\",\"productId\":\""
                        + product + "\",\"quantity\":3,\"status\":\"ACTIVE\",\"createdAt\":\"2026-01-01T00:00:00Z\"}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://inventory/internal/v1/inventory-reservations/" + line.reservationId() + "/release"))
                .andExpect(method(HttpMethod.PUT)).andRespond(withStatus(HttpStatus.NO_CONTENT));
        client.reserve(line);
        client.release(line.reservationId());
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(ints = {409, 500})
    void shouldDistinguishStockRejectionFromInfrastructureFailure(int status) {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        InventoryClient client = new InventoryClient(builder, "http://inventory");
        CheckoutLine line = line();
        server.expect(requestTo("http://inventory/internal/v1/inventory-reservations/" + line.reservationId()))
                .andRespond(withStatus(HttpStatus.valueOf(status)).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"title\":\"Stock wording changed\",\"code\":\"INVALID_STOCK_RESERVATION\",\"status\":" + status + "}"));
        assertThatThrownBy(() -> client.reserve(line)).isInstanceOf(status == 409
                ? InsufficientStockException.class : CheckoutUnavailableException.class);
        server.verify();
    }

    @Test
    void shouldNotTreatAnIdentityConflictAsInsufficientStock() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        InventoryClient client = new InventoryClient(builder, "http://inventory");
        CheckoutLine line = line();
        server.expect(requestTo("http://inventory/internal/v1/inventory-reservations/" + line.reservationId()))
                .andRespond(withStatus(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"title\":\"Invalid stock reservation\",\"code\":\"RESERVATION_IDENTITY_CONFLICT\",\"status\":409}"));
        assertThatThrownBy(() -> client.reserve(line)).isInstanceOf(CheckoutUnavailableException.class);
        server.verify();
    }

    @Test
    void shouldSendOnlyAuthoritativeSnapshotsToInternalOrderContract() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OrderClient client = new OrderClient(builder, "http://order");
        CheckoutSession session = session();
        server.expect(requestTo("http://order/internal/v1/orders/" + session.orderId()))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().json("""
                        {"customerId":"%s","checkoutId":"%s","currency":"RON","items":[
                          {"productId":"%s","productName":"Catalog name","unitPrice":1.2345,"quantity":3}]}
                        """.formatted(session.customerId(), session.id(), product), JsonCompareMode.STRICT))
                .andRespond(withSuccess("{\"orderId\":\"" + session.orderId() + "\"}", MediaType.APPLICATION_JSON));
        client.ensure(session);
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "FAILED", "SUCCEEDED"})
    void shouldInitializeTheSamePaymentIdentityAndRedactClientSecretFromDiagnostics(String status) {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        PaymentClient client = new PaymentClient(builder, "http://payment");
        CheckoutSession session = session();
        server.expect(requestTo("http://payment/internal/v1/payment-attempts/" + session.paymentAttemptId() + "/stripe-intent"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().json("""
                        {"customerId":"%s","checkoutId":"%s","orderId":"%s","amount":3.7035,"currency":"RON"}
                        """.formatted(session.customerId(), session.id(), session.orderId())))
                .andRespond(withSuccess("""
                        {"paymentAttemptId":"%s","stripePaymentIntentId":"pi_httpTest","clientSecret":"test-only-token",
                          "amount":3.7035,"currency":"RON","status":"%s"}
                        """.formatted(session.paymentAttemptId(), status), MediaType.APPLICATION_JSON));
        PaymentClient.Result result = client.initialize(session);
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.clientSecret()).isEqualTo("test-only-token");
        assertThat(result.toString()).doesNotContain("test-only-token");
        server.verify();
    }

    @Test
    void shouldRejectMissingCartAsBusinessFailure() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        CartClient client = new CartClient(builder, "http://cart");
        server.expect(requestTo("http://cart/api/v1/carts/" + cart)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> client.get(cart, TestIdentity.token(TestIdentity.CUSTOMER, "USER"))).isInstanceOf(CheckoutConflictException.class);
        server.verify();
    }

    private CheckoutLine line() {
        return new CheckoutLine(UUID.randomUUID(), product, "Catalog name", new BigDecimal("1.2345"), 3, UUID.randomUUID(), revision);
    }

    @ParameterizedTest
    @ValueSource(strings = {"identity", "amount", "currency"})
    void shouldRejectDeclinedPaymentResponsesWhoseIdentityOrMoneyDiffersFromThePlan(String mismatch) {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        PaymentClient client = new PaymentClient(builder, "http://payment");
        CheckoutSession session = session();
        String response = """
                {"paymentAttemptId":"%s","stripePaymentIntentId":"pi_httpTest","clientSecret":"test-only-token",
                  "amount":%s,"currency":"%s","status":"FAILED"}
                """.formatted(mismatch.equals("identity") ? UUID.randomUUID() : session.paymentAttemptId(),
                        mismatch.equals("amount") ? "3.7036" : "3.7035", mismatch.equals("currency") ? "EUR" : "RON");
        server.expect(requestTo("http://payment/internal/v1/payment-attempts/" + session.paymentAttemptId() + "/stripe-intent"))
                .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.initialize(session)).isInstanceOf(CheckoutUnavailableException.class);

        server.verify();
    }

    @Test
    void shouldRecognizeMissingInventoryByCodeRegardlessOfTitle() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        InventoryClient client = new InventoryClient(builder, "http://inventory");
        CheckoutLine line = line();
        server.expect(requestTo("http://inventory/internal/v1/inventory-reservations/" + line.reservationId()))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"title\":\"New human wording\",\"status\":404,\"code\":\"INVENTORY_ITEM_NOT_FOUND\"}"));
        assertThatThrownBy(() -> client.reserve(line)).isInstanceOf(InsufficientStockException.class)
                .hasCauseInstanceOf(org.springframework.web.client.RestClientResponseException.class);
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"title\":\"Invalid stock reservation\",\"status\":409,\"code\":\"UNKNOWN_CODE\"}",
            "{\"title\":\"Invalid stock reservation\",\"status\":409}",
            "{\"title\":\"Invalid stock reservation\",\"status\":409,\"code\":123}",
            "{\"title\":\"Invalid stock reservation\",\"status\":409,\"code\":{\"value\":\"INVALID_STOCK_RESERVATION\"}}",
            "{\"status\":409,\"code\":\"INVENTORY_ITEM_NOT_FOUND\"}",
            "{\"status\":500,\"code\":\"INVALID_STOCK_RESERVATION\"}",
            "not-json"
    })
    void shouldRejectUnknownOrMalformedInventoryRejectionsWithoutInventingStockFailure(String body) {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        InventoryClient client = new InventoryClient(builder, "http://inventory");
        CheckoutLine line = line();
        server.expect(requestTo("http://inventory/internal/v1/inventory-reservations/" + line.reservationId()))
                .andRespond(withStatus(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body));
        assertThatThrownBy(() -> client.reserve(line)).isInstanceOf(CheckoutUnavailableException.class)
                .hasCauseInstanceOf(org.springframework.web.client.RestClientException.class);
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 404, 409, 503})
    void shouldCommitTheExpectedReservationAndDistinguishIntegrityFromTemporaryFailure(int status) {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        InventoryClient client = new InventoryClient(builder, "http://inventory");
        CheckoutLine line = line();
        server.expect(requestTo("http://inventory/internal/v1/inventory-reservations/" + line.reservationId() + "/commit"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().json("{\"productId\":\"" + product + "\",\"quantity\":3}", JsonCompareMode.STRICT))
                .andRespond(withStatus(HttpStatus.valueOf(status)).contentType(MediaType.APPLICATION_JSON)
                        .body(status == 200 ? "{\"id\":\"" + line.reservationId() + "\",\"productId\":\""
                                + product + "\",\"quantity\":3,\"status\":\"COMMITTED\"}" : "{}"));
        if (status == 200) {
            client.commitReservation(line);
        } else {
            assertThatThrownBy(() -> client.commitReservation(line)).isInstanceOf(status == 503
                    ? CheckoutUnavailableException.class : FulfillmentIntegrityException.class);
        }
        server.verify();
    }

    @Test
    void shouldMarkOnlyThePersistedOrderPaidWithItsCheckoutIdentity() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OrderClient client = new OrderClient(builder, "http://order");
        CheckoutSession session = session();
        server.expect(requestTo("http://order/internal/v1/orders/" + session.orderId() + "/paid"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().json("{\"checkoutId\":\"" + session.id() + "\"}", JsonCompareMode.STRICT))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));
        client.markPaid(session);
        server.verify();
    }

    @Test
    void shouldConsumeOnlyPersistedPurchasedQuantitiesWithoutPricingOrBlindCartClearing() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        CartClient client = new CartClient(builder, "http://cart");
        CheckoutSession session = session();
        server.expect(requestTo("http://cart/internal/v1/carts/" + session.cartId() + "/consumptions/" + session.id()))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().json("[{\"productId\":\"" + product + "\",\"quantity\":3,\"revision\":\""
                        + revision + "\"}]", JsonCompareMode.STRICT))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));
        client.consumeCheckout(session);
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(ints = {409, 503})
    void shouldDistinguishCartAndOrderIntegrityConflictsFromTemporaryFailures(int status) {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        CartClient carts = new CartClient(builder, "http://cart");
        OrderClient orders = new OrderClient(builder, "http://order");
        CheckoutSession session = session();
        server.expect(requestTo("http://cart/internal/v1/carts/" + session.cartId() + "/consumptions/" + session.id()))
                .andRespond(withStatus(HttpStatus.valueOf(status)));
        server.expect(requestTo("http://order/internal/v1/orders/" + session.orderId() + "/paid"))
                .andRespond(withStatus(HttpStatus.valueOf(status)));
        assertThatThrownBy(() -> carts.consumeCheckout(session)).isInstanceOf(status == 409
                ? FulfillmentIntegrityException.class : CheckoutUnavailableException.class);
        assertThatThrownBy(() -> orders.markPaid(session)).isInstanceOf(status == 409
                ? FulfillmentIntegrityException.class : CheckoutUnavailableException.class);
        server.verify();
    }

    private CheckoutSession session() {
        return new CheckoutSession(TestIdentity.CUSTOMER, UUID.randomUUID(), cart, CheckoutStatus.ORDER_CREATED, new BigDecimal("3.7035"),
                "RON", UUID.randomUUID(), UUID.randomUUID(), Instant.now(), Instant.now(), List.of(line()));
    }
}
