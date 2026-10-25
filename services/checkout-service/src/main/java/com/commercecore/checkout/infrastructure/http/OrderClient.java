package com.commercecore.checkout.infrastructure.http;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.commercecore.checkout.application.CheckoutUnavailableException;
import com.commercecore.checkout.domain.CheckoutSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class OrderClient {
    public record Item(UUID productId, String productName, BigDecimal unitPrice, int quantity) { }
    public record Request(UUID checkoutId, String currency, List<Item> items) { }
    public record Result(UUID orderId) { }
    private final RestClient client;

    public OrderClient(RestClient.Builder builder, @Value("${commercecore.services.order}") String baseUrl) {
        this.client = builder.clone().baseUrl(baseUrl).build();
    }

    public void ensure(CheckoutSession session) {
        Request request = new Request(session.id(), session.currency(), session.lines().stream()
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
}
