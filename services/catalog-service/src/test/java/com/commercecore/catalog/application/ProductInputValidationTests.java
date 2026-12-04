package com.commercecore.catalog.application;

import java.math.BigDecimal;
import java.util.UUID;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductInputValidationTests {
    @ParameterizedTest
    @ValueSource(strings = {"1.23456", "1000000000000000", "1e2147483647", "1e-2147483647"})
    void shouldRejectPricesOutsideExactStorageRangeIncludingExtremeExponents(String price) {
        assertThatThrownBy(() -> validatePrice(price)).isInstanceOf(InvalidProductInputException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.0001", "999999999999999.9999", "1.23000", "0e2147483647"})
    void shouldAcceptExactlyRepresentablePricesIncludingRedundantZeros(String price) {
        assertThatCode(() -> validatePrice(price)).doesNotThrowAnyException();
    }

    private void validatePrice(String price) {
        ProductInputValidation.validate(UUID.randomUUID(), "BOOK-1", "Book", "book", new BigDecimal(price), "USD");
    }
}
