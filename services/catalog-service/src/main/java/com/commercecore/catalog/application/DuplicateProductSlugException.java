package com.commercecore.catalog.application;

public class DuplicateProductSlugException extends RuntimeException {

    public DuplicateProductSlugException(String slug) {
        super("Product slug already exists: " + slug);
    }

    public DuplicateProductSlugException(String slug, Throwable cause) {
        super("Product slug already exists: " + slug, cause);
    }
}
