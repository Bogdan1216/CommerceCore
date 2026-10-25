package com.commercecore.cart.application;

import java.util.UUID;

import com.commercecore.cart.infrastructure.persistence.Cart;
import com.commercecore.cart.infrastructure.persistence.CartRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GetCartService {

    private final CartRepository cartRepository;

    public GetCartService(CartRepository cartRepository) {
        this.cartRepository = cartRepository;
    }

    @Transactional(readOnly = true)
    public Cart getForCustomer(UUID cartId, UUID customerId) {
        Cart cart = getInternal(cartId);
        requireOwner(cart, customerId);
        return cart;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Cart getForCustomerUpdate(UUID cartId, UUID customerId) {
        Cart cart = getForUpdateInternal(cartId);
        requireOwner(cart, customerId);
        return cart;
    }

    private void requireOwner(Cart cart, UUID customerId) {
        if (!cart.getOwnerUserId().equals(customerId)) {
            throw new CartNotFoundException(cart.getId());
        }
    }

    @Transactional(readOnly = true)
    public Cart getInternal(UUID cartId) {
        if (cartId == null) {
            throw new InvalidCartInputException("Cart ID is required");
        }
        return cartRepository.findWithItemsById(cartId).orElseThrow(() -> new CartNotFoundException(cartId));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Cart getForUpdateInternal(UUID cartId) {
        if (cartId == null) {
            throw new InvalidCartInputException("Cart ID is required");
        }
        cartRepository.findByIdForUpdate(cartId).orElseThrow(() -> new CartNotFoundException(cartId));
        return cartRepository.findWithItemsById(cartId).orElseThrow(() -> new CartNotFoundException(cartId));
    }
}
