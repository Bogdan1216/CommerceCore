package com.commercecore.identity.application;

import java.util.UUID;

public class NotificationContactNotFoundException extends RuntimeException {
    public NotificationContactNotFoundException(UUID userId) {
        super("Notification contact not found for user " + userId);
    }
}
