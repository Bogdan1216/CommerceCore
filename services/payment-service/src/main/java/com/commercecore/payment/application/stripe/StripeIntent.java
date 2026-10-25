package com.commercecore.payment.application.stripe;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public record StripeIntent(String id, Long amount, String currency, Map<String, String> metadata, String clientSecret) {

    public StripeIntent {
        metadata = metadata == null ? Map.of() : Collections.unmodifiableMap(new HashMap<>(metadata));
    }

    @Override
    public String toString() {
        return "StripeIntent[id=" + id + ", clientSecret=REDACTED]";
    }
}
