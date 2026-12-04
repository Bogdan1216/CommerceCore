package com.commercecore.checkout.domain;

import java.math.BigDecimal;
import java.util.UUID;

public record CheckoutLine(UUID id, UUID productId, String productName, BigDecimal unitPrice,
                           int quantity, UUID reservationId, UUID cartItemRevision) { }
