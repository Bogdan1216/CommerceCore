package com.commercecore.payment;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
import com.google.gson.JsonObject;
import com.stripe.Stripe;

final class StripeTestEvents {

    private StripeTestEvents() {
    }

    static String newSecret() {
        return UUID.randomUUID().toString();
    }

    static JsonObject event(PaymentAttempt attempt, String eventId, String type, String intentId, long amount) {
        JsonObject metadata = new JsonObject();
        metadata.addProperty("paymentAttemptId", attempt.getId().toString());
        metadata.addProperty("orderId", attempt.getOrderId().toString());
        JsonObject intent = new JsonObject();
        intent.addProperty("object", "payment_intent");
        intent.addProperty("id", intentId);
        intent.addProperty("amount", amount);
        intent.addProperty("amount_received", type.equals("payment_intent.succeeded") ? amount : 0L);
        intent.addProperty("currency", attempt.getCurrency().toLowerCase(java.util.Locale.ROOT));
        intent.add("metadata", metadata);
        JsonObject data = new JsonObject();
        data.add("object", intent);
        JsonObject event = new JsonObject();
        event.addProperty("object", "event");
        event.addProperty("livemode", false);
        event.addProperty("id", eventId);
        event.addProperty("type", type);
        event.addProperty("api_version", Stripe.API_VERSION);
        event.addProperty("created", Instant.now().getEpochSecond());
        event.add("data", data);
        return event;
    }

    static String signature(String payload, String secret) {
        long timestamp = Instant.now().getEpochSecond();
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String digest = HexFormat.of().formatHex(mac.doFinal((timestamp + "." + payload).getBytes(StandardCharsets.UTF_8)));
            return "t=" + timestamp + ",v1=" + digest;
        } catch (GeneralSecurityException exception) {
            throw new AssertionError("Unable to generate a local test signature", exception);
        }
    }
}
