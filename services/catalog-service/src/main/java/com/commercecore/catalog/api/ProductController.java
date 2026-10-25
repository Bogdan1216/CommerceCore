package com.commercecore.catalog.api;

import java.util.UUID;

import com.commercecore.catalog.application.CreateProductCommand;
import com.commercecore.catalog.application.CreateProductService;
import com.commercecore.catalog.application.DeleteProductService;
import com.commercecore.catalog.application.GetProductByIdService;
import com.commercecore.catalog.application.ListProductsService;
import com.commercecore.catalog.application.UpdateProductCommand;
import com.commercecore.catalog.application.UpdateProductService;
import com.commercecore.catalog.infrastructure.persistence.Product;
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
@RequestMapping("/api/v1/products")
public class ProductController {

    private final CreateProductService createProductService;
    private final GetProductByIdService getProductByIdService;
    private final ListProductsService listProductsService;
    private final UpdateProductService updateProductService;
    private final DeleteProductService deleteProductService;

    public ProductController(CreateProductService createProductService, GetProductByIdService getProductByIdService,
                             ListProductsService listProductsService, UpdateProductService updateProductService,
                             DeleteProductService deleteProductService) {
        this.createProductService = createProductService;
        this.getProductByIdService = getProductByIdService;
        this.listProductsService = listProductsService;
        this.updateProductService = updateProductService;
        this.deleteProductService = deleteProductService;
    }

    @GetMapping
    public CatalogPageResponse<ProductResponse> list(@RequestParam(name = "categoryId", required = false) UUID categoryId,
                                                    @RequestParam(defaultValue = "0") int page,
                                                    @RequestParam(defaultValue = "20") int size) {
        return CatalogPageResponse.from(listProductsService.list(categoryId, page, size).map(this::toResponse));
    }

    @GetMapping("/{id}")
    public ProductResponse getById(@PathVariable("id") UUID id) {
        Product product = getProductByIdService.get(id);
        return toResponse(product);
    }

    @PostMapping
    public ResponseEntity<ProductResponse> create(@Valid @RequestBody CreateProductRequest request) {
        Product product = createProductService.create(new CreateProductCommand(request.categoryId(), request.sku(),
                request.name(), request.slug(), request.description(), request.price(), request.currency()));
        return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(product));
    }

    @PutMapping("/{id}")
    public ProductResponse update(@PathVariable("id") UUID id,
                                  @Valid @RequestBody UpdateProductRequest request) {
        Product product = updateProductService.update(new UpdateProductCommand(id, request.categoryId(), request.sku(),
                request.name(), request.slug(), request.description(), request.price(), request.currency()));
        return toResponse(product);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable("id") UUID id) {
        deleteProductService.delete(id);
    }

    private ProductResponse toResponse(Product product) {
        return new ProductResponse(product.getId(), product.getCategory().getId(), product.getSku(), product.getName(),
                product.getSlug(), product.getDescription(), product.getPrice(), product.getCurrency(),
                product.getCreatedAt(), product.getUpdatedAt());
    }
}
