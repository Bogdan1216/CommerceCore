package com.commercecore.catalog.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record ProductResponse(UUID id, UUID categoryId, String sku, String name, String slug,
                              String description, BigDecimal price, String currency,
                              Instant createdAt, Instant updatedAt) {
}
