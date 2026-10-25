package com.commercecore.payment;

import java.math.BigDecimal;

import com.commercecore.payment.application.stripe.StripeAmountConverter;
import com.commercecore.payment.domain.InvalidPaymentInputException;
import com.commercecore.payment.infrastructure.stripe.StripeConfigurationException;
import com.commercecore.payment.infrastructure.stripe.StripeSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StripeAmountConverterTests {

    private final StripeAmountConverter converter = new StripeAmountConverter();

    @ParameterizedTest
    @CsvSource({"EUR,10.50,1050", "USD,1.23,123", "RON,2.00,200", "JPY,500,500",
            "KRW,123,123", "MGA,25,25", "ISK,5,500", "UGX,5,500", "HUF,1.23,123", "TWD,1.23,123"})
    void shouldUseStripeChargeRepresentation(String currency, String amount, long expected) {
        assertThat(converter.toMinorUnits(new BigDecimal(amount), currency)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({"EUR,1.001", "JPY,1.1", "ISK,1.01", "UGX,1.01", "EUR,92233720368547758.08",
            "EUR,0", "EUR,-1", "eur,1"})
    void shouldRejectAmountsThatCannotBeRepresentedExactly(String currency, String amount) {
        assertThatThrownBy(() -> converter.toMinorUnits(new BigDecimal(amount), currency))
                .isInstanceOf(InvalidPaymentInputException.class);
    }

    @Test
    void shouldRequireSecretsOnlyWhenStripeFunctionalityIsInvoked() {
        StripeSettings settings = new StripeSettings("", "");
        assertThatThrownBy(settings::requireSecretKey).isInstanceOf(StripeConfigurationException.class);
        assertThatThrownBy(settings::requireWebhookSecret).isInstanceOf(StripeConfigurationException.class);
    }
}
