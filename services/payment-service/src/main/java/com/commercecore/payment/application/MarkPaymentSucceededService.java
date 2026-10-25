package com.commercecore.payment.application;

import java.util.UUID;

import com.commercecore.payment.domain.InvalidPaymentInputException;
import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
import com.commercecore.payment.infrastructure.persistence.PaymentAttemptRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MarkPaymentSucceededService {

    private final PaymentAttemptRepository paymentAttemptRepository;

    public MarkPaymentSucceededService(PaymentAttemptRepository paymentAttemptRepository) {
        this.paymentAttemptRepository = paymentAttemptRepository;
    }

    @Transactional
    public PaymentAttempt markSucceeded(UUID paymentId) {
        if (paymentId == null) {
            throw new InvalidPaymentInputException("Payment ID is required");
        }
        PaymentAttempt attempt = paymentAttemptRepository.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new PaymentAttemptNotFoundException(paymentId));
        attempt.markSucceeded();
        return paymentAttemptRepository.saveAndFlush(attempt);
    }
}
