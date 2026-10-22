package com.commercecore.catalog.application;

import com.commercecore.catalog.infrastructure.persistence.Category;
import com.commercecore.catalog.infrastructure.persistence.CategoryRepository;
import com.commercecore.catalog.infrastructure.persistence.Product;
import com.commercecore.catalog.infrastructure.persistence.ProductRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UpdateProductService {

    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;

    public UpdateProductService(ProductRepository productRepository, CategoryRepository categoryRepository) {
        this.productRepository = productRepository;
        this.categoryRepository = categoryRepository;
    }

    @Transactional
    public Product update(UpdateProductCommand command) {
        if (command == null || command.id() == null) {
            throw new InvalidProductInputException("Update product command and ID are required");
        }
        ProductInputValidation.validate(command.categoryId(), command.sku(), command.name(), command.slug(),
                command.price(), command.currency());
        Product product = productRepository.findById(command.id())
                .orElseThrow(() -> new ProductNotFoundException(command.id()));
        Category category = categoryRepository.findById(command.categoryId())
                .orElseThrow(() -> new CategoryNotFoundException(command.categoryId()));
        productRepository.findBySku(command.sku())
                .filter(owner -> !owner.getId().equals(product.getId()))
                .ifPresent(owner -> {
                    throw new DuplicateProductSkuException(command.sku());
                });
        productRepository.findBySlug(command.slug())
                .filter(owner -> !owner.getId().equals(product.getId()))
                .ifPresent(owner -> {
                    throw new DuplicateProductSlugException(command.slug());
                });

        product.update(category, command.sku(), command.name(), command.slug(), command.description(),
                command.price(), command.currency());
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
