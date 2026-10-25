package com.commercecore.payment.application;

import java.time.Instant;
import java.util.UUID;

import com.commercecore.payment.domain.InvalidPaymentInputException;
import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
import com.commercecore.payment.infrastructure.persistence.PaymentAttemptRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CreatePaymentAttemptService {

    private final PaymentAttemptRepository paymentAttemptRepository;

    public CreatePaymentAttemptService(PaymentAttemptRepository paymentAttemptRepository) {
        this.paymentAttemptRepository = paymentAttemptRepository;
    }

    @Transactional
    public PaymentAttempt create(CreatePaymentAttemptCommand command) {
        if (command == null || command.customerId() == null) {
            throw new InvalidPaymentInputException("Payment attempt command is required");
        }
        Instant now = Instant.now();
        return paymentAttemptRepository.saveAndFlush(new PaymentAttempt(command.customerId(), UUID.randomUUID(), command.orderId(),
                command.amount(), command.currency(), now, now));
    }
}
