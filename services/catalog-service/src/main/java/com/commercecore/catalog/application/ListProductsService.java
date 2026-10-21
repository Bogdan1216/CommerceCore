package com.commercecore.catalog.application;

import java.util.List;
import java.util.UUID;

import com.commercecore.catalog.infrastructure.persistence.Product;
import com.commercecore.catalog.infrastructure.persistence.ProductRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ListProductsService {

    private final ProductRepository productRepository;

    public ListProductsService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    @Transactional(readOnly = true)
    public List<Product> list(UUID categoryId) {
        if (categoryId == null) {
            return productRepository.findAllByOrderByNameAscIdAsc();
        }
        return productRepository.findAllByCategoryIdOrderByNameAscIdAsc(categoryId);
    }
}
