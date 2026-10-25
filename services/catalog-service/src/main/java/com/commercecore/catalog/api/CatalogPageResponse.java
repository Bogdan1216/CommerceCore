package com.commercecore.catalog.api;

import java.util.List;

import org.springframework.data.domain.Page;

public record CatalogPageResponse<T>(List<T> items, int page, int size, long totalElements, int totalPages) {
    public CatalogPageResponse {
        items = List.copyOf(items);
    }

    public static <T> CatalogPageResponse<T> from(Page<T> page) {
        return new CatalogPageResponse<>(page.getContent(), page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages());
    }
}
