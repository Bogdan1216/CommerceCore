package com.commercecore.cart.domain;

public class CartConsumptionConflictException extends RuntimeException {
    public CartConsumptionConflictException() {
        super("Checkout consumption conflicts with cart identity, purchased quantities or current contents");
    }
}
