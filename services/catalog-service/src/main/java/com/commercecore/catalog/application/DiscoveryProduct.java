package com.commercecore.catalog.application;

import java.math.BigDecimal;
import java.util.UUID;

/** Public Catalog facts, projected inside a read-only transaction. */
public record DiscoveryProduct(UUID id, UUID categoryId, String categoryName, String sku, String name,
        String slug, String description, BigDecimal price, String currency) { }
