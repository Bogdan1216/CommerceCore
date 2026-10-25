package com.commercecore.catalog.application;

import org.springframework.data.domain.PageRequest;

record CatalogPageRequest(int page, int size) {
    CatalogPageRequest {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new InvalidPaginationException();
        }
    }

    PageRequest toPageable() {
        return PageRequest.of(page, size);
    }
}
