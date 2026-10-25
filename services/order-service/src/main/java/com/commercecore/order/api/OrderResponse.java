package com.commercecore.order.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.commercecore.order.domain.OrderStatus;

public record OrderResponse(UUID id, OrderStatus status, String currency, List<OrderItemResponse> items,
                            BigDecimal totalAmount, Instant createdAt, Instant updatedAt) {
}
