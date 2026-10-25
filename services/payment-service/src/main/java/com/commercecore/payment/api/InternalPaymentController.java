package com.commercecore.payment.api;

import java.math.BigDecimal;
import java.util.UUID;

import com.commercecore.payment.application.InitializeCheckoutPaymentService;
import com.commercecore.payment.domain.PaymentStatus;
import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1/payment-attempts")
public class InternalPaymentController {
    public record Request(UUID customerId, UUID checkoutId, UUID orderId, BigDecimal amount, String currency) { }
    public record Result(UUID paymentAttemptId, String stripePaymentIntentId, String clientSecret,
                         BigDecimal amount, String currency, PaymentStatus status) {
        @Override
        public String toString() {
            return "Payment initialization [clientSecret=REDACTED]";
        }
    }

    private final InitializeCheckoutPaymentService service;

    public InternalPaymentController(InitializeCheckoutPaymentService service) {
        this.service = service;
    }

    @PutMapping("/{paymentAttemptId}/stripe-intent")
    public Result initialize(@PathVariable UUID paymentAttemptId, @RequestBody Request request) {
        InitializeCheckoutPaymentService.Result initialized = service.initialize(request.customerId(), paymentAttemptId,
                request.checkoutId(), request.orderId(),
                request.amount(), request.currency());
        PaymentAttempt attempt = initialized.attempt();
        return new Result(attempt.getId(), initialized.intent().stripePaymentIntentId(), initialized.intent().clientSecret(),
                attempt.getAmount(), attempt.getCurrency(), attempt.getStatus());
    }
}
