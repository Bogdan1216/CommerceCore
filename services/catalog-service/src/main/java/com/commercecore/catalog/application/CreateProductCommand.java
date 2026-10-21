package com.commercecore.catalog.application;

import java.math.BigDecimal;
import java.util.UUID;

public record CreateProductCommand(UUID categoryId, String sku, String name, String slug,
                                   String description, BigDecimal price, String currency) {
}
