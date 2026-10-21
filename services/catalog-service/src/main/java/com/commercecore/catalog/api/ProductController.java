package com.commercecore.catalog.api;

import java.util.UUID;

import com.commercecore.catalog.application.CreateProductCommand;
import com.commercecore.catalog.application.CreateProductService;
import com.commercecore.catalog.application.GetProductByIdService;
import com.commercecore.catalog.infrastructure.persistence.Product;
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
@RequestMapping("/api/products")
public class ProductController {

    private final CreateProductService createProductService;
    private final GetProductByIdService getProductByIdService;

    public ProductController(CreateProductService createProductService, GetProductByIdService getProductByIdService) {
        this.createProductService = createProductService;
        this.getProductByIdService = getProductByIdService;
    }

    @GetMapping("/{id}")
    public ProductResponse getById(@PathVariable("id") UUID id) {
        Product product = getProductByIdService.get(id);
        return new ProductResponse(product.getId(), product.getCategory().getId(), product.getSku(), product.getName(),
                product.getSlug(), product.getDescription(), product.getPrice(), product.getCurrency(),
                product.getCreatedAt(), product.getUpdatedAt());
    }

    @PostMapping
    public ResponseEntity<ProductResponse> create(@Valid @RequestBody CreateProductRequest request) {
        Product product = createProductService.create(new CreateProductCommand(request.categoryId(), request.sku(),
                request.name(), request.slug(), request.description(), request.price(), request.currency()));
        ProductResponse response = new ProductResponse(product.getId(), product.getCategory().getId(), product.getSku(),
                product.getName(), product.getSlug(), product.getDescription(), product.getPrice(), product.getCurrency(),
                product.getCreatedAt(), product.getUpdatedAt());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }
}
