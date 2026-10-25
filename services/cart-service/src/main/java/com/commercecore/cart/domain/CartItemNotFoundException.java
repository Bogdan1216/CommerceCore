package com.commercecore.cart.domain;

import java.util.UUID;

public class CartItemNotFoundException extends RuntimeException {

    public CartItemNotFoundException(UUID cartId, UUID productId) {
        super("Cart item not found in cart " + cartId + " for product: " + productId);
    }
}
