package com.commercecore.payment.application;

import java.util.UUID;

import com.commercecore.payment.domain.InvalidPaymentInputException;
import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
import com.commercecore.payment.infrastructure.persistence.PaymentAttemptRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GetPaymentAttemptService {

    private final PaymentAttemptRepository paymentAttemptRepository;

    public GetPaymentAttemptService(PaymentAttemptRepository paymentAttemptRepository) {
        this.paymentAttemptRepository = paymentAttemptRepository;
    }

    @Transactional(readOnly = true)
    public PaymentAttempt get(UUID paymentId) {
        if (paymentId == null) {
            throw new InvalidPaymentInputException("Payment ID is required");
        }
        return paymentAttemptRepository.findById(paymentId)
                .orElseThrow(() -> new PaymentAttemptNotFoundException(paymentId));
    }
}
