package com.commercecore.cart.application;

import java.util.UUID;

import com.commercecore.cart.infrastructure.persistence.Cart;
import com.commercecore.cart.infrastructure.persistence.CartRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

@Service
public class GetCartService {

    private final CartRepository cartRepository;

    public GetCartService(CartRepository cartRepository) {
        this.cartRepository = cartRepository;
    }

    @Transactional(readOnly = true)
    public Cart get(UUID cartId) {
        if (cartId == null) {
            throw new InvalidCartInputException("Cart ID is required");
        }
        return cartRepository.findWithItemsById(cartId).orElseThrow(() -> new CartNotFoundException(cartId));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Cart getForUpdate(UUID cartId) {
        if (cartId == null) {
            throw new InvalidCartInputException("Cart ID is required");
        }
        cartRepository.findByIdForUpdate(cartId).orElseThrow(() -> new CartNotFoundException(cartId));
        return cartRepository.findWithItemsById(cartId).orElseThrow(() -> new CartNotFoundException(cartId));
    }
}
