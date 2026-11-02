package com.commercecore.payment.application;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.commercecore.payment.application.stripe.CreateStripePaymentIntentService;
import com.commercecore.payment.application.stripe.StripePaymentIntentResult;
import com.commercecore.payment.domain.PaymentStatus;
import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
import com.commercecore.payment.infrastructure.stripe.StripeSettings;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InitializeCheckoutPaymentService {
    public record Result(PaymentAttempt attempt, StripePaymentIntentResult intent) {
        @Override
        public String toString() {
            return "Checkout payment initialization [clientSecret=REDACTED]";
        }
    }

    private final EnsurePaymentAttemptService attempts;
    private final CreateStripePaymentIntentService intents;
    private final GetPaymentAttemptService reader;
    private final StripeSettings settings;

    public InitializeCheckoutPaymentService(EnsurePaymentAttemptService attempts,
            CreateStripePaymentIntentService intents, GetPaymentAttemptService reader, StripeSettings settings) {
        this.attempts = attempts;
        this.intents = intents;
        this.reader = reader;
        this.settings = settings;
    }

    @Transactional(propagation = Propagation.NEVER)
    public Result initialize(UUID customerId, UUID paymentId, UUID checkoutId, UUID orderId, BigDecimal amount, String currency) {
        EnsurePaymentAttemptService.requireCheckoutIdentity(customerId, paymentId, checkoutId);
        // Reject predictable configuration failures before creating a durable payment attempt.
        settings.requireSecretKey();
        settings.requireWebhookSecret();
        PaymentAttempt attempt = attempts.ensure(customerId, paymentId, checkoutId, orderId, amount, currency);
        // Stripe may prune idempotency keys after 24 hours; an unlinked outcome is then ambiguous.
        if (attempt.getStripePaymentIntentId() == null
                && !attempt.getCreatedAt().isAfter(Instant.now().minus(Duration.ofHours(24)))) {
            throw new PaymentReconciliationRequiredException();
        }
        StripePaymentIntentResult intent = attempt.getStatus() == PaymentStatus.SUCCEEDED
                ? intents.retrieveSucceeded(paymentId) : intents.create(paymentId);
        return new Result(reader.getInternal(paymentId), intent);
    }
}
