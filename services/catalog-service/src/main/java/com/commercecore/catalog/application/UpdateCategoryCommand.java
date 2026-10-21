package com.commercecore.catalog.application;

import java.util.UUID;

public record UpdateCategoryCommand(UUID id, String name, String slug) {
}
