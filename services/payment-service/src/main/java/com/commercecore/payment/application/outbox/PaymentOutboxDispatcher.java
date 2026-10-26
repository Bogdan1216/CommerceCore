package com.commercecore.payment.application.outbox;

import com.commercecore.payment.infrastructure.http.CheckoutFulfillmentClient;
import com.commercecore.payment.infrastructure.persistence.PaymentOutboxStore;
import com.commercecore.payment.infrastructure.persistence.PaymentOutboxStore.Claim;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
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
    private final Counter attempts;
    private final Counter delivered;
    private final Counter retryableFailures;
    private final Counter permanentFailures;

    public PaymentOutboxDispatcher(PaymentOutboxStore store, CheckoutFulfillmentClient checkout, MeterRegistry meters) {
        this.store = store;
        this.checkout = checkout;
        attempts = meters.counter("commercecore.payment.outbox.attempts");
        delivered = meters.counter("commercecore.payment.outbox.results", "outcome", "delivered");
        retryableFailures = meters.counter("commercecore.payment.outbox.results", "outcome", "retryable_failure");
        permanentFailures = meters.counter("commercecore.payment.outbox.results", "outcome", "permanent_failure");
    }

    @Transactional(propagation = Propagation.NEVER)
    public void dispatchOne() {
        Claim claim = store.claimDue().orElse(null);
        if (claim == null) {
            return;
        }
        attempts.increment();
        try {
            checkout.notifyPaymentSucceeded(claim);
        } catch (PaymentDeliveryException failure) {
            boolean recorded = store.failed(claim, failure.getMessage(),
                    failure.kind() == PaymentDeliveryException.Kind.RETRYABLE);
            if (recorded) {
                (failure.kind() == PaymentDeliveryException.Kind.RETRYABLE ? retryableFailures : permanentFailures).increment();
            }
            LOGGER.atWarn().addKeyValue("event", "payment_outbox_delivery_failed")
                    .addKeyValue("eventId", claim.eventId()).addKeyValue("checkoutId", claim.checkoutId())
                    .addKeyValue("attempt", claim.attemptCount()).addKeyValue("outcome", failure.kind())
                    .addKeyValue("diagnostic", failure.getMessage()).addKeyValue("recorded", recorded)
                    .log("Payment fulfillment delivery failed");
            return;
        }
        boolean recorded = store.delivered(claim);
        if (recorded) delivered.increment();
        LOGGER.atInfo().addKeyValue("event", "payment_outbox_delivery_acknowledged")
                .addKeyValue("eventId", claim.eventId()).addKeyValue("checkoutId", claim.checkoutId())
                .addKeyValue("recorded", recorded).log("Payment fulfillment acknowledged");
    }
}
