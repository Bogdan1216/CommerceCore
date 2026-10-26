package com.commercecore.checkout.application.outbox;

import com.commercecore.checkout.infrastructure.http.NotificationEventClient;
import com.commercecore.checkout.infrastructure.persistence.CheckoutNotificationOutboxStore;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CheckoutNotificationOutboxDispatcher {
    private static final Logger LOGGER = LoggerFactory.getLogger(CheckoutNotificationOutboxDispatcher.class);
    private final CheckoutNotificationOutboxStore store;
    private final NotificationEventClient notifications;
    private final Counter attempts;
    private final Counter delivered;
    private final Counter retryableFailures;
    private final Counter permanentFailures;

    public CheckoutNotificationOutboxDispatcher(CheckoutNotificationOutboxStore store, NotificationEventClient notifications,
            MeterRegistry meters) {
        this.store = store;
        this.notifications = notifications;
        attempts = meters.counter("commercecore.checkout.notification.outbox.attempts");
        delivered = meters.counter("commercecore.checkout.notification.outbox.results", "outcome", "delivered");
        retryableFailures = meters.counter("commercecore.checkout.notification.outbox.results", "outcome", "retryable_failure");
        permanentFailures = meters.counter("commercecore.checkout.notification.outbox.results", "outcome", "permanent_failure");
    }

    @Transactional(propagation = Propagation.NEVER)
    public void dispatchOne() {
        var claim = store.claimDue().orElse(null);
        if (claim == null) return;
        attempts.increment();
        try {
            notifications.accept(claim);
        } catch (NotificationEventDeliveryException failure) {
            boolean recorded = store.failed(claim, failure.getMessage(), failure.kind() == NotificationEventDeliveryException.Kind.RETRYABLE);
            if (recorded) {
                (failure.kind() == NotificationEventDeliveryException.Kind.RETRYABLE ? retryableFailures : permanentFailures).increment();
            }
            LOGGER.atWarn().addKeyValue("event", "checkout_notification_delivery_failed")
                    .addKeyValue("eventId", claim.eventId()).addKeyValue("outcome", failure.kind())
                    .addKeyValue("attempt", claim.attemptCount()).addKeyValue("recorded", recorded)
                    .addKeyValue("diagnostic", failure.getMessage()).log("Checkout notification event delivery failed");
            return;
        }
        boolean recorded = store.delivered(claim);
        if (recorded) delivered.increment();
        LOGGER.atInfo().addKeyValue("event", "checkout_notification_delivery_recorded")
                .addKeyValue("eventId", claim.eventId()).addKeyValue("recorded", recorded)
                .log("Checkout notification event acceptance recorded");
    }
}
