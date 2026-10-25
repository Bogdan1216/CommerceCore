package com.commercecore.order.application;

import java.util.Objects;
import java.util.UUID;

import com.commercecore.order.domain.InvalidOrderInputException;
import com.commercecore.order.domain.OrderStatus;
import com.commercecore.order.infrastructure.persistence.Order;
import com.commercecore.order.infrastructure.persistence.OrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MarkOrderPaidService {
    private final OrderRepository orders;

    public MarkOrderPaidService(OrderRepository orders) {
        this.orders = orders;
    }

    @Transactional
    public void markPaid(UUID orderId, UUID checkoutId) {
        if (orderId == null || checkoutId == null) {
            throw new InvalidOrderInputException("Order and checkout IDs are required");
        }
        Order order = orders.findByIdForUpdate(orderId).orElseThrow(() -> new OrderNotFoundException(orderId));
        if (!Objects.equals(order.getCheckoutId(), checkoutId)) {
            throw new OrderIdentityConflictException();
        }
        if (order.getStatus() != OrderStatus.PAID) {
            order.markPaid();
            orders.saveAndFlush(order);
        }
    }
}
