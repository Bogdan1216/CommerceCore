package com.commercecore.payment.application.stripe;

import java.util.UUID;

public record StripeIntentRequest(UUID paymentAttemptId, UUID orderId, long amount, String currency,
                                  String idempotencyKey) {
}
