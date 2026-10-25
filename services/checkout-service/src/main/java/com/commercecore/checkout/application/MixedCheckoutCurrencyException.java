package com.commercecore.checkout.application;

public class MixedCheckoutCurrencyException extends CheckoutConflictException {
    public MixedCheckoutCurrencyException(String message) {
        super(message);
    }
}
