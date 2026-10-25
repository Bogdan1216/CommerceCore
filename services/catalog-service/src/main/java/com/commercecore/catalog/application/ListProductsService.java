package com.commercecore.catalog.application;

import java.util.UUID;

import com.commercecore.catalog.infrastructure.persistence.Product;
import com.commercecore.catalog.infrastructure.persistence.ProductRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ListProductsService {

    private final ProductRepository productRepository;

    public ListProductsService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    @Transactional(readOnly = true)
    public Page<Product> list(UUID categoryId, int page, int size) {
        Pageable pagination = new CatalogPageRequest(page, size).toPageable();
        if (categoryId == null) {
            return productRepository.findAllByOrderByNameAscIdAsc(pagination);
        }
        return productRepository.findAllByCategoryIdOrderByNameAscIdAsc(categoryId, pagination);
    }
}
