package com.commercecore.checkout.infrastructure.http;

import java.math.BigDecimal;
import java.util.UUID;

import com.commercecore.checkout.application.CheckoutUnavailableException;
import com.commercecore.checkout.domain.CheckoutSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class PaymentClient {
    public record Request(UUID customerId, UUID checkoutId, UUID orderId, BigDecimal amount, String currency) { }
    public record Result(UUID paymentAttemptId, String stripePaymentIntentId, String clientSecret,
                         BigDecimal amount, String currency, String status) {
        @Override
        public String toString() {
            return "Checkout payment result [clientSecret=REDACTED]";
        }
    }
    private final RestClient client;

    public PaymentClient(@Qualifier("internalHttpBuilder") RestClient.Builder builder, @Value("${commercecore.services.payment}") String baseUrl) {
        this.client = builder.clone().baseUrl(baseUrl).build();
    }

    public Result initialize(CheckoutSession session) {
        try {
            Result result = client.put().uri("/internal/v1/payment-attempts/{id}/stripe-intent", session.paymentAttemptId())
                    .body(new Request(session.customerId(), session.id(), session.orderId(), session.amount(), session.currency()))
                    .retrieve().body(Result.class);
            if (result == null || !session.paymentAttemptId().equals(result.paymentAttemptId())
                    || result.amount() == null || session.amount().compareTo(result.amount()) != 0
                    || !session.currency().equals(result.currency())
                    || !("PENDING".equals(result.status()) || "FAILED".equals(result.status()) || "SUCCEEDED".equals(result.status()))
                    || result.stripePaymentIntentId() == null || !result.stripePaymentIntentId().matches("pi_[A-Za-z0-9]+")
                    || result.clientSecret() == null || result.clientSecret().isBlank()) {
                throw new CheckoutUnavailableException("Payment returned data inconsistent with the checkout plan");
            }
            return result;
        } catch (RestClientException exception) {
            throw new CheckoutUnavailableException("Payment initialization could not be completed", exception);
        }
    }
}
