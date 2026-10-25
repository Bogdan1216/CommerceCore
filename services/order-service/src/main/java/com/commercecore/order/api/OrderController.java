package com.commercecore.order.api;

import java.util.UUID;

import com.commercecore.order.application.CancelOrderService;
import com.commercecore.order.application.GetOrderService;
import com.commercecore.order.infrastructure.persistence.Order;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
public class OrderController {

    private final GetOrderService getOrderService;
    private final CancelOrderService cancelOrderService;

    public OrderController(GetOrderService getOrderService, CancelOrderService cancelOrderService) {
        this.getOrderService = getOrderService;
        this.cancelOrderService = cancelOrderService;
    }

    @GetMapping("/{orderId}")
    public OrderResponse get(@PathVariable("orderId") UUID orderId, @AuthenticationPrincipal Jwt jwt) {
        return toResponse(getOrderService.getForCustomer(orderId, UUID.fromString(jwt.getSubject())));
    }

    @PostMapping("/{orderId}/cancel")
    public OrderResponse cancel(@PathVariable("orderId") UUID orderId, @AuthenticationPrincipal Jwt jwt) {
        return toResponse(cancelOrderService.cancel(orderId, UUID.fromString(jwt.getSubject())));
    }

    private OrderResponse toResponse(Order order) {
        return new OrderResponse(order.getId(), order.getStatus(), order.getCurrency(), order.getItems().stream()
                .map(item -> new OrderItemResponse(item.getProductId(), item.getProductName(), item.getUnitPrice(),
                        item.getQuantity(), item.getLineTotal())).toList(),
                order.getTotalAmount(), order.getCreatedAt(), order.getUpdatedAt());
    }
}
