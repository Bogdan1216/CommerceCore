package com.commercecore.payment;

import java.io.IOException;
import java.util.UUID;

import com.commercecore.payment.application.outbox.PaymentDeliveryException;
import com.commercecore.payment.infrastructure.http.CheckoutFulfillmentClient;
import com.commercecore.payment.infrastructure.persistence.PaymentOutboxStore.Claim;
import org.slf4j.MDC;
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
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class CheckoutFulfillmentClientTests {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldPropagateOnlyExistingSynchronousContext(boolean synchronous) {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        CheckoutFulfillmentClient client = new CheckoutFulfillmentClient(builder, "http://checkout");
        server.expect(requestTo(url())).andExpect(request -> {
            assertThat(request.getHeaders().getFirst("X-Correlation-Id"))
                    .isEqualTo(synchronous ? "outbound-123" : null);
            assertThat(request.getHeaders().getFirst("Authorization")).isNull();
        }).andRespond(withStatus(HttpStatus.NO_CONTENT));
        try {
            if (synchronous) MDC.put("correlationId", "outbound-123");
            client.notifyPaymentSucceeded(claim);
        } finally {
            MDC.remove("correlationId");
        }
        server.verify();
    }

    private final Claim claim = new Claim(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID(), 1);

    @Test
    void shouldNotifyUsingOnlyDurablePaymentAndOrderIdentities() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        CheckoutFulfillmentClient client = new CheckoutFulfillmentClient(builder, "http://checkout");
        server.expect(requestTo(url())).andExpect(method(HttpMethod.PUT))
                .andExpect(content().json("{\"paymentAttemptId\":\"" + claim.paymentAttemptId()
                        + "\",\"orderId\":\"" + claim.orderId() + "\"}", JsonCompareMode.STRICT))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));
        client.notifyPaymentSucceeded(claim);
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 400, 404, 409, 408, 429, 500, 503})
    void shouldClassifyResponsesWithoutExposingTheRemoteBodyInDiagnostics(int status) {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        CheckoutFulfillmentClient client = new CheckoutFulfillmentClient(builder, "http://checkout");
        server.expect(requestTo(url())).andRespond(withStatus(HttpStatus.valueOf(status))
                .contentType(MediaType.APPLICATION_JSON).body("{\"detail\":\"untrusted-remote-body\"}"));
        assertThatThrownBy(() -> client.notifyPaymentSucceeded(claim))
                .isInstanceOfSatisfying(PaymentDeliveryException.class, failure -> {
                    assertThat(failure.kind()).isEqualTo(status >= 500 || status == 408 || status == 429
                            ? PaymentDeliveryException.Kind.RETRYABLE : PaymentDeliveryException.Kind.PERMANENT);
                    assertThat(failure.getMessage()).isEqualTo("Checkout HTTP " + status)
                            .doesNotContain("untrusted-remote-body");
                    if (status >= 400) assertThat(failure.getCause()).isNotNull();
                });
        server.verify();
    }

    @Test
    void shouldTreatAnUnknownTransportOutcomeAsRetryable() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        CheckoutFulfillmentClient client = new CheckoutFulfillmentClient(builder, "http://checkout");
        server.expect(requestTo(url())).andRespond(withException(new IOException("unknown response")));
        assertThatThrownBy(() -> client.notifyPaymentSucceeded(claim))
                .isInstanceOfSatisfying(PaymentDeliveryException.class, failure -> {
                    assertThat(failure.kind()).isEqualTo(PaymentDeliveryException.Kind.RETRYABLE);
                    assertThat(failure.getMessage()).isEqualTo("Checkout transport failure");
                    assertThat(failure.getCause()).isNotNull();
                });
        server.verify();
    }

    private String url() {
        return "http://checkout/internal/v1/checkouts/" + claim.checkoutId() + "/payment-succeeded";
    }
}
