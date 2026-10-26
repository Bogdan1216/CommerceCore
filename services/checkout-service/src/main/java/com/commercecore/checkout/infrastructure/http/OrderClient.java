package com.commercecore.checkout.infrastructure.http;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.commercecore.checkout.application.CheckoutUnavailableException;
import com.commercecore.checkout.application.FulfillmentIntegrityException;
import com.commercecore.checkout.domain.CheckoutSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class OrderClient {
    public record Item(UUID productId, String productName, BigDecimal unitPrice, int quantity) { }
    public record Request(UUID customerId, UUID checkoutId, String currency, List<Item> items) { }
    public record Result(UUID orderId) { }
    public record PaidRequest(UUID checkoutId) { }
    private final RestClient client;

    public OrderClient(@Qualifier("internalHttpBuilder") RestClient.Builder builder, @Value("${commercecore.services.order}") String baseUrl) {
        this.client = builder.clone().baseUrl(baseUrl).build();
    }

    public void ensure(CheckoutSession session) {
        Request request = new Request(session.customerId(), session.id(), session.currency(), session.lines().stream()
                .map(line -> new Item(line.productId(), line.productName(), line.unitPrice(), line.quantity())).toList());
        try {
            Result result = client.put().uri("/internal/v1/orders/{id}", session.orderId())
                    .body(request).retrieve().body(Result.class);
            if (result == null || !session.orderId().equals(result.orderId())) {
                throw new CheckoutUnavailableException("Order returned a conflicting identity");
            }
        } catch (RestClientException exception) {
            throw new CheckoutUnavailableException("Order initialization could not be completed", exception);
        }
    }

    public void markPaid(CheckoutSession session) {
        try {
            client.put().uri("/internal/v1/orders/{id}/paid", session.orderId())
                    .body(new PaidRequest(session.id())).retrieve().toBodilessEntity();
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            if (status >= 400 && status < 500 && status != 408 && status != 429) {
                throw new FulfillmentIntegrityException("Order rejected the paid checkout identity or lifecycle", exception);
            }
            throw new CheckoutUnavailableException("Order paid acknowledgement is unavailable", exception);
        } catch (RestClientException exception) {
            throw new CheckoutUnavailableException("Order paid acknowledgement could not be reached", exception);
        }
    }
}
