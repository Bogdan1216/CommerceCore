package com.commercecore.cart.api;

import java.util.List;
import java.util.UUID;

import com.commercecore.cart.application.ConsumeCheckoutCartService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class InternalCartConsumptionController {
    public record PurchasedItem(UUID productId, int quantity, UUID revision) { }
    private final ConsumeCheckoutCartService service;

    public InternalCartConsumptionController(ConsumeCheckoutCartService service) {
        this.service = service;
    }

    @PutMapping("/internal/v1/carts/{cartId}/consumptions/{checkoutId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void consume(@PathVariable UUID cartId, @PathVariable UUID checkoutId,
            @RequestBody List<PurchasedItem> items) {
        service.consume(cartId, checkoutId, items.stream().map(item ->
                item == null ? null : new ConsumeCheckoutCartService.PurchasedItem(item.productId(), item.quantity(), item.revision())).toList());
    }
}
