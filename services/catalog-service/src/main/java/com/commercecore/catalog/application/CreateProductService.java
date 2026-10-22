package com.commercecore.catalog.application;

import java.time.Instant;
import java.util.UUID;

import com.commercecore.catalog.infrastructure.persistence.Category;
import com.commercecore.catalog.infrastructure.persistence.CategoryRepository;
import com.commercecore.catalog.infrastructure.persistence.Product;
import com.commercecore.catalog.infrastructure.persistence.ProductRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CreateProductService {

    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;

    public CreateProductService(ProductRepository productRepository, CategoryRepository categoryRepository) {
        this.productRepository = productRepository;
        this.categoryRepository = categoryRepository;
    }

    @Transactional
    public Product create(CreateProductCommand command) {
        if (command == null || command.categoryId() == null) {
            throw new InvalidProductInputException("Create product command and category ID are required");
        }
        ProductInputValidation.validate(command.categoryId(), command.sku(), command.name(), command.slug(),
                command.price(), command.currency());
        Category category = categoryRepository.findById(command.categoryId())
                .orElseThrow(() -> new CategoryNotFoundException(command.categoryId()));
        if (productRepository.existsBySku(command.sku())) {
            throw new DuplicateProductSkuException(command.sku());
        }
        if (productRepository.existsBySlug(command.slug())) {
            throw new DuplicateProductSlugException(command.slug());
        }

        Instant now = Instant.now();
        Product product = new Product(UUID.randomUUID(), category, command.sku(), command.name(), command.slug(),
                command.description(), command.price(), command.currency(), now, now);
        try {
            // Flush here so concurrent unique-constraint conflicts receive application exceptions.
            return productRepository.saveAndFlush(product);
        } catch (DataIntegrityViolationException exception) {
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause instanceof ConstraintViolationException violation) {
                    if ("uq_products_sku".equals(violation.getConstraintName())) {
                        throw new DuplicateProductSkuException(command.sku(), exception);
                    }
                    if ("uq_products_slug".equals(violation.getConstraintName())) {
                        throw new DuplicateProductSlugException(command.slug(), exception);
                    }
                }
            }
            throw exception;
        }
    }
}
