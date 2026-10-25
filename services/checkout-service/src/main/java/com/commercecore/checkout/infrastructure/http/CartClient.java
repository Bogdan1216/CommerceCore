package com.commercecore.checkout.infrastructure.http;

import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.commercecore.checkout.application.CheckoutConflictException;
import com.commercecore.checkout.application.CheckoutUnavailableException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class CartClient {
    public record Item(UUID productId, int quantity) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Cart(UUID id, List<Item> items) { }
    private final RestClient client;

    public CartClient(RestClient.Builder builder, @Value("${commercecore.services.cart}") String baseUrl) {
        this.client = builder.clone().baseUrl(baseUrl).build();
    }

    public Cart get(UUID id) {
        try {
            Cart cart = client.get().uri("/api/v1/carts/{id}", id).retrieve().body(Cart.class);
            if (cart == null || !id.equals(cart.id()) || cart.items() == null) {
                throw new CheckoutUnavailableException("Cart returned an invalid response");
            }
            return cart;
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 404) {
                throw new CheckoutConflictException("The requested cart does not exist", exception);
            }
            throw new CheckoutUnavailableException("Cart is unavailable", exception);
        } catch (RestClientException exception) {
            throw new CheckoutUnavailableException("Cart could not be reached", exception);
        }
    }
}
