package com.commercecore.payment;

import java.util.Map;
import java.util.UUID;

import com.commercecore.payment.application.stripe.StripeIntent;
import com.commercecore.payment.application.stripe.StripeIntentRequest;
import com.commercecore.payment.infrastructure.stripe.StripeGatewayException;
import com.commercecore.payment.infrastructure.stripe.StripeConfigurationException;
import com.commercecore.payment.infrastructure.stripe.StripeSdkPaymentGateway;
import com.commercecore.payment.infrastructure.stripe.StripeSettings;
import com.stripe.StripeClient;
import com.stripe.exception.ApiConnectionException;
import com.stripe.model.PaymentIntent;
import com.stripe.net.RequestOptions;
import com.stripe.param.PaymentIntentCreateParams;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class StripeSdkPaymentGatewayTests {

    @ParameterizedTest
    @ValueSource(strings = {"sk_live_fixture", "rk_live_fixture"})
    void shouldRejectLiveKeysBeforeConstructingAnSdkClient(String key) {
        try (MockedConstruction<StripeClient> clients = mockConstruction(StripeClient.class)) {
            StripeSdkPaymentGateway gateway = new StripeSdkPaymentGateway(new StripeSettings(key, ""));

            assertThatThrownBy(() -> gateway.retrieve("pi_local_test"))
                    .isInstanceOf(StripeConfigurationException.class);
            assertThat(clients.constructed()).isEmpty();
        }
    }

    @Test
    void shouldSendAuthoritativeMetadataAndIdempotencyThroughTheOfficialSdk() throws com.stripe.exception.StripeException {
        UUID paymentId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        String secret = "sk_test_" + StripeTestEvents.newSecret();
        String clientSecret = StripeTestEvents.newSecret();
        PaymentIntent remote = new PaymentIntent();
        remote.setId("pi_local_test");
        remote.setAmount(1050L);
        remote.setCurrency("eur");
        remote.setMetadata(Map.of("paymentAttemptId", paymentId.toString(), "orderId", orderId.toString()));
        remote.setClientSecret(clientSecret);
        try (MockedConstruction<StripeClient> clients = mockConstruction(StripeClient.class,
                withSettings().defaultAnswer(RETURNS_DEEP_STUBS), (client, context) -> {
                    when(client.v1().paymentIntents().create(any(PaymentIntentCreateParams.class), any(RequestOptions.class)))
                            .thenReturn(remote);
                })) {
            StripeSdkPaymentGateway gateway = new StripeSdkPaymentGateway(new StripeSettings(secret, ""));
            StripeIntent result = gateway.create(new StripeIntentRequest(paymentId, orderId, 1050, "eur", "stable-key"));

            ArgumentCaptor<PaymentIntentCreateParams> params = ArgumentCaptor.forClass(PaymentIntentCreateParams.class);
            ArgumentCaptor<RequestOptions> options = ArgumentCaptor.forClass(RequestOptions.class);
            verify(clients.constructed().getFirst().v1().paymentIntents()).create(params.capture(), options.capture());
            assertThat(params.getValue().getAmount()).isEqualTo(1050L);
            assertThat(params.getValue().getCurrency()).isEqualTo("eur");
            assertThat(params.getValue().getMetadata()).containsEntry("paymentAttemptId", paymentId.toString())
                    .containsEntry("orderId", orderId.toString());
            assertThat(options.getValue().getIdempotencyKey()).isEqualTo("stable-key");
            assertThat(options.getValue().getMaxNetworkRetries()).isZero();
            assertThat(result.clientSecret()).isEqualTo(clientSecret);
            assertThat(result.toString()).doesNotContain(clientSecret);
        }
    }

    @Test
    void shouldPreserveNetworkFailureWithoutTurningItIntoPaymentFailure() {
        ApiConnectionException networkFailure = new ApiConnectionException("Simulated network failure");
        try (MockedConstruction<StripeClient> clients = mockConstruction(StripeClient.class,
                withSettings().defaultAnswer(RETURNS_DEEP_STUBS), (client, context) -> {
                    when(client.v1().paymentIntents().retrieve(any(String.class), any(RequestOptions.class)))
                            .thenThrow(networkFailure);
                })) {
            StripeSdkPaymentGateway gateway = new StripeSdkPaymentGateway(new StripeSettings("sk_test_" + StripeTestEvents.newSecret(), ""));
            assertThatThrownBy(() -> gateway.retrieve("pi_local_test")).isInstanceOf(StripeGatewayException.class)
                    .hasCause(networkFailure);
            assertThat(clients.constructed()).hasSize(1);
        }
    }
}
