package com.commercecore.cart.application;

import java.time.Instant;
import java.util.UUID;

import com.commercecore.cart.infrastructure.persistence.Cart;
import com.commercecore.cart.infrastructure.persistence.CartRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CreateCartService {

    private final CartRepository cartRepository;

    public CreateCartService(CartRepository cartRepository) {
        this.cartRepository = cartRepository;
    }

    @Transactional
    public Cart create(UUID ownerUserId) {
        if (ownerUserId == null) {
            throw new InvalidCartInputException("Authenticated customer is required");
        }
        Instant now = Instant.now();
        return cartRepository.saveAndFlush(new Cart(ownerUserId, UUID.randomUUID(), now, now));
    }
}
