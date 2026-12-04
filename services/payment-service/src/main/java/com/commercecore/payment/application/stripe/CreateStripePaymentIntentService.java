package com.commercecore.payment.application.stripe;

import java.util.Locale;
import java.util.UUID;

import com.commercecore.payment.application.GetPaymentAttemptService;
import com.commercecore.payment.domain.InvalidPaymentStateException;
import com.commercecore.payment.domain.PaymentStatus;
import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CreateStripePaymentIntentService {

    private final GetPaymentAttemptService getService;
    private final StripePaymentGateway gateway;
    private final StripeAmountConverter amountConverter;
    private final AttachStripePaymentIntentService attachmentService;

    public CreateStripePaymentIntentService(GetPaymentAttemptService getService, StripePaymentGateway gateway,
            StripeAmountConverter amountConverter, AttachStripePaymentIntentService attachmentService) {
        this.getService = getService;
        this.gateway = gateway;
        this.amountConverter = amountConverter;
        this.attachmentService = attachmentService;
    }

    @Transactional(propagation = Propagation.NEVER)
    public StripePaymentIntentResult create(UUID paymentId) {
        PaymentAttempt attempt = getService.getInternal(paymentId);
        if (attempt.getStatus() != PaymentStatus.PENDING
                && !(attempt.getStatus() == PaymentStatus.FAILED && attempt.getStripePaymentIntentId() != null)) {
            throw new InvalidPaymentStateException("Only a pending attempt or a declined bound Intent can resume payment");
        }
        StripeIntent intent;
        if (attempt.getStripePaymentIntentId() != null) {
            intent = gateway.retrieve(attempt.getStripePaymentIntentId());
        } else {
            intent = gateway.create(new StripeIntentRequest(attempt.getId(), attempt.getOrderId(),
                    amountConverter.toMinorUnits(attempt.getAmount(), attempt.getCurrency()),
                    attempt.getCurrency().toLowerCase(Locale.ROOT), "commercecore-payment-attempt-" + attempt.getId()));
        }
        return attachAndReturn(paymentId, intent);
    }

    @Transactional(propagation = Propagation.NEVER)
    public StripePaymentIntentResult retrieveSucceeded(UUID paymentId) {
        PaymentAttempt attempt = getService.getInternal(paymentId);
        if (attempt.getStatus() != PaymentStatus.SUCCEEDED || attempt.getStripePaymentIntentId() == null) {
            throw new InvalidPaymentStateException("A succeeded attempt with an existing intent is required");
        }
        return attachAndReturn(paymentId, gateway.retrieve(attempt.getStripePaymentIntentId()));
    }

    private StripePaymentIntentResult attachAndReturn(UUID paymentId, StripeIntent intent) {
        if (intent == null || intent.clientSecret() == null || intent.clientSecret().isBlank()) {
            throw new StripeIntegrityException();
        }
        attachmentService.attach(paymentId, intent);
        return new StripePaymentIntentResult(paymentId, intent.id(), intent.clientSecret());
    }
}
