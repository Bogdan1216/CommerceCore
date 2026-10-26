package com.commercecore.checkout.infrastructure.http;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.commercecore.checkout.application.CheckoutUnavailableException;
import com.commercecore.checkout.application.InsufficientStockException;
import com.commercecore.checkout.application.FulfillmentIntegrityException;
import com.commercecore.checkout.domain.CheckoutLine;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class InventoryClient {
    public record Request(UUID productId, int quantity) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Reservation(UUID id, UUID productId, int quantity, String status) { }
    private final RestClient client;

    public InventoryClient(@Qualifier("internalHttpBuilder") RestClient.Builder builder, @Value("${commercecore.services.inventory}") String baseUrl) {
        this.client = builder.clone().baseUrl(baseUrl).build();
    }

    public void reserve(CheckoutLine line) {
        try {
            Reservation reservation = client.put().uri("/internal/v1/inventory-reservations/{id}", line.reservationId())
                    .body(new Request(line.productId(), line.quantity())).retrieve().body(Reservation.class);
            if (reservation == null || !line.reservationId().equals(reservation.id())
                    || !line.productId().equals(reservation.productId()) || line.quantity() != reservation.quantity()
                    || !"ACTIVE".equals(reservation.status())) {
                throw new CheckoutUnavailableException("Inventory returned conflicting reservation data");
            }
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 409 || exception.getStatusCode().value() == 404) {
                ProblemDetail problem;
                try {
                    problem = exception.getResponseBodyAs(ProblemDetail.class);
                } catch (RestClientException decodingFailure) {
                    throw new CheckoutUnavailableException("Inventory returned an unreadable rejection", decodingFailure);
                }
                Object code = problem == null || problem.getProperties() == null ? null : problem.getProperties().get("code");
                int status = exception.getStatusCode().value();
                if (problem != null && problem.getStatus() == status
                        && ((status == 409 && "INVALID_STOCK_RESERVATION".equals(code))
                            || (status == 404 && "INVENTORY_ITEM_NOT_FOUND".equals(code)))) {
                    throw new InsufficientStockException("Inventory cannot reserve all checkout items", exception);
                }
            }
            throw new CheckoutUnavailableException("Inventory reservation could not be reconciled", exception);
        } catch (RestClientException exception) {
            throw new CheckoutUnavailableException("Inventory could not be reached", exception);
        }
    }

    public void release(UUID reservationId) {
        try {
            client.put().uri("/internal/v1/inventory-reservations/{id}/release", reservationId)
                    .retrieve().toBodilessEntity();
        } catch (RestClientException exception) {
            throw new CheckoutUnavailableException("Inventory compensation could not be completed", exception);
        }
    }

    public void commitReservation(CheckoutLine line) {
        try {
            Reservation reservation = client.put()
                    .uri("/internal/v1/inventory-reservations/{id}/commit", line.reservationId())
                    .body(new Request(line.productId(), line.quantity())).retrieve().body(Reservation.class);
            if (reservation == null || !line.reservationId().equals(reservation.id())
                    || !line.productId().equals(reservation.productId()) || line.quantity() != reservation.quantity()
                    || !"COMMITTED".equals(reservation.status())) {
                throw new FulfillmentIntegrityException("Inventory commit identity could not be reconciled");
            }
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            if (status >= 400 && status < 500 && status != 408 && status != 429) {
                throw new FulfillmentIntegrityException("Inventory rejected a paid checkout reservation", exception);
            }
            throw new CheckoutUnavailableException("Inventory commit could not be completed", exception);
        } catch (RestClientException exception) {
            throw new CheckoutUnavailableException("Inventory commit could not be reached", exception);
        }
    }
}
