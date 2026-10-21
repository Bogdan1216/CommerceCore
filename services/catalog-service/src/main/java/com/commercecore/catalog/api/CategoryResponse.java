package com.commercecore.catalog.api;

import java.time.Instant;
import java.util.UUID;

public record CategoryResponse(UUID id, String name, String slug, Instant createdAt, Instant updatedAt) {
}
