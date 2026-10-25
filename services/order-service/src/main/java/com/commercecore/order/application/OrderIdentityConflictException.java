package com.commercecore.order.application;

public class OrderIdentityConflictException extends RuntimeException {
    public OrderIdentityConflictException() {
        super("Order identity conflicts with the immutable checkout snapshot");
    }
}
