package com.commercecore.cart.domain;

public class CartItemLimitExceededException extends RuntimeException {
    public CartItemLimitExceededException(int maximumItems) {
        super("A cart may contain at most " + maximumItems + " distinct products.");
    }
}
