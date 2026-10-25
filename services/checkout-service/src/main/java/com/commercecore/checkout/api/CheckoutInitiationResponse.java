package com.commercecore.checkout.api;

import java.math.BigDecimal;
import java.util.UUID;

import com.commercecore.checkout.domain.CheckoutStatus;

public record CheckoutInitiationResponse(UUID checkoutId, UUID cartId, UUID orderId, UUID paymentAttemptId,
                                        String stripePaymentIntentId, String clientSecret, BigDecimal amount,
                                        String currency, CheckoutStatus status) {
    @Override
    public String toString() {
        return "Checkout response [clientSecret=REDACTED]";
    }
}
