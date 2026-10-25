package com.commercecore.checkout.api;

import java.util.UUID;

import com.commercecore.checkout.application.FulfillCheckoutService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class InternalCheckoutFulfillmentController {
    public record Request(@NotNull UUID paymentAttemptId, @NotNull UUID orderId) { }
    private final FulfillCheckoutService service;

    public InternalCheckoutFulfillmentController(FulfillCheckoutService service) {
        this.service = service;
    }

    @PutMapping("/internal/v1/checkouts/{checkoutId}/payment-succeeded")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void succeeded(@PathVariable UUID checkoutId, @Valid @RequestBody Request request) {
        service.fulfill(checkoutId, request.paymentAttemptId(), request.orderId());
    }
}
