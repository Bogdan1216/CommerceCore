package com.commercecore.notification.infrastructure.email;

import com.commercecore.notification.application.CheckoutCompletedEvent;
import com.commercecore.notification.application.EmailSender;
import com.commercecore.notification.application.NotificationDeliveryException;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
public class SmtpOrderConfirmationEmailSender implements EmailSender {
    public static final String SUBJECT = "Your CommerceCore order is confirmed";
    private final JavaMailSender mail;
    private final String from;

    public SmtpOrderConfirmationEmailSender(JavaMailSender mail, @Value("${commercecore.mail.from}") String from) {
        this.mail = mail;
        this.from = from;
        try {
            new InternetAddress(from, true).validate();
        } catch (AddressException failure) {
            throw new IllegalStateException("A valid notification sender address is required", failure);
        }
    }

    @Override
    public void sendOrderConfirmation(CheckoutCompletedEvent event, String recipient) {
        validateRecipient(recipient);
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(recipient);
        message.setSubject(SUBJECT);
        message.setText("Your order " + event.orderId() + " is confirmed.\n\n"
                + "Your checkout has completed successfully.\n"
                + "Keep your order reference when contacting support.\n");
        try {
            mail.send(message);
        } catch (MailAuthenticationException | MailParseException failure) {
            throw new NotificationDeliveryException(NotificationDeliveryException.Kind.PERMANENT,
                    "SMTP configuration or message rejected", failure);
        } catch (MailSendException failure) {
            boolean invalid = failure.getFailedMessages().values().stream().anyMatch(this::invalidAddress);
            throw new NotificationDeliveryException(invalid ? NotificationDeliveryException.Kind.PERMANENT
                    : NotificationDeliveryException.Kind.RETRYABLE, invalid ? "SMTP recipient rejected" : "SMTP transport unavailable", failure);
        } catch (MailException failure) {
            throw new NotificationDeliveryException(NotificationDeliveryException.Kind.RETRYABLE,
                    "SMTP transport unavailable", failure);
        }
    }

    private void validateRecipient(String recipient) {
        try {
            if (recipient == null || recipient.isBlank() || recipient.contains("\r") || recipient.contains("\n")) {
                throw new AddressException("Missing or unsafe notification contact");
            }
            InternetAddress address = new InternetAddress(recipient, true);
            address.validate();
            if (!recipient.equals(address.getAddress()) || address.getPersonal() != null) {
                throw new AddressException("A single notification mailbox is required");
            }
        } catch (AddressException failure) {
            throw new NotificationDeliveryException(NotificationDeliveryException.Kind.PERMANENT,
                    "Notification contact is invalid", failure);
        }
    }

    private boolean invalidAddress(Exception failure) {
        return failure instanceof SendFailedException rejected && rejected.getInvalidAddresses() != null
                && rejected.getInvalidAddresses().length > 0;
    }
}
