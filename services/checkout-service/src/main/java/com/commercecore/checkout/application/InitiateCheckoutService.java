package com.commercecore.checkout.application;

import java.util.UUID;

import com.commercecore.checkout.domain.CheckoutLine;
import com.commercecore.checkout.domain.CheckoutSession;
import com.commercecore.checkout.domain.CheckoutStatus;
import com.commercecore.checkout.infrastructure.http.InventoryClient;
import com.commercecore.checkout.infrastructure.http.OrderClient;
import com.commercecore.checkout.infrastructure.http.PaymentClient;
import com.commercecore.checkout.infrastructure.persistence.CheckoutStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InitiateCheckoutService {
    public record Result(CheckoutSession session, PaymentClient.Result payment, boolean replay) {
        @Override
        public String toString() {
            return "Checkout initiation [clientSecret=REDACTED]";
        }
    }

    private final CheckoutStore store;
    private final CheckoutPlanner planner;
    private final InventoryClient inventory;
    private final OrderClient orders;
    private final PaymentClient payments;

    public InitiateCheckoutService(CheckoutStore store, CheckoutPlanner planner, InventoryClient inventory,
            OrderClient orders, PaymentClient payments) {
        this.store = store;
        this.planner = planner;
        this.inventory = inventory;
        this.orders = orders;
        this.payments = payments;
    }

    @Transactional(propagation = Propagation.NEVER)
    public Result initiate(String key, UUID cartId, UUID customerId, String bearerToken) {
        if (customerId == null || bearerToken == null || bearerToken.isBlank() || cartId == null
                || key == null || !key.matches("[A-Za-z0-9._:-]{1,128}")) {
            throw new InvalidCheckoutInputException("Authenticated customer, Cart ID and a valid Idempotency-Key are required");
        }
        CheckoutSession session = store.createOrLoad(key, cartId, customerId);
        try {
            return resume(session, cartId, bearerToken);
        } catch (CheckoutConflictException exception) {
            // Ownership and cart binding were verified before exposing this reference.
            throw exception.forCheckout(session.id());
        }
    }

    private Result resume(CheckoutSession session, UUID cartId, String bearerToken) {
        boolean replay = session.status() == CheckoutStatus.PAYMENT_PENDING;
        if (session.status() == CheckoutStatus.CREATED) {
            try {
                CheckoutPlanner.Plan plan = planner.plan(cartId, bearerToken);
                session = store.plan(session.id(), plan.lines(), plan.amount(), plan.currency());
            } catch (CheckoutConflictException exception) {
                store.rejectUnplanned(session.id());
                throw exception;
            }
        }
        requireResumable(session);
        if (session.status() == CheckoutStatus.PLANNED) {
            try {
                for (CheckoutLine line : session.lines()) {
                    requireResumable(store.get(session.id()));
                    inventory.reserve(line);
                }
            } catch (InsufficientStockException exception) {
                compensate(session);
                throw new CheckoutConflictException("Insufficient inventory; checkout reservations were released", exception);
            }
            session = store.markInventoryReserved(session.id());
        }
        if (session.status() == CheckoutStatus.INVENTORY_RESERVED) {
            orders.ensure(session);
            session = store.markOrderCreated(session.id());
        }
        if (session.status() == CheckoutStatus.ORDER_CREATED) {
            // Publish the durable payment-waiting state before success can arrive via the outbox.
            session = store.markPaymentPending(session.id());
        }
        PaymentClient.Result payment = payments.initialize(session);
        return new Result(session, payment, replay);
    }

    private void requireResumable(CheckoutSession session) {
        if (session.status().progress() > CheckoutStatus.PAYMENT_PENDING.progress()
                || session.status() == CheckoutStatus.FULFILLMENT_REQUIRED) {
            throw new CheckoutConflictException("Payment is confirmed; retrieve the checkout status instead");
        }
        if (session.status() == CheckoutStatus.COMPENSATION_REQUIRED) {
            throw new CheckoutUnavailableException("Checkout requires inventory compensation recovery");
        }
        if (session.status() == CheckoutStatus.FAILED || session.status() == CheckoutStatus.CREATED) {
            throw new CheckoutConflictException("This checkout cannot be resumed");
        }
    }

    private void compensate(CheckoutSession session) {
        store.beginCompensation(session.id());
        CheckoutUnavailableException failure = null;
        // Cancel every planned identity, including delayed or not-yet-created reservations.
        for (CheckoutLine line : session.lines()) {
            try {
                inventory.release(line.reservationId());
            } catch (CheckoutUnavailableException exception) {
                if (failure == null) {
                    failure = exception;
                } else {
                    failure.addSuppressed(exception);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
        store.finishCompensation(session.id());
    }
}
