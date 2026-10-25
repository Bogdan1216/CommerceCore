package com.commercecore.order.api;

import java.util.List;
import java.util.UUID;

import com.commercecore.order.application.CreateOrderCommand;
import com.commercecore.order.application.CreateOrderItemCommand;
import com.commercecore.order.application.EnsureOrderService;
import com.commercecore.order.infrastructure.persistence.Order;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1/orders")
public class InternalOrderController {
    public record Request(UUID customerId, UUID checkoutId, String currency, List<CreateOrderItemCommand> items) { }
    public record Result(UUID orderId) { }

    private final EnsureOrderService service;

    public InternalOrderController(EnsureOrderService service) {
        this.service = service;
    }

    @PutMapping("/{orderId}")
    public Result ensure(@PathVariable UUID orderId, @RequestBody Request request) {
        Order order = service.ensure(orderId, request.checkoutId(),
                new CreateOrderCommand(request.customerId(), request.currency(), request.items()));
        return new Result(order.getId());
    }
}
