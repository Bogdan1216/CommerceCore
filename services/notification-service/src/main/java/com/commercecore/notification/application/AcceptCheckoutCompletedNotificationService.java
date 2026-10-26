package com.commercecore.notification.application;

import com.commercecore.notification.infrastructure.persistence.NotificationStore;
import org.springframework.stereotype.Service;

@Service
public class AcceptCheckoutCompletedNotificationService {
    private final NotificationStore store;

    public AcceptCheckoutCompletedNotificationService(NotificationStore store) {
        this.store = store;
    }

    public void accept(CheckoutCompletedEvent event) {
        store.accept(event);
    }
}
