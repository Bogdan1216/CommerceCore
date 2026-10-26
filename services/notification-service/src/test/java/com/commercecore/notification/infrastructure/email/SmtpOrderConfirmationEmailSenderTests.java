package com.commercecore.notification.infrastructure.email;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.commercecore.notification.application.CheckoutCompletedEvent;
import com.commercecore.notification.application.NotificationDeliveryException;
import jakarta.mail.Address;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.InternetAddress;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class SmtpOrderConfirmationEmailSenderTests {
    private final JavaMailSender mail = mock(JavaMailSender.class);
    private final SmtpOrderConfirmationEmailSender sender = new SmtpOrderConfirmationEmailSender(mail, "sender@notification.test");
    private final CheckoutCompletedEvent event = new CheckoutCompletedEvent(UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID(), Instant.parse("2026-10-26T12:00:00Z"));

    @ParameterizedTest
    @ValueSource(strings = {"not-an-email", "one@example.test,two@example.test", "one@example.test\r\nBcc: other@example.test"})
    void shouldRejectAnUnusableOrMultipleRecipientBeforeSmtp(String recipient) {
        assertThatThrownBy(() -> sender.sendOrderConfirmation(event, recipient))
                .isInstanceOfSatisfying(NotificationDeliveryException.class,
                        failure -> assertThat(failure.kind()).isEqualTo(NotificationDeliveryException.Kind.PERMANENT));
        verifyNoInteractions(mail);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldClassifyReliableInvalidAddressEvidenceAndTransportFailureWithoutLeakingProviderDetail(boolean invalid) throws Exception {
        String recipient = "private-recipient@notification.test";
        Address[] rejected = invalid ? new Address[]{new InternetAddress(recipient)} : null;
        var smtp = new SendFailedException("Provider detail " + recipient, null, null, null, rejected);
        var failure = new MailSendException(Map.of(new SimpleMailMessage(), smtp));
        doThrow(failure).when(mail).send(any(SimpleMailMessage.class));
        assertThatThrownBy(() -> sender.sendOrderConfirmation(event, recipient))
                .isInstanceOfSatisfying(NotificationDeliveryException.class, wrapped -> {
                    assertThat(wrapped.kind()).isEqualTo(invalid ? NotificationDeliveryException.Kind.PERMANENT : NotificationDeliveryException.Kind.RETRYABLE);
                    assertThat(wrapped.getMessage()).doesNotContain(recipient, "Provider detail");
                    assertThat(wrapped.getCause()).isSameAs(failure);
                });
    }

    @Test
    void shouldTreatRejectedSmtpCredentialsAsTerminalWithoutExposingTheDiagnostic() {
        var failure = new MailAuthenticationException("Sensitive SMTP credential diagnostic");
        doThrow(failure).when(mail).send(any(SimpleMailMessage.class));
        assertThatThrownBy(() -> sender.sendOrderConfirmation(event, "recipient@notification.test"))
                .isInstanceOfSatisfying(NotificationDeliveryException.class, wrapped -> {
                    assertThat(wrapped.kind()).isEqualTo(NotificationDeliveryException.Kind.PERMANENT);
                    assertThat(wrapped.getMessage()).doesNotContain("Sensitive SMTP credential diagnostic");
                    assertThat(wrapped.getCause()).isSameAs(failure);
                });
    }
}
