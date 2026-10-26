package com.commercecore.checkout.infrastructure.http;

import java.time.Instant;
import java.util.UUID;

import com.commercecore.checkout.application.outbox.NotificationEventDeliveryException;
import com.commercecore.checkout.infrastructure.persistence.CheckoutNotificationOutboxStore.Claim;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class NotificationEventClient {
    public record CheckoutCompletedRequest(UUID checkoutId, UUID orderId, UUID customerId, Instant occurredAt) { }
    private final RestClient client;

    public NotificationEventClient(@Qualifier("internalHttpBuilder") RestClient.Builder builder,
            @Value("${commercecore.services.notification}") String url) {
        client = builder.clone().baseUrl(url).build();
    }

    public void accept(Claim claim) {
        try {
            client.put().uri("/internal/v1/notification-events/{id}", claim.eventId())
                    .body(new CheckoutCompletedRequest(claim.checkoutId(), claim.orderId(), claim.customerId(), claim.occurredAt()))
                    .retrieve().toBodilessEntity();
        } catch (RestClientResponseException failure) {
            int status = failure.getStatusCode().value();
            boolean retryable = status >= 500 || status == 408 || status == 429 || status == 401 || status == 403;
            throw new NotificationEventDeliveryException(retryable ? NotificationEventDeliveryException.Kind.RETRYABLE
                    : NotificationEventDeliveryException.Kind.PERMANENT, "Notification HTTP " + status, failure);
        } catch (RestClientException failure) {
            throw new NotificationEventDeliveryException(NotificationEventDeliveryException.Kind.RETRYABLE,
                    "Notification transport or authentication unavailable", failure);
        }
    }
}
