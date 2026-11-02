package com.commercecore.catalog.application;

import java.util.UUID;

public class CategoryInUseException extends RuntimeException {
    public CategoryInUseException(UUID categoryId, Throwable cause) {
        super("Category is referenced by products: " + categoryId, cause);
    }
}
