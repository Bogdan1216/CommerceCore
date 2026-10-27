package com.commercecore.payment.infrastructure.stripe;

import com.commercecore.payment.application.stripe.StripeIntent;
import com.commercecore.payment.application.stripe.StripeIntentRequest;
import com.commercecore.payment.application.stripe.StripePaymentGateway;
import com.stripe.StripeClient;
import com.stripe.exception.StripeException;
import com.stripe.net.RequestOptions;
import com.stripe.param.PaymentIntentCreateParams;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

// Compiled into the separate system-test image only, never the production application JAR.
@Configuration
public class SystemStripeConfiguration {
    @Bean
    @Primary
    StripePaymentGateway systemStripeGateway(@Value("${SYSTEM_STRIPE_URL}") String url, StripeSettings settings) {
        String key = settings.requireSecretKey();
        if (!url.equals("http://stripe-fixture:19090") || !key.startsWith("sk_test_system_")) {
            throw new IllegalStateException("The isolated system fixture requires its internal provider and synthetic key");
        }
        StripeClient client = StripeClient.builder().setApiKey(key).setApiBase(url).build();
        return new StripePaymentGateway() {
            @Override
            public StripeIntent create(StripeIntentRequest request) {
                var params = PaymentIntentCreateParams.builder().setAmount(request.amount()).setCurrency(request.currency())
                        .putMetadata("paymentAttemptId", request.paymentAttemptId().toString())
                        .putMetadata("orderId", request.orderId().toString()).build();
                try {
                    return StripeSdkPaymentGateway.toIntent(client.v1().paymentIntents().create(params,
                            RequestOptions.builder().setIdempotencyKey(request.idempotencyKey()).setMaxNetworkRetries(0).build()));
                } catch (StripeException failure) {
                    throw new StripeGatewayException(failure);
                }
            }

            @Override
            public StripeIntent retrieve(String id) {
                try {
                    return StripeSdkPaymentGateway.toIntent(client.v1().paymentIntents().retrieve(id,
                            RequestOptions.builder().setMaxNetworkRetries(0).build()));
                } catch (StripeException failure) {
                    throw new StripeGatewayException(failure);
                }
            }
        };
    }
}
