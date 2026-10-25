package com.commercecore.payment.infrastructure.outbox;

import com.commercecore.payment.application.outbox.PaymentOutboxDispatcher;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "commercecore.payment-outbox.dispatch-enabled", havingValue = "true")
public class PaymentOutboxSchedule {
    private final PaymentOutboxDispatcher dispatcher;

    public PaymentOutboxSchedule(PaymentOutboxDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Scheduled(fixedDelayString = "${commercecore.payment-outbox.poll-delay-ms:5000}")
    public void deliverNext() {
        dispatcher.dispatchOne();
    }
}
