package com.commercecore.catalog.application;

import com.commercecore.catalog.infrastructure.persistence.Category;
import com.commercecore.catalog.infrastructure.persistence.CategoryRepository;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ListCategoriesService {

    private final CategoryRepository categoryRepository;

    public ListCategoriesService(CategoryRepository categoryRepository) {
        this.categoryRepository = categoryRepository;
    }

    @Transactional(readOnly = true)
    public Page<Category> list(int page, int size) {
        return categoryRepository.findAllByOrderByNameAscIdAsc(new CatalogPageRequest(page, size).toPageable());
    }
}
