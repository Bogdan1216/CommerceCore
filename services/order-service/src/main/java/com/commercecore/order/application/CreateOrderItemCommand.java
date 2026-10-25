package com.commercecore.order.application;

import java.math.BigDecimal;
import java.util.UUID;

public record CreateOrderItemCommand(UUID productId, String productName, BigDecimal unitPrice, int quantity) {
}
