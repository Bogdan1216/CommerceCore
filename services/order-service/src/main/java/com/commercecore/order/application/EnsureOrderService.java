package com.commercecore.order.application;

import java.util.Objects;
import java.util.UUID;

import com.commercecore.order.domain.InvalidOrderInputException;
import com.commercecore.order.infrastructure.persistence.Order;
import com.commercecore.order.infrastructure.persistence.OrderRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EnsureOrderService {
    private final JdbcTemplate jdbc;
    private final OrderRepository orders;
    private final CreateOrderService creator;

    public EnsureOrderService(JdbcTemplate jdbc, OrderRepository orders, CreateOrderService creator) {
        this.jdbc = jdbc;
        this.orders = orders;
        this.creator = creator;
    }

    @Transactional
    public Order ensure(UUID orderId, UUID checkoutId, CreateOrderCommand command) {
        if (orderId == null || checkoutId == null || command == null || command.customerId() == null || command.items() == null) {
            throw new InvalidOrderInputException("Order identity, checkout identity and snapshots are required");
        }
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", row -> { }, "checkout:" + checkoutId);
        if (jdbc.queryForObject("SELECT count(*) FROM orders.orders WHERE checkout_id = ? AND id <> ?",
                Long.class, checkoutId, orderId) != 0) {
            throw new OrderIdentityConflictException();
        }
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", row -> { }, orderId.toString());
        Order existing = orders.findWithItemsById(orderId).orElse(null);
        if (existing == null) {
            return creator.create(orderId, checkoutId, command);
        }
        boolean same = existing.getCustomerId().equals(command.customerId())
                && Objects.equals(existing.getCheckoutId(), checkoutId)
                && existing.getCurrency().equals(command.currency())
                && existing.getItems().size() == command.items().size()
                && command.items().stream().allMatch(request -> request != null
                    && existing.getItems().stream().anyMatch(item -> item.getProductId().equals(request.productId())
                        && item.getProductName().equals(request.productName())
                        && request.unitPrice() != null && item.getUnitPrice().compareTo(request.unitPrice()) == 0
                        && item.getQuantity() == request.quantity()))
                && command.items().stream().map(CreateOrderItemCommand::productId).distinct().count()
                    == command.items().size();
        if (!same) {
            throw new OrderIdentityConflictException();
        }
        return existing;
    }
}
