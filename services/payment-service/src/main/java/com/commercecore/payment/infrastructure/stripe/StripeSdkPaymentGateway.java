package com.commercecore.payment.infrastructure.stripe;

import com.commercecore.payment.application.stripe.StripeIntent;
import com.commercecore.payment.application.stripe.StripeIntentRequest;
import com.commercecore.payment.application.stripe.StripePaymentGateway;
import com.stripe.StripeClient;
import com.stripe.exception.StripeException;
import com.stripe.model.PaymentIntent;
import com.stripe.net.RequestOptions;
import com.stripe.param.PaymentIntentCreateParams;
import org.springframework.stereotype.Component;

@Component
public class StripeSdkPaymentGateway implements StripePaymentGateway {

    private final StripeSettings settings;

    public StripeSdkPaymentGateway(StripeSettings settings) {
        this.settings = settings;
    }

    @Override
    public StripeIntent create(StripeIntentRequest request) {
        StripeClient client = new StripeClient(settings.requireSecretKey());
        PaymentIntentCreateParams params = PaymentIntentCreateParams.builder()
                .setAmount(request.amount()).setCurrency(request.currency())
                .putMetadata("paymentAttemptId", request.paymentAttemptId().toString())
                .putMetadata("orderId", request.orderId().toString()).build();
        RequestOptions options = RequestOptions.builder().setIdempotencyKey(request.idempotencyKey())
                .setMaxNetworkRetries(0).build();
        try {
            return toIntent(client.v1().paymentIntents().create(params, options));
        } catch (StripeException exception) {
            throw new StripeGatewayException(exception);
        }
    }

    @Override
    public StripeIntent retrieve(String paymentIntentId) {
        StripeClient client = new StripeClient(settings.requireSecretKey());
        try {
            return toIntent(client.v1().paymentIntents().retrieve(paymentIntentId,
                    RequestOptions.builder().setMaxNetworkRetries(0).build()));
        } catch (StripeException exception) {
            throw new StripeGatewayException(exception);
        }
    }

    static StripeIntent toIntent(PaymentIntent intent) {
        return new StripeIntent(intent.getId(), intent.getAmount(), intent.getCurrency(), intent.getMetadata(), intent.getClientSecret());
    }
}
