package com.commercecore.catalog.api;

import java.util.List;
import java.util.UUID;

import com.commercecore.catalog.application.CreateCategoryCommand;
import com.commercecore.catalog.application.CreateCategoryService;
import com.commercecore.catalog.application.GetCategoryByIdService;
import com.commercecore.catalog.application.ListCategoriesService;
import com.commercecore.catalog.infrastructure.persistence.Category;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/categories")
public class CategoryController {

    private final CreateCategoryService createCategoryService;
    private final GetCategoryByIdService getCategoryByIdService;
    private final ListCategoriesService listCategoriesService;

    public CategoryController(CreateCategoryService createCategoryService,
                              GetCategoryByIdService getCategoryByIdService,
                              ListCategoriesService listCategoriesService) {
        this.createCategoryService = createCategoryService;
        this.getCategoryByIdService = getCategoryByIdService;
        this.listCategoriesService = listCategoriesService;
    }

    @PostMapping
    public ResponseEntity<CategoryResponse> create(@Valid @RequestBody CreateCategoryRequest request) {
        Category category = createCategoryService.create(new CreateCategoryCommand(request.name(), request.slug()));
        CategoryResponse response = new CategoryResponse(category.getId(), category.getName(), category.getSlug(),
                category.getCreatedAt(), category.getUpdatedAt());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/{id}")
    public CategoryResponse getById(@PathVariable("id") UUID id) {
        Category category = getCategoryByIdService.get(id);
        return new CategoryResponse(category.getId(), category.getName(), category.getSlug(),
                category.getCreatedAt(), category.getUpdatedAt());
    }

    @GetMapping
    public List<CategoryResponse> list() {
        return listCategoriesService.list().stream()
                .map(category -> new CategoryResponse(category.getId(), category.getName(), category.getSlug(),
                        category.getCreatedAt(), category.getUpdatedAt()))
                .toList();
    }
}
