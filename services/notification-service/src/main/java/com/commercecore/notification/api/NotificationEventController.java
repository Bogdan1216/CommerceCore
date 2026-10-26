package com.commercecore.notification.api;

import java.util.UUID;

import com.commercecore.notification.application.AcceptCheckoutCompletedNotificationService;
import com.commercecore.notification.application.CheckoutCompletedEvent;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class NotificationEventController {
    private final AcceptCheckoutCompletedNotificationService notifications;

    public NotificationEventController(AcceptCheckoutCompletedNotificationService notifications) {
        this.notifications = notifications;
    }

    @PutMapping("/internal/v1/notification-events/{eventId}")
    public ResponseEntity<Void> accept(@PathVariable UUID eventId, @Valid @RequestBody CheckoutCompletedRequest request) {
        notifications.accept(new CheckoutCompletedEvent(eventId, request.checkoutId(), request.orderId(),
                request.customerId(), request.occurredAt()));
        return ResponseEntity.accepted().build();
    }
}
