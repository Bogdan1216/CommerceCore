package com.commercecore.checkout.infrastructure.http;

import java.math.BigDecimal;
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
public class CatalogClient {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Product(UUID id, String name, BigDecimal price, String currency) { }
    private final RestClient client;

    public CatalogClient(RestClient.Builder builder, @Value("${commercecore.services.catalog}") String baseUrl) {
        this.client = builder.clone().baseUrl(baseUrl).build();
    }

    public Product get(UUID id) {
        try {
            Product product = client.get().uri("/api/v1/products/{id}", id).retrieve().body(Product.class);
            if (product == null || !id.equals(product.id())) {
                throw new CheckoutUnavailableException("Catalog returned an invalid product");
            }
            return product;
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 404) {
                throw new CheckoutConflictException("A product in the cart no longer exists", exception);
            }
            throw new CheckoutUnavailableException("Catalog is unavailable", exception);
        } catch (RestClientException exception) {
            throw new CheckoutUnavailableException("Catalog could not be reached", exception);
        }
    }
}
