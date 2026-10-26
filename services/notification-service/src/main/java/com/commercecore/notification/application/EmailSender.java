package com.commercecore.notification.application;

public interface EmailSender {
    void sendOrderConfirmation(CheckoutCompletedEvent event, String recipient);
}
