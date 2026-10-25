package com.commercecore.cart.application;

import com.commercecore.cart.infrastructure.persistence.Cart;
import com.commercecore.cart.infrastructure.persistence.CartRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AddCartItemService {

    private final GetCartService getCartService;
    private final CartRepository cartRepository;

    public AddCartItemService(GetCartService getCartService, CartRepository cartRepository) {
        this.getCartService = getCartService;
        this.cartRepository = cartRepository;
    }

    @Transactional
    public Cart add(AddCartItemCommand command) {
        if (command == null || command.productId() == null) {
            throw new InvalidCartInputException("Add item command and product ID are required");
        }
        Cart cart = getCartService.getForUpdate(command.cartId());
        cart.addItem(command.productId(), command.quantity());
        return cartRepository.saveAndFlush(cart);
    }
}
