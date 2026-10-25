package com.commercecore.payment.application.stripe;

import java.util.UUID;

import com.commercecore.payment.application.PaymentAttemptNotFoundException;
import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
import com.commercecore.payment.infrastructure.persistence.PaymentAttemptRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AttachStripePaymentIntentService {

    private final PaymentAttemptRepository repository;
    private final StripeIntentReconciler reconciler;

    public AttachStripePaymentIntentService(PaymentAttemptRepository repository, StripeIntentReconciler reconciler) {
        this.repository = repository;
        this.reconciler = reconciler;
    }

    @Transactional
    public void attach(UUID paymentId, StripeIntent intent) {
        PaymentAttempt attempt = repository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new PaymentAttemptNotFoundException(paymentId));
        reconciler.validate(attempt, intent);
        attempt.attachStripePaymentIntent(intent.id());
        repository.saveAndFlush(attempt);
    }
}
