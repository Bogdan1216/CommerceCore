package com.commercecore.inventory.domain;

public class InvalidStockAdjustmentException extends RuntimeException {

    public InvalidStockAdjustmentException(String message) {
        super(message);
    }

    public InvalidStockAdjustmentException(String message, Throwable cause) {
        super(message, cause);
    }
}
