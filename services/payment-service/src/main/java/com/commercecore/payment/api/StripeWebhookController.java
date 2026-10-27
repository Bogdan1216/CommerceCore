package com.commercecore.payment.api;

import java.io.IOException;

import com.commercecore.payment.application.stripe.ProcessStripeWebhookService;
import com.commercecore.payment.infrastructure.stripe.StripeWebhookVerifier;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/payments/stripe/webhook")
public class StripeWebhookController {
    private static final int MAX_WEBHOOK_BYTES = 1024 * 1024;

    private final StripeWebhookVerifier verifier;
    private final ProcessStripeWebhookService processor;

    public StripeWebhookController(StripeWebhookVerifier verifier, ProcessStripeWebhookService processor) {
        this.verifier = verifier;
        this.processor = processor;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public void receive(HttpServletRequest request,
                        @RequestHeader(value = "Stripe-Signature", required = false) String signature) throws IOException {
        // Direct Stripe ingress bypasses Gateway; retain exact signature bytes with a bounded read.
        byte[] rawBody = request.getInputStream().readNBytes(MAX_WEBHOOK_BYTES + 1);
        if (rawBody.length > MAX_WEBHOOK_BYTES) {
            throw new ResponseStatusException(HttpStatusCode.valueOf(413),
                    "Webhook body must not exceed 1048576 bytes.");
        }
        verifier.verify(rawBody, signature).ifPresent(processor::process);
    }
}
