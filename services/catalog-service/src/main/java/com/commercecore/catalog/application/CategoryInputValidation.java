package com.commercecore.catalog.application;

final class CategoryInputValidation {

    private CategoryInputValidation() {
    }

    static void validate(String name, String slug) {
        validateText(name, "Name", 120);
        validateText(slug, "Slug", 140);
    }

    private static void validateText(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new InvalidCategoryInputException(field + " must not be blank");
        }
        if (value.codePointCount(0, value.length()) > maxLength) {
            throw new InvalidCategoryInputException(field + " must not exceed " + maxLength + " characters");
        }
    }
}
