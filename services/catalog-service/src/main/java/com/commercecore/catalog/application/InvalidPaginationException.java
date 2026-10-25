package com.commercecore.catalog.application;

public class InvalidPaginationException extends RuntimeException {
    public InvalidPaginationException() {
        super("Page must be nonnegative, size must be between 1 and 100, and the offset must not exceed 2147483647.");
    }
}
