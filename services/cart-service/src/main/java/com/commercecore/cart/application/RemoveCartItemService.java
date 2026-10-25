package com.commercecore.cart.application;

import java.util.UUID;

import com.commercecore.cart.infrastructure.persistence.Cart;
import com.commercecore.cart.infrastructure.persistence.CartRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RemoveCartItemService {

    private final GetCartService getCartService;
    private final CartRepository cartRepository;

    public RemoveCartItemService(GetCartService getCartService, CartRepository cartRepository) {
        this.getCartService = getCartService;
        this.cartRepository = cartRepository;
    }

    @Transactional
    public void remove(UUID cartId, UUID productId, UUID customerId) {
        if (productId == null) {
            throw new InvalidCartInputException("Product ID is required");
        }
        Cart cart = getCartService.getForCustomerUpdate(cartId, customerId);
        cart.removeItem(productId);
        cartRepository.saveAndFlush(cart);
    }
}
