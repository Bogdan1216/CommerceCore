package com.commercecore.order.application;

import java.util.UUID;

import com.commercecore.order.domain.InvalidOrderInputException;
import com.commercecore.order.infrastructure.persistence.Order;
import com.commercecore.order.infrastructure.persistence.OrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CancelOrderService {

    private final OrderRepository orderRepository;
    private final GetOrderService getOrderService;

    public CancelOrderService(OrderRepository orderRepository, GetOrderService getOrderService) {
        this.orderRepository = orderRepository;
        this.getOrderService = getOrderService;
    }

    @Transactional
    public Order cancel(UUID orderId, UUID customerId) {
        if (orderId == null) {
            throw new InvalidOrderInputException("Order ID is required");
        }
        Order order = orderRepository.findByIdForUpdate(orderId).orElseThrow(() -> new OrderNotFoundException(orderId));
        if (!order.getCustomerId().equals(customerId)) {
            throw new OrderNotFoundException(orderId);
        }
        order.cancel();
        orderRepository.saveAndFlush(order);
        return getOrderService.getInternal(orderId);
    }
}
