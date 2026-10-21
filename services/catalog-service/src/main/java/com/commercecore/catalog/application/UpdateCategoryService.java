package com.commercecore.catalog.application;

import com.commercecore.catalog.infrastructure.persistence.Category;
import com.commercecore.catalog.infrastructure.persistence.CategoryRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UpdateCategoryService {

    private final CategoryRepository categoryRepository;

    public UpdateCategoryService(CategoryRepository categoryRepository) {
        this.categoryRepository = categoryRepository;
    }

    @Transactional
    public Category update(UpdateCategoryCommand command) {
        if (command == null || command.id() == null) {
            throw new InvalidCategoryInputException("Update category command and ID are required");
        }
        CategoryInputValidation.validate(command.name(), command.slug());
        Category category = categoryRepository.findById(command.id())
                .orElseThrow(() -> new CategoryNotFoundException(command.id()));

        categoryRepository.findBySlug(command.slug())
                .filter(owner -> !owner.getId().equals(category.getId()))
                .ifPresent(owner -> {
                    throw new DuplicateCategorySlugException(command.slug());
                });

        category.update(command.name(), command.slug());
        try {
            // Flush here so concurrent slug conflicts are translated before transaction completion.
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
