package com.commercecore.payment.application.outbox;

import com.commercecore.payment.infrastructure.http.CheckoutFulfillmentClient;
import com.commercecore.payment.infrastructure.persistence.PaymentOutboxStore;
import com.commercecore.payment.infrastructure.persistence.PaymentOutboxStore.Claim;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentOutboxDispatcher {
    private static final Logger LOGGER = LoggerFactory.getLogger(PaymentOutboxDispatcher.class);
    private final PaymentOutboxStore store;
    private final CheckoutFulfillmentClient checkout;

    public PaymentOutboxDispatcher(PaymentOutboxStore store, CheckoutFulfillmentClient checkout) {
        this.store = store;
        this.checkout = checkout;
    }

    @Transactional(propagation = Propagation.NEVER)
    public void dispatchOne() {
        Claim claim = store.claimDue().orElse(null);
        if (claim == null) {
            return;
        }
        try {
            checkout.notifyPaymentSucceeded(claim);
        } catch (PaymentDeliveryException failure) {
            boolean recorded = store.failed(claim, failure.getMessage(),
                    failure.kind() == PaymentDeliveryException.Kind.RETRYABLE);
            LOGGER.warn("Payment fulfillment delivery failed eventId={} checkoutId={} attempt={} diagnostic={} recorded={}",
                    claim.eventId(), claim.checkoutId(), claim.attemptCount(), failure.getMessage(), recorded);
            return;
        }
        boolean recorded = store.delivered(claim);
        LOGGER.info("Payment fulfillment acknowledged eventId={} checkoutId={} recorded={}",
                claim.eventId(), claim.checkoutId(), recorded);
    }
}
