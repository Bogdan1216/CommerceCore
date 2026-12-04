package com.commercecore.payment.application.stripe;

import java.time.Instant;
import java.util.UUID;

import com.commercecore.payment.application.PaymentAttemptNotFoundException;
import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
import com.commercecore.payment.infrastructure.persistence.PaymentAttemptRepository;
import com.commercecore.payment.infrastructure.persistence.StripeWebhookEvent;
import com.commercecore.payment.infrastructure.persistence.StripeWebhookEventRepository;
import com.commercecore.payment.infrastructure.persistence.PaymentOutboxStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProcessStripeWebhookService {

    private final PaymentAttemptRepository attempts;
    private final StripeWebhookEventRepository events;
    private final StripeIntentReconciler reconciler;
    private final PaymentOutboxStore outbox;

    public ProcessStripeWebhookService(PaymentAttemptRepository attempts, StripeWebhookEventRepository events,
                                       StripeIntentReconciler reconciler, PaymentOutboxStore outbox) {
        this.attempts = attempts;
        this.events = events;
        this.reconciler = reconciler;
        this.outbox = outbox;
    }

    @Transactional
    public void process(VerifiedStripeEvent event) {
        String metadataId = event.intent().metadata().get("paymentAttemptId");
        if (metadataId == null) {
            throw new InvalidStripeWebhookException();
        }
        UUID paymentId;
        try {
            paymentId = UUID.fromString(metadataId);
        } catch (IllegalArgumentException exception) {
            throw new InvalidStripeWebhookException(exception);
        }
        PaymentAttempt attempt = attempts.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new PaymentAttemptNotFoundException(paymentId));
        reconciler.validate(attempt, event.intent());
        StripeWebhookEvent processed = events.findById(event.id()).orElse(null);
        if (processed != null) {
            if (!processed.getPaymentAttemptId().equals(paymentId) || !processed.getType().equals(event.type())) {
                throw new StripeIntegrityException();
            }
            return;
        }
        attempt.attachStripePaymentIntent(event.intent().id());
        if (event.type().equals("payment_intent.succeeded")) {
            attempt.recordVerifiedStripeSuccess();
        } else if (event.type().equals("payment_intent.payment_failed")) {
            attempt.recordVerifiedStripeFailure();
        } else {
            throw new InvalidStripeWebhookException();
        }
        attempts.saveAndFlush(attempt);
        events.insertProcessedEvent(event.id(), event.type(), paymentId, Instant.now());
        if (event.type().equals("payment_intent.succeeded")) {
            outbox.enqueueSuccess(attempt);
        }
    }
}
