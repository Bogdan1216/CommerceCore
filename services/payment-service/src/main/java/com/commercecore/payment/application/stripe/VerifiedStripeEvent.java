package com.commercecore.payment.application.stripe;

public record VerifiedStripeEvent(String id, String type, StripeIntent intent) {
}
