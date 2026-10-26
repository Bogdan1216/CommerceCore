package com.commercecore.notification.application;

import com.commercecore.notification.infrastructure.http.IdentityContactClient;
import com.commercecore.notification.infrastructure.persistence.NotificationStore;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationDeliveryWorker {
    private static final Logger LOGGER = LoggerFactory.getLogger(NotificationDeliveryWorker.class);
    private final NotificationStore store;
    private final IdentityContactClient contacts;
    private final EmailSender email;
    private final Counter attempts;
    private final Counter sent;
    private final Counter retryableFailures;
    private final Counter permanentFailures;

    public NotificationDeliveryWorker(NotificationStore store, IdentityContactClient contacts, EmailSender email,
            MeterRegistry meters) {
        this.store = store;
        this.contacts = contacts;
        this.email = email;
        attempts = meters.counter("commercecore.notifications.attempts");
        sent = meters.counter("commercecore.notifications.results", "outcome", "sent");
        retryableFailures = meters.counter("commercecore.notifications.results", "outcome", "retryable_failure");
        permanentFailures = meters.counter("commercecore.notifications.results", "outcome", "permanent_failure");
    }

    @Transactional(propagation = Propagation.NEVER)
    public void deliverNext() {
        NotificationStore.Claim claim = store.claimDue().orElse(null);
        if (claim == null) return;
        attempts.increment();
        try {
            String recipient = contacts.get(claim.event().customerId());
            email.sendOrderConfirmation(claim.event(), recipient);
        } catch (NotificationDeliveryException failure) {
            boolean recorded = store.failed(claim, failure.getMessage(), failure.kind() == NotificationDeliveryException.Kind.RETRYABLE);
            if (recorded) {
                (failure.kind() == NotificationDeliveryException.Kind.RETRYABLE ? retryableFailures : permanentFailures).increment();
            }
            LOGGER.atWarn().addKeyValue("event", "notification_delivery_failed")
                    .addKeyValue("eventId", claim.event().eventId()).addKeyValue("attempt", claim.attemptCount())
                    .addKeyValue("outcome", failure.kind()).addKeyValue("recorded", recorded)
                    .addKeyValue("diagnostic", failure.getMessage()).log("Order confirmation delivery failed");
            return;
        }
        boolean recorded = store.sent(claim);
        if (recorded) sent.increment();
        LOGGER.atInfo().addKeyValue("event", "notification_delivery_recorded")
                .addKeyValue("eventId", claim.event().eventId()).addKeyValue("recorded", recorded)
                .log("Order confirmation SMTP acceptance recorded");
    }
}
