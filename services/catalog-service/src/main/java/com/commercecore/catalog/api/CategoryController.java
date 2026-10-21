package com.commercecore.catalog.api;

import com.commercecore.catalog.application.CreateCategoryCommand;
import com.commercecore.catalog.application.CreateCategoryService;
import com.commercecore.catalog.infrastructure.persistence.Category;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/categories")
public class CategoryController {

    private final CreateCategoryService createCategoryService;

    public CategoryController(CreateCategoryService createCategoryService) {
        this.createCategoryService = createCategoryService;
    }

    @PostMapping
    public ResponseEntity<CategoryResponse> create(@Valid @RequestBody CreateCategoryRequest request) {
        Category category = createCategoryService.create(new CreateCategoryCommand(request.name(), request.slug()));
        CategoryResponse response = new CategoryResponse(category.getId(), category.getName(), category.getSlug(),
                category.getCreatedAt(), category.getUpdatedAt());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }
}
