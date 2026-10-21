package com.commercecore.catalog.application;

import java.time.Instant;
import java.util.UUID;

import com.commercecore.catalog.infrastructure.persistence.Category;
import com.commercecore.catalog.infrastructure.persistence.CategoryRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CreateCategoryService {

    private final CategoryRepository categoryRepository;

    public CreateCategoryService(CategoryRepository categoryRepository) {
        this.categoryRepository = categoryRepository;
    }

    @Transactional
    public Category create(CreateCategoryCommand command) {
        if (command == null) {
            throw new InvalidCategoryInputException("Create category command is required");
        }
        CategoryInputValidation.validate(command.name(), command.slug());

        if (categoryRepository.findBySlug(command.slug()).isPresent()) {
            throw new DuplicateCategorySlugException(command.slug());
        }

        Instant now = Instant.now();
        Category category = new Category(UUID.randomUUID(), command.name(), command.slug(), now, now);
        try {
            // Flush inside this boundary so concurrent slug conflicts receive the same exception.
            return categoryRepository.saveAndFlush(category);
        } catch (DataIntegrityViolationException exception) {
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause instanceof ConstraintViolationException violation
                        && "uq_categories_slug".equals(violation.getConstraintName())) {
                    throw new DuplicateCategorySlugException(command.slug(), exception);
                }
            }
            throw exception;
        }
    }
}
