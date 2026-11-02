package com.commercecore.checkout.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.commercecore.checkout.domain.CheckoutStatus;

public record CheckoutResponse(UUID checkoutId, UUID cartId, UUID orderId, UUID paymentAttemptId,
                               BigDecimal amount, String currency, CheckoutStatus status,
                               Instant createdAt, Instant updatedAt) {
    public boolean isRestartAllowed() {
        // FAILED is reached only before order/payment initialization, after reservation release.
        return status == CheckoutStatus.FAILED;
    }
}
