package com.commercecore.notification.application;

public class NotificationEventConflictException extends RuntimeException {
    public NotificationEventConflictException() {
        super("The notification identity is already associated with a different immutable event");
    }
}
