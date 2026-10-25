package com.commercecore.payment.application.stripe;

public interface StripePaymentGateway {

    StripeIntent create(StripeIntentRequest request);

    StripeIntent retrieve(String paymentIntentId);
}
