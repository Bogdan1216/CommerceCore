package com.commercecore.cart.application;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.commercecore.cart.domain.CartConsumptionConflictException;
import com.commercecore.cart.infrastructure.persistence.Cart;
import com.commercecore.cart.infrastructure.persistence.CartRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ConsumeCheckoutCartService {
    public record PurchasedItem(UUID productId, int quantity) { }
    private final JdbcTemplate jdbc;
    private final CartRepository carts;
    private final GetCartService reader;

    public ConsumeCheckoutCartService(JdbcTemplate jdbc, CartRepository carts, GetCartService reader) {
        this.jdbc = jdbc;
        this.carts = carts;
        this.reader = reader;
    }

    @Transactional
    public void consume(UUID cartId, UUID checkoutId, List<PurchasedItem> purchased) {
        Map<UUID, Integer> quantities = quantities(cartId, checkoutId, purchased);
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", row -> { }, checkoutId.toString());
        List<UUID> consumedCarts = jdbc.queryForList(
                "SELECT cart_id FROM cart.cart_consumptions WHERE checkout_id = ?", UUID.class, checkoutId);
        if (!consumedCarts.isEmpty()) {
            Map<UUID, Integer> recorded = new HashMap<>();
            jdbc.query("SELECT product_id, quantity FROM cart.cart_consumption_lines WHERE checkout_id = ?",
                    row -> { recorded.put(row.getObject("product_id", UUID.class), row.getInt("quantity")); }, checkoutId);
            if (!consumedCarts.getFirst().equals(cartId) || !recorded.equals(quantities)) {
                throw new CartConsumptionConflictException();
            }
            return;
        }
        Cart cart = reader.getForUpdateInternal(cartId);
        quantities.forEach(cart::consumePurchasedQuantity);
        carts.saveAndFlush(cart);
        jdbc.update("INSERT INTO cart.cart_consumptions(checkout_id, cart_id) VALUES (?, ?)", checkoutId, cartId);
        quantities.forEach((productId, quantity) -> jdbc.update(
                "INSERT INTO cart.cart_consumption_lines(checkout_id, product_id, quantity) VALUES (?, ?, ?)",
                checkoutId, productId, quantity));
    }

    private Map<UUID, Integer> quantities(UUID cartId, UUID checkoutId, List<PurchasedItem> purchased) {
        if (cartId == null || checkoutId == null || purchased == null || purchased.isEmpty()) {
            throw new InvalidCartInputException("Cart, checkout and purchased quantities are required");
        }
        Map<UUID, Integer> quantities = new HashMap<>();
        for (PurchasedItem item : purchased) {
            if (item == null || item.productId() == null || item.quantity() <= 0
                    || quantities.putIfAbsent(item.productId(), item.quantity()) != null) {
                throw new InvalidCartInputException("Purchased items must have unique product IDs and positive quantities");
            }
        }
        return quantities;
    }
}
