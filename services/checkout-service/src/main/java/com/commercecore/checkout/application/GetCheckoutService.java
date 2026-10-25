package com.commercecore.checkout.application;

import java.util.UUID;

import com.commercecore.checkout.domain.CheckoutSession;
import com.commercecore.checkout.infrastructure.persistence.CheckoutStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GetCheckoutService {
    private final CheckoutStore store;

    public GetCheckoutService(CheckoutStore store) {
        this.store = store;
    }

    @Transactional(readOnly = true)
    public CheckoutSession getForCustomer(UUID checkoutId, UUID customerId) {
        CheckoutSession checkout = getInternal(checkoutId);
        if (!checkout.customerId().equals(customerId)) {
            throw new CheckoutNotFoundException("Checkout not found");
        }
        return checkout;
    }

    @Transactional(readOnly = true)
    public CheckoutSession getInternal(UUID checkoutId) {
        if (checkoutId == null) {
            throw new InvalidCheckoutInputException("Checkout ID is required");
        }
        return store.get(checkoutId);
    }
}
