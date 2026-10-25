package com.commercecore.checkout.domain;

public enum CheckoutStatus {
    CREATED, PLANNED, INVENTORY_RESERVED, ORDER_CREATED, PAYMENT_PENDING, FAILED, COMPENSATION_REQUIRED,
    PAYMENT_CONFIRMED, INVENTORY_COMMITTED, ORDER_PAID, COMPLETED, FULFILLMENT_REQUIRED;

    public int progress() {
        return switch (this) {
            case CREATED -> 0;
            case PLANNED -> 1;
            case INVENTORY_RESERVED -> 2;
            case ORDER_CREATED -> 3;
            case PAYMENT_PENDING -> 4;
            case PAYMENT_CONFIRMED -> 5;
            case INVENTORY_COMMITTED -> 6;
            case ORDER_PAID -> 7;
            case COMPLETED -> 8;
            default -> -1;
        };
    }
}
