package com.commercecore.identity.application;

import java.util.UUID;

import com.commercecore.identity.infrastructure.persistence.IdentityStore;
import org.springframework.stereotype.Service;

@Service
public class GetNotificationContactService {
    private final IdentityStore store;

    public GetNotificationContactService(IdentityStore store) { this.store = store; }

    public String get(UUID userId) {
        return store.notificationEmail(userId).orElseThrow(() -> new NotificationContactNotFoundException(userId));
    }
}
