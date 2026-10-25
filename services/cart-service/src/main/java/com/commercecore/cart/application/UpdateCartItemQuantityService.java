package com.commercecore.cart.application;

import com.commercecore.cart.infrastructure.persistence.Cart;
import com.commercecore.cart.infrastructure.persistence.CartRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UpdateCartItemQuantityService {

    private final GetCartService getCartService;
    private final CartRepository cartRepository;

    public UpdateCartItemQuantityService(GetCartService getCartService, CartRepository cartRepository) {
        this.getCartService = getCartService;
        this.cartRepository = cartRepository;
    }

    @Transactional
    public Cart update(UpdateCartItemQuantityCommand command) {
        if (command == null || command.productId() == null) {
            throw new InvalidCartInputException("Update quantity command and product ID are required");
        }
        Cart cart = getCartService.getForUpdate(command.cartId());
        cart.changeItemQuantity(command.productId(), command.quantity());
        return cartRepository.saveAndFlush(cart);
    }
}
