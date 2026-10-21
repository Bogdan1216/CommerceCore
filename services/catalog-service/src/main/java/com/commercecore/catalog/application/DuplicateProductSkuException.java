package com.commercecore.catalog.application;

public class DuplicateProductSkuException extends RuntimeException {

    public DuplicateProductSkuException(String sku) {
        super("Product SKU already exists: " + sku);
    }

    public DuplicateProductSkuException(String sku, Throwable cause) {
        super("Product SKU already exists: " + sku, cause);
    }
}
