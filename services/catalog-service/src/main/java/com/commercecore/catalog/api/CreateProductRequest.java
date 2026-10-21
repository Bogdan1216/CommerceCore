package com.commercecore.catalog.api;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateProductRequest(
        @NotNull UUID categoryId,
        @NotBlank @Size(max = 64) String sku,
        @NotBlank @Size(max = 180) String name,
        @NotBlank @Size(max = 200) String slug,
        String description,
        @NotNull @DecimalMin("0") BigDecimal price,
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency) {
}
