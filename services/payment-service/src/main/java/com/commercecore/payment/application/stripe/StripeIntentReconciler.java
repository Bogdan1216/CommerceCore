package com.commercecore.payment.application.stripe;

import java.util.Locale;

import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
import org.springframework.stereotype.Component;

@Component
public class StripeIntentReconciler {

    private final StripeAmountConverter amountConverter;

    public StripeIntentReconciler(StripeAmountConverter amountConverter) {
        this.amountConverter = amountConverter;
    }

    public void validate(PaymentAttempt attempt, StripeIntent intent) {
        if (intent == null || intent.id() == null || intent.id().isBlank() || intent.id().length() > 255
                || intent.amount() == null || intent.amount() != amountConverter.toMinorUnits(attempt.getAmount(), attempt.getCurrency())
                || !attempt.getCurrency().toLowerCase(Locale.ROOT).equals(intent.currency())
                || !attempt.getId().toString().equals(intent.metadata().get("paymentAttemptId"))
                || !attempt.getOrderId().toString().equals(intent.metadata().get("orderId"))
                || (attempt.getStripePaymentIntentId() != null && !attempt.getStripePaymentIntentId().equals(intent.id()))) {
            throw new StripeIntegrityException();
        }
    }
}
