package com.commercecore.payment.application.stripe;

import java.math.BigDecimal;
import java.util.Set;

import com.commercecore.payment.domain.InvalidPaymentInputException;
import org.springframework.stereotype.Component;

@Component
public class StripeAmountConverter {

    // Charge rules, not payout rules: https://docs.stripe.com/currencies#special-cases
    private static final Set<String> ZERO_DECIMAL = Set.of("BIF", "CLP", "DJF", "GNF", "JPY", "KMF", "KRW",
            "MGA", "PYG", "RWF", "VND", "VUV", "XAF", "XOF", "XPF");

    public long toMinorUnits(BigDecimal amount, String currency) {
        if (amount == null || amount.signum() <= 0 || currency == null || !currency.matches("[A-Z]{3}")) {
            throw new InvalidPaymentInputException("A positive amount and uppercase currency are required");
        }
        try {
            if (currency.equals("ISK") || currency.equals("UGX")) {
                return Math.multiplyExact(amount.longValueExact(), 100);
            }
            return ZERO_DECIMAL.contains(currency) ? amount.longValueExact() : amount.movePointRight(2).longValueExact();
        } catch (ArithmeticException exception) {
            throw new InvalidPaymentInputException("Amount cannot be represented exactly in Stripe charge units", exception);
        }
    }
}
