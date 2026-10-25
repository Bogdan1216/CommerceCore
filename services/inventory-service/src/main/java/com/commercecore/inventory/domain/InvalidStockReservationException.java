package com.commercecore.inventory.domain;

public class InvalidStockReservationException extends RuntimeException {

    public InvalidStockReservationException(String message) {
        super(message);
    }
}
