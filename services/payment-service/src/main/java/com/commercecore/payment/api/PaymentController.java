package com.commercecore.payment.api;

import java.util.UUID;

import com.commercecore.payment.application.GetPaymentAttemptService;
import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private final GetPaymentAttemptService getPaymentAttemptService;

    public PaymentController(GetPaymentAttemptService getPaymentAttemptService) {
        this.getPaymentAttemptService = getPaymentAttemptService;
    }

    @GetMapping("/{paymentId}")
    public PaymentAttemptResponse get(@PathVariable("paymentId") UUID paymentId, @AuthenticationPrincipal Jwt jwt) {
        PaymentAttempt attempt = getPaymentAttemptService.getForCustomer(paymentId, UUID.fromString(jwt.getSubject()));
        return new PaymentAttemptResponse(attempt.getId(), attempt.getOrderId(), attempt.getAmount(),
                attempt.getCurrency(), attempt.getStatus(), attempt.getCreatedAt(), attempt.getUpdatedAt());
    }
}
