package com.commercecore.catalog.api;

import java.util.UUID;

import com.commercecore.catalog.application.CreateCategoryCommand;
import com.commercecore.catalog.application.CreateCategoryService;
import com.commercecore.catalog.application.DeleteCategoryService;
import com.commercecore.catalog.application.GetCategoryByIdService;
import com.commercecore.catalog.application.ListCategoriesService;
import com.commercecore.catalog.application.UpdateCategoryCommand;
import com.commercecore.catalog.application.UpdateCategoryService;
import com.commercecore.catalog.infrastructure.persistence.Category;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/categories")
public class CategoryController {

    private final CreateCategoryService createCategoryService;
    private final GetCategoryByIdService getCategoryByIdService;
    private final ListCategoriesService listCategoriesService;
    private final UpdateCategoryService updateCategoryService;
    private final DeleteCategoryService deleteCategoryService;

    public CategoryController(CreateCategoryService createCategoryService,
                              GetCategoryByIdService getCategoryByIdService,
                              ListCategoriesService listCategoriesService,
                              UpdateCategoryService updateCategoryService,
                              DeleteCategoryService deleteCategoryService) {
        this.createCategoryService = createCategoryService;
        this.getCategoryByIdService = getCategoryByIdService;
        this.listCategoriesService = listCategoriesService;
        this.updateCategoryService = updateCategoryService;
        this.deleteCategoryService = deleteCategoryService;
    }

    @PostMapping
    public ResponseEntity<CategoryResponse> create(@Valid @RequestBody CreateCategoryRequest request) {
        Category category = createCategoryService.create(new CreateCategoryCommand(request.name(), request.slug()));
        CategoryResponse response = new CategoryResponse(category.getId(), category.getName(), category.getSlug(),
                category.getCreatedAt(), category.getUpdatedAt());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable("id") UUID id) {
        deleteCategoryService.delete(id);
    }

    @PutMapping("/{id}")
    public CategoryResponse update(@PathVariable("id") UUID id,
                                   @Valid @RequestBody UpdateCategoryRequest request) {
        Category category = updateCategoryService.update(new UpdateCategoryCommand(id, request.name(), request.slug()));
        return new CategoryResponse(category.getId(), category.getName(), category.getSlug(),
                category.getCreatedAt(), category.getUpdatedAt());
    }

    @GetMapping("/{id}")
    public CategoryResponse getById(@PathVariable("id") UUID id) {
        Category category = getCategoryByIdService.get(id);
        return new CategoryResponse(category.getId(), category.getName(), category.getSlug(),
                category.getCreatedAt(), category.getUpdatedAt());
    }

    @GetMapping
    public CatalogPageResponse<CategoryResponse> list(@RequestParam(defaultValue = "0") int page,
                                                      @RequestParam(defaultValue = "20") int size) {
        return CatalogPageResponse.from(listCategoriesService.list(page, size)
                .map(category -> new CategoryResponse(category.getId(), category.getName(), category.getSlug(),
                        category.getCreatedAt(), category.getUpdatedAt())));
    }
}
