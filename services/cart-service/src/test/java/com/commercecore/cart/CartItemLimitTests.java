package com.commercecore.cart;

import java.time.Instant;
import java.util.UUID;

import com.commercecore.cart.domain.CartItemLimitExceededException;
import com.commercecore.cart.infrastructure.persistence.Cart;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CartItemLimitTests {
    @Test
    void shouldBoundDistinctProductsWithoutBlockingQuantityChanges() {
        Instant created = Instant.parse("2026-01-01T00:00:00Z");
        Cart cart = new Cart(UUID.randomUUID(), UUID.randomUUID(), created, created);
        for (int index = 0; index < 100; index++) {
            cart.addItem(new UUID(0, index + 1), 1);
        }
        Instant updated = cart.getUpdatedAt();

        assertThatThrownBy(() -> cart.addItem(new UUID(0, 101), 1))
                .isInstanceOf(CartItemLimitExceededException.class);
        assertThat(cart.getItems()).hasSize(100);
        assertThat(cart.getUpdatedAt()).isEqualTo(updated);

        cart.addItem(new UUID(0, 1), 2);
        assertThat(cart.getItems()).hasSize(100);
        assertThat(cart.getItems().stream().filter(item -> item.getProductId().equals(new UUID(0, 1)))
                .findFirst().orElseThrow().getQuantity()).isEqualTo(3);
        assertThat(cart.getCreatedAt()).isEqualTo(created);
    }
}
