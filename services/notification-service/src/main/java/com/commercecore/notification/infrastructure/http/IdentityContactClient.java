package com.commercecore.notification.infrastructure.http;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;

import com.commercecore.notification.application.NotificationDeliveryException;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class IdentityContactClient {
    public record Contact(String email) {
        @Override public String toString() { return "Contact[email=REDACTED]"; }
    }
    private final RestClient client;

    @Autowired
    public IdentityContactClient(@Value("${commercecore.services.identity}") String url,
            ClientHttpRequestInterceptor machineAuthentication) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(Duration.ofSeconds(10));
        client = RestClient.builder().requestFactory(factory).baseUrl(url)
                .requestInterceptor(machineAuthentication).requestInterceptor((request, body, execution) -> {
                    String id = MDC.get("correlationId");
                    if (id != null) request.getHeaders().set("X-Correlation-Id", id);
                    return execution.execute(request, body);
                }).build();
    }

    public String get(UUID customerId) {
        try {
            Contact contact = client.get().uri("/internal/v1/users/{id}/notification-contact", customerId)
                    .retrieve().body(Contact.class);
            if (contact == null || contact.email() == null || contact.email().isBlank()) {
                throw new NotificationDeliveryException(NotificationDeliveryException.Kind.PERMANENT,
                        "Notification contact is invalid", null);
            }
            return contact.email();
        } catch (RestClientResponseException failure) {
            int status = failure.getStatusCode().value();
            boolean retryable = status >= 500 || status == 408 || status == 429 || status == 401 || status == 403;
            throw new NotificationDeliveryException(retryable ? NotificationDeliveryException.Kind.RETRYABLE
                    : NotificationDeliveryException.Kind.PERMANENT,
                    status == 404 ? "Notification contact not found" : "Identity contact lookup failed", failure);
        } catch (RestClientException failure) {
            throw new NotificationDeliveryException(NotificationDeliveryException.Kind.RETRYABLE,
                    "Identity contact lookup unavailable", failure);
        }
    }
}
