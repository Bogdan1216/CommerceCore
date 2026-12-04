package com.commercecore.cart.api;

import java.util.UUID;

public record CartItemResponse(UUID productId, int quantity, UUID revision) {
}
