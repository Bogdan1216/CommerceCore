package com.commercecore.checkout.infrastructure.http;

import java.util.List;
import java.util.UUID;

import com.commercecore.checkout.application.CheckoutConflictException;
import com.commercecore.checkout.application.CheckoutUnavailableException;
import com.commercecore.checkout.application.FulfillmentIntegrityException;
import com.commercecore.checkout.domain.CheckoutSession;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class CartClient {
    public record Item(UUID productId, int quantity, UUID revision) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Cart(UUID id, List<Item> items) { }
    private final RestClient client;
    private final RestClient internal;

    public CartClient(RestClient.Builder builder, @Value("${commercecore.services.cart}") String baseUrl) {
        this(builder, builder, baseUrl);
    }

    @Autowired
    public CartClient(@Qualifier("checkoutHttpBuilder") RestClient.Builder publicBuilder,
            @Qualifier("internalHttpBuilder") RestClient.Builder internalBuilder,
            @Value("${commercecore.services.cart}") String baseUrl) {
        client = publicBuilder.clone().baseUrl(baseUrl).build();
        internal = internalBuilder.clone().baseUrl(baseUrl).build();
    }

    public Cart get(UUID id, String bearerToken) {
        try {
            Cart cart = client.get().uri("/api/v1/carts/{id}", id)
                    .headers(headers -> headers.setBearerAuth(bearerToken)).retrieve().body(Cart.class);
            if (cart == null || !id.equals(cart.id()) || cart.items() == null) {
                throw new CheckoutUnavailableException("Cart returned an invalid response");
            }
            return cart;
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 404 || exception.getStatusCode().value() == 403) {
                throw new CheckoutConflictException("The requested cart does not exist", exception);
            }
            throw new CheckoutUnavailableException("Cart is unavailable", exception);
        } catch (RestClientException exception) {
            throw new CheckoutUnavailableException("Cart could not be reached", exception);
        }
    }

    public void consumeCheckout(CheckoutSession session) {
        List<Item> purchased = session.lines().stream()
                .map(line -> new Item(line.productId(), line.quantity(), line.cartItemRevision())).toList();
        try {
            internal.put().uri("/internal/v1/carts/{cartId}/consumptions/{checkoutId}", session.cartId(), session.id())
                    .body(purchased).retrieve().toBodilessEntity();
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            if (status >= 400 && status < 500 && status != 408 && status != 429) {
                throw new FulfillmentIntegrityException("Purchased quantities cannot be reconciled with the cart", exception);
            }
            throw new CheckoutUnavailableException("Cart consumption acknowledgement is unavailable", exception);
        } catch (RestClientException exception) {
            throw new CheckoutUnavailableException("Cart consumption could not be reached", exception);
        }
    }
}
