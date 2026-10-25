package com.commercecore.order.api;

import java.util.UUID;

import com.commercecore.order.application.MarkOrderPaidService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class InternalOrderPaymentController {
    public record Request(UUID checkoutId) { }
    private final MarkOrderPaidService service;

    public InternalOrderPaymentController(MarkOrderPaidService service) {
        this.service = service;
    }

    @PutMapping("/internal/v1/orders/{orderId}/paid")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markPaid(@PathVariable UUID orderId, @RequestBody Request request) {
        service.markPaid(orderId, request.checkoutId());
    }
}
