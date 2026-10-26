package com.commercecore.notification.application;

public class InvalidNotificationEventException extends RuntimeException {
    public InvalidNotificationEventException() {
        super("Notification identities and a microsecond-precision occurrence timestamp are required");
    }
}
