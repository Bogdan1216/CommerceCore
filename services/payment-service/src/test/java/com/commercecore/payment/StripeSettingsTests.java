package com.commercecore.payment;

import com.commercecore.payment.infrastructure.stripe.StripeConfigurationException;
import com.commercecore.payment.infrastructure.stripe.StripeSettings;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StripeSettingsTests {
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "sk_live_fixture", "rk_live_fixture", "pk_test_fixture",
            "not-a-stripe-key", "sk_test_", "rk_test_"})
    void shouldRejectMissingLivePublicOrMalformedServerKeys(String key) {
        StripeSettings settings = new StripeSettings(key, "");

        assertThatThrownBy(settings::requireSecretKey).isInstanceOf(StripeConfigurationException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"sk_test_fixture", "rk_test_fixture"})
    void shouldAcceptTestSecretAndRestrictedServerKeys(String key) {
        assertThat(new StripeSettings(key, "").requireSecretKey()).isEqualTo(key);
    }
}
