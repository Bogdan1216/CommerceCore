package com.commercecore.checkout.infrastructure.outbox;

import com.commercecore.checkout.application.outbox.CheckoutNotificationOutboxDispatcher;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "commercecore.notification-outbox.dispatch-enabled", havingValue = "true")
public class CheckoutNotificationOutboxSchedule {
    private final CheckoutNotificationOutboxDispatcher dispatcher;

    public CheckoutNotificationOutboxSchedule(CheckoutNotificationOutboxDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Scheduled(fixedDelayString = "${commercecore.notification-outbox.poll-delay-ms:5000}")
    public void deliverNext() { dispatcher.dispatchOne(); }
}
