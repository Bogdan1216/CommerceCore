package com.commercecore.inventory.api;

import java.net.URI;
import java.util.UUID;

import com.commercecore.inventory.application.AdjustStockCommand;
import com.commercecore.inventory.application.AdjustStockService;
import com.commercecore.inventory.application.GetInventoryItemService;
import com.commercecore.inventory.application.InitializeInventoryItemCommand;
import com.commercecore.inventory.application.InitializeInventoryItemService;
import com.commercecore.inventory.infrastructure.persistence.InventoryItem;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/inventory-items")
public class InventoryItemController {

    private final InitializeInventoryItemService initializeInventoryItemService;
    private final GetInventoryItemService getInventoryItemService;
    private final AdjustStockService adjustStockService;

    public InventoryItemController(InitializeInventoryItemService initializeInventoryItemService,
                                   GetInventoryItemService getInventoryItemService, AdjustStockService adjustStockService) {
        this.initializeInventoryItemService = initializeInventoryItemService;
        this.getInventoryItemService = getInventoryItemService;
        this.adjustStockService = adjustStockService;
    }

    @PostMapping
    public ResponseEntity<InventoryItemResponse> initialize(@Valid @RequestBody InitializeInventoryItemRequest request) {
        InventoryItem item = initializeInventoryItemService.initialize(
                new InitializeInventoryItemCommand(request.productId(), request.initialOnHandQuantity()));
        return ResponseEntity.created(URI.create("/api/v1/inventory-items/" + item.getProductId())).body(toResponse(item));
    }

    @GetMapping("/{productId}")
    public InventoryItemResponse get(@PathVariable("productId") UUID productId) {
        return toResponse(getInventoryItemService.get(productId));
    }

    @PostMapping("/{productId}/adjustments")
    public InventoryItemResponse adjust(@PathVariable("productId") UUID productId,
                                        @Valid @RequestBody AdjustStockRequest request) {
        return toResponse(adjustStockService.adjust(new AdjustStockCommand(productId, request.delta())));
    }

    private InventoryItemResponse toResponse(InventoryItem item) {
        return new InventoryItemResponse(item.getId(), item.getProductId(), item.getOnHandQuantity(),
                item.getReservedQuantity(), item.getOnHandQuantity() - item.getReservedQuantity(),
                item.getCreatedAt(), item.getUpdatedAt());
    }
}
