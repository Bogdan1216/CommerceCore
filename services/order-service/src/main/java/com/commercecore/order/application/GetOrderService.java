package com.commercecore.order.application;

import java.util.UUID;

import com.commercecore.order.domain.InvalidOrderInputException;
import com.commercecore.order.infrastructure.persistence.Order;
import com.commercecore.order.infrastructure.persistence.OrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GetOrderService {

    private final OrderRepository orderRepository;

    public GetOrderService(OrderRepository orderRepository) {
        this.orderRepository = orderRepository;
    }

    @Transactional(readOnly = true)
    public Order getForCustomer(UUID orderId, UUID customerId) {
        Order order = getInternal(orderId);
        if (!order.getCustomerId().equals(customerId)) {
            throw new OrderNotFoundException(orderId);
        }
        return order;
    }

    @Transactional(readOnly = true)
    public Order getInternal(UUID orderId) {
        if (orderId == null) {
            throw new InvalidOrderInputException("Order ID is required");
        }
        return orderRepository.findWithItemsById(orderId).orElseThrow(() -> new OrderNotFoundException(orderId));
    }
}
