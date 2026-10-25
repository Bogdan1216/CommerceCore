package com.commercecore.cart.application;

import java.util.UUID;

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
    public Cart update(UpdateCartItemQuantityCommand command, UUID customerId) {
        if (command == null || command.productId() == null) {
            throw new InvalidCartInputException("Update quantity command and product ID are required");
        }
        Cart cart = getCartService.getForCustomerUpdate(command.cartId(), customerId);
        cart.changeItemQuantity(command.productId(), command.quantity());
        return cartRepository.saveAndFlush(cart);
    }
}
