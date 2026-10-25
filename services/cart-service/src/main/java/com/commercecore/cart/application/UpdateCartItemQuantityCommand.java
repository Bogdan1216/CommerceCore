package com.commercecore.cart.application;

import java.util.UUID;

public record UpdateCartItemQuantityCommand(UUID cartId, UUID productId, int quantity) {
}
