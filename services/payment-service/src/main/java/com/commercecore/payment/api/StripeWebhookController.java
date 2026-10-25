package com.commercecore.payment.api;

import com.commercecore.payment.application.stripe.ProcessStripeWebhookService;
import com.commercecore.payment.infrastructure.stripe.StripeWebhookVerifier;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/payments/stripe/webhook")
public class StripeWebhookController {

    private final StripeWebhookVerifier verifier;
    private final ProcessStripeWebhookService processor;

    public StripeWebhookController(StripeWebhookVerifier verifier, ProcessStripeWebhookService processor) {
        this.verifier = verifier;
        this.processor = processor;
    }

    @PostMapping
    public void receive(@RequestBody byte[] rawBody,
                        @RequestHeader(value = "Stripe-Signature", required = false) String signature) {
        verifier.verify(rawBody, signature).ifPresent(processor::process);
    }
}
