package com.commercecore.checkout.application;

import java.util.UUID;

import com.commercecore.checkout.domain.CheckoutLine;
import com.commercecore.checkout.domain.CheckoutSession;
import com.commercecore.checkout.domain.CheckoutStatus;
import com.commercecore.checkout.infrastructure.http.CartClient;
import com.commercecore.checkout.infrastructure.http.InventoryClient;
import com.commercecore.checkout.infrastructure.http.OrderClient;
import com.commercecore.checkout.infrastructure.persistence.CheckoutStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FulfillCheckoutService {
    private static final Logger LOGGER = LoggerFactory.getLogger(FulfillCheckoutService.class);
    private final CheckoutStore store;
    private final InventoryClient inventory;
    private final OrderClient orders;
    private final CartClient carts;

    public FulfillCheckoutService(CheckoutStore store, InventoryClient inventory, OrderClient orders, CartClient carts) {
        this.store = store;
        this.inventory = inventory;
        this.orders = orders;
        this.carts = carts;
    }

    @Transactional(propagation = Propagation.NEVER)
    public void fulfill(UUID checkoutId, UUID paymentAttemptId, UUID orderId) {
        if (checkoutId == null || paymentAttemptId == null || orderId == null) {
            throw new InvalidCheckoutInputException("Checkout, payment and order IDs are required");
        }
        CheckoutSession session = store.confirmPayment(checkoutId, paymentAttemptId, orderId);
        if (session.status() == CheckoutStatus.FULFILLMENT_REQUIRED) {
            throw new FulfillmentIntegrityException("Paid checkout requires fulfillment recovery");
        }
        if (session.status() == CheckoutStatus.COMPLETED) {
            return;
        }
        try {
            if (session.status() == CheckoutStatus.PAYMENT_CONFIRMED) {
                for (CheckoutLine line : session.lines()) {
                    inventory.commitReservation(line);
                }
                session = store.markInventoryCommitted(checkoutId);
            }
            if (session.status() == CheckoutStatus.INVENTORY_COMMITTED) {
                orders.markPaid(session);
                session = store.markOrderPaid(checkoutId);
            }
            if (session.status() == CheckoutStatus.ORDER_PAID) {
                carts.consumeCheckout(session);
                session = store.markCompleted(checkoutId);
            }
        } catch (FulfillmentIntegrityException failure) {
            CheckoutSession current = store.markFulfillmentRequired(checkoutId);
            if (current.status() == CheckoutStatus.COMPLETED) {
                return;
            }
            LOGGER.error("Paid checkout requires fulfillment recovery checkoutId={} paymentAttemptId={}",
                    checkoutId, paymentAttemptId);
            throw failure;
        }
        if (session.status() != CheckoutStatus.COMPLETED) {
            throw new CheckoutUnavailableException("Checkout fulfillment is not complete");
        }
        LOGGER.info("Paid checkout completed checkoutId={} paymentAttemptId={}", checkoutId, paymentAttemptId);
    }
}
