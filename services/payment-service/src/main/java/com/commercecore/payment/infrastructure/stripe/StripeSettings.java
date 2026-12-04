package com.commercecore.payment.infrastructure.stripe;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class StripeSettings {

    private final String secretKey;
    private final String webhookSecret;

    public StripeSettings(@Value("${commercecore.stripe.secret-key:}") String secretKey,
                          @Value("${commercecore.stripe.webhook-secret:}") String webhookSecret) {
        this.secretKey = secretKey;
        this.webhookSecret = webhookSecret;
    }

    public String requireSecretKey() {
        if (secretKey == null || !(secretKey.startsWith("sk_test_") || secretKey.startsWith("rk_test_"))
                || secretKey.length() <= "sk_test_".length()) {
            throw new StripeConfigurationException("A Stripe test-mode server key is required; live keys are forbidden");
        }
        return secretKey;
    }

    public String requireWebhookSecret() {
        if (webhookSecret == null || webhookSecret.isBlank()) {
            throw new StripeConfigurationException("STRIPE_WEBHOOK_SECRET is required for Stripe webhook operations");
        }
        return webhookSecret;
    }
}
