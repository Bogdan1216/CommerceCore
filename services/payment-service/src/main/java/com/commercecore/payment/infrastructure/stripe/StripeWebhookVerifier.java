package com.commercecore.payment.infrastructure.stripe;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import com.commercecore.payment.application.stripe.InvalidStripeWebhookException;
import com.commercecore.payment.application.stripe.StripeIntegrityException;
import com.commercecore.payment.application.stripe.VerifiedStripeEvent;
import com.google.gson.JsonParseException;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.model.Event;
import com.stripe.model.PaymentIntent;
import com.stripe.model.StripeObject;
import com.stripe.net.Webhook;
import org.springframework.stereotype.Component;

@Component
public class StripeWebhookVerifier {

    private final StripeSettings settings;

    public StripeWebhookVerifier(StripeSettings settings) {
        this.settings = settings;
    }

    public Optional<VerifiedStripeEvent> verify(byte[] rawBody, String signature) {
        if (signature == null || signature.isBlank()) {
            throw new InvalidStripeWebhookException();
        }
        Event event;
        try {
            event = Webhook.constructEvent(new String(rawBody, StandardCharsets.UTF_8), signature, settings.requireWebhookSecret());
        } catch (SignatureVerificationException | JsonParseException | IllegalArgumentException exception) {
            throw new InvalidStripeWebhookException(exception);
        }
        if (event == null || !Boolean.FALSE.equals(event.getLivemode())
                || event.getId() == null || event.getId().isBlank() || event.getId().length() > 255
                || event.getType() == null || event.getType().isBlank()) {
            throw new InvalidStripeWebhookException();
        }
        boolean successfulPayment = event.getType().equals("payment_intent.succeeded");
        if (!successfulPayment && !event.getType().equals("payment_intent.payment_failed")) {
            return Optional.empty();
        }
        if (event.getData() == null || event.getApiVersion() == null) {
            throw new InvalidStripeWebhookException();
        }
        try {
            StripeObject object = event.getDataObjectDeserializer().getObject().orElseThrow(InvalidStripeWebhookException::new);
            if (!(object instanceof PaymentIntent intent)) {
                throw new InvalidStripeWebhookException();
            }
            Long receivedAmount = intent.getAmountReceived();
            if (successfulPayment && (receivedAmount == null || !receivedAmount.equals(intent.getAmount()))) {
                throw new StripeIntegrityException();
            }
            return Optional.of(new VerifiedStripeEvent(event.getId(), event.getType(), StripeSdkPaymentGateway.toIntent(intent)));
        } catch (JsonParseException | IllegalArgumentException exception) {
            throw new InvalidStripeWebhookException(exception);
        }
    }
}
