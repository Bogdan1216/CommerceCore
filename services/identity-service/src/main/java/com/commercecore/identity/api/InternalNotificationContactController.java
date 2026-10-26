package com.commercecore.identity.api;

import java.util.UUID;

import com.commercecore.identity.application.GetNotificationContactService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class InternalNotificationContactController {
    public record NotificationContactResponse(String email) {
        @Override public String toString() { return "NotificationContactResponse[email=REDACTED]"; }
    }
    private final GetNotificationContactService contacts;

    public InternalNotificationContactController(GetNotificationContactService contacts) { this.contacts = contacts; }

    @GetMapping("/internal/v1/users/{userId}/notification-contact")
    public ResponseEntity<NotificationContactResponse> get(@PathVariable UUID userId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new NotificationContactResponse(contacts.get(userId)));
    }
}
