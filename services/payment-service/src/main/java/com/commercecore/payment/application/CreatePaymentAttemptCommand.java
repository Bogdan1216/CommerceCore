package com.commercecore.payment.application;

import java.math.BigDecimal;
import java.util.UUID;

// Internal trusted-backend input; never bind frontend monetary values to this contract.
public record CreatePaymentAttemptCommand(UUID orderId, BigDecimal amount, String currency) {
}
