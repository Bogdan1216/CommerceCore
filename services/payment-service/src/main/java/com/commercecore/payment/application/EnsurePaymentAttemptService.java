package com.commercecore.payment.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.commercecore.payment.domain.InvalidPaymentInputException;
import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
import com.commercecore.payment.infrastructure.persistence.PaymentAttemptRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EnsurePaymentAttemptService {
    private final JdbcTemplate jdbc;
    private final PaymentAttemptRepository attempts;

    public EnsurePaymentAttemptService(JdbcTemplate jdbc, PaymentAttemptRepository attempts) {
        this.jdbc = jdbc;
        this.attempts = attempts;
    }

    @Transactional
    public PaymentAttempt ensure(UUID customerId, UUID paymentId, UUID checkoutId, UUID orderId, BigDecimal amount, String currency) {
        requireCheckoutIdentity(customerId, paymentId, checkoutId);
        Instant now = Instant.now();
        PaymentAttempt candidate = new PaymentAttempt(customerId, paymentId, checkoutId, orderId, amount, currency, now, now);
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", row -> { }, "checkout:" + checkoutId);
        if (jdbc.queryForObject("SELECT count(*) FROM payment.payment_attempts WHERE checkout_id = ? AND id <> ?",
                Long.class, checkoutId, paymentId) != 0) {
            throw new PaymentIdentityConflictException();
        }
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", row -> { }, paymentId.toString());
        PaymentAttempt existing = attempts.findById(paymentId).orElse(null);
        if (existing == null) {
            return attempts.saveAndFlush(candidate);
        }
        if (!existing.getCustomerId().equals(customerId) || !Objects.equals(existing.getCheckoutId(), checkoutId) || !existing.getOrderId().equals(orderId)
                || existing.getAmount().compareTo(amount) != 0 || !existing.getCurrency().equals(currency)) {
            throw new PaymentIdentityConflictException();
        }
        return existing;
    }

    static void requireCheckoutIdentity(UUID customerId, UUID paymentId, UUID checkoutId) {
        if (customerId == null || paymentId == null || checkoutId == null) {
            throw new InvalidPaymentInputException("Payment and checkout IDs are required");
        }
    }
}
