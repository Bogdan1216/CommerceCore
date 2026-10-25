package com.commercecore.payment.application.stripe;

import java.util.UUID;

public record StripePaymentIntentResult(UUID paymentAttemptId, String stripePaymentIntentId, String clientSecret) {

    @Override
    public String toString() {
        return "StripePaymentIntentResult[paymentAttemptId=" + paymentAttemptId
                + ", stripePaymentIntentId=" + stripePaymentIntentId + ", clientSecret=REDACTED]";
    }
}
