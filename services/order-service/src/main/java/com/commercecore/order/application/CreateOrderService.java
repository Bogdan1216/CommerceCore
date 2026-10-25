package com.commercecore.order.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.commercecore.order.domain.InvalidOrderInputException;
import com.commercecore.order.infrastructure.persistence.Order;
import com.commercecore.order.infrastructure.persistence.OrderItem;
import com.commercecore.order.infrastructure.persistence.OrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CreateOrderService {

    private final OrderRepository orderRepository;

    public CreateOrderService(OrderRepository orderRepository) {
        this.orderRepository = orderRepository;
    }

    @Transactional
    public Order create(CreateOrderCommand command) {
        return create(UUID.randomUUID(), null, command);
    }

    Order create(UUID orderId, UUID checkoutId, CreateOrderCommand command) {
        if (command == null || command.customerId() == null || command.items() == null) {
            throw new InvalidOrderInputException("Order command and item snapshots are required");
        }
        Instant now = Instant.now();
        List<OrderItem> items = command.items().stream().map(item -> {
            if (item == null) {
                throw new InvalidOrderInputException("Order item snapshots must not be null");
            }
            return new OrderItem(UUID.randomUUID(), item.productId(), item.productName(), item.unitPrice(),
                    item.quantity(), now);
        }).toList();
        return orderRepository.saveAndFlush(new Order(command.customerId(), orderId, checkoutId, command.currency(), items, now, now));
    }
}
