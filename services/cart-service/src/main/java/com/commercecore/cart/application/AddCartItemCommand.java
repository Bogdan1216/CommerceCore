package com.commercecore.cart.application;

import java.util.UUID;

public record AddCartItemCommand(UUID cartId, UUID productId, int quantity) {
}
