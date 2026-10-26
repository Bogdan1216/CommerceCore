package com.commercecore.payment.infrastructure.http;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;

import com.commercecore.payment.application.outbox.PaymentDeliveryException;
import com.commercecore.payment.infrastructure.persistence.PaymentOutboxStore.Claim;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.stereotype.Component;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class CheckoutFulfillmentClient {
    public record Request(UUID paymentAttemptId, UUID orderId) { }
    private final RestClient client;

    @Autowired
    public CheckoutFulfillmentClient(@Value("${commercecore.checkout.url}") String url,
            ClientHttpRequestInterceptor machineAuthentication) {
        this(builder().requestInterceptor(machineAuthentication), url);
    }

    public CheckoutFulfillmentClient(RestClient.Builder builder, String url) {
        client = builder.baseUrl(url).requestInterceptor((request, body, execution) -> {
            String id = MDC.get("correlationId");
            if (id != null) request.getHeaders().set("X-Correlation-Id", id);
            return execution.execute(request, body);
        }).build();
    }

    private static RestClient.Builder builder() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder().requestFactory(factory);
    }

    public void notifyPaymentSucceeded(Claim claim) {
        try {
            ResponseEntity<Void> acknowledgement = client.put()
                    .uri("/internal/v1/checkouts/{id}/payment-succeeded", claim.checkoutId())
                    .body(new Request(claim.paymentAttemptId(), claim.orderId())).retrieve().toBodilessEntity();
            if (!acknowledgement.getStatusCode().is2xxSuccessful()) {
                throw new PaymentDeliveryException(PaymentDeliveryException.Kind.PERMANENT,
                        "Checkout HTTP " + acknowledgement.getStatusCode().value(), null);
            }
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            PaymentDeliveryException.Kind kind = status >= 500 || status == 408 || status == 429
                    ? PaymentDeliveryException.Kind.RETRYABLE : PaymentDeliveryException.Kind.PERMANENT;
            throw new PaymentDeliveryException(kind, "Checkout HTTP " + status, exception);
        } catch (RestClientException exception) {
            throw new PaymentDeliveryException(PaymentDeliveryException.Kind.RETRYABLE,
                    "Checkout transport failure", exception);
        }
    }
}
