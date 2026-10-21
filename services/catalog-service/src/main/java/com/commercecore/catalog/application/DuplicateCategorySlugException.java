package com.commercecore.catalog.application;

public class DuplicateCategorySlugException extends RuntimeException {

    public DuplicateCategorySlugException(String slug) {
        super("Category slug already exists: " + slug);
    }

    public DuplicateCategorySlugException(String slug, Throwable cause) {
        super("Category slug already exists: " + slug, cause);
    }
}
