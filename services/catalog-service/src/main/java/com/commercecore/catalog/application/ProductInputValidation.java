package com.commercecore.catalog.application;

import java.math.BigDecimal;
import java.util.UUID;

final class ProductInputValidation {

    private ProductInputValidation() {
    }

    static void validate(UUID categoryId, String sku, String name, String slug, BigDecimal price, String currency) {
        if (categoryId == null) {
            throw new InvalidProductInputException("Category ID is required");
        }
        validateText(sku, "SKU", 64);
        validateText(name, "Name", 180);
        validateText(slug, "Slug", 200);
        if (price == null || price.compareTo(BigDecimal.ZERO) < 0) {
            throw new InvalidProductInputException("Price must be present and nonnegative");
        }
        BigDecimal normalizedPrice = price.stripTrailingZeros();
        if (normalizedPrice.scale() > 4 || (long) normalizedPrice.precision() - normalizedPrice.scale() > 15) {
            throw new InvalidProductInputException("Price must fit NUMERIC(19,4) without rounding");
        }
        if (currency == null || !currency.matches("[A-Z]{3}")) {
            throw new InvalidProductInputException("Currency must contain exactly three uppercase ASCII letters");
        }
    }

    private static void validateText(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new InvalidProductInputException(field + " must not be blank");
        }
        if (value.codePointCount(0, value.length()) > maxLength) {
            throw new InvalidProductInputException(field + " must not exceed " + maxLength + " characters");
        }
    }
}
