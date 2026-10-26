package com.commercecore.notification.infrastructure.scheduling;

import com.commercecore.notification.application.NotificationDeliveryWorker;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "commercecore.notifications.delivery-enabled", havingValue = "true")
public class NotificationDeliverySchedule {
    private final NotificationDeliveryWorker worker;

    public NotificationDeliverySchedule(NotificationDeliveryWorker worker) {
        this.worker = worker;
    }

    @Scheduled(fixedDelayString = "${commercecore.notifications.poll-delay-ms:5000}")
    public void deliverNext() {
        worker.deliverNext();
    }
}
