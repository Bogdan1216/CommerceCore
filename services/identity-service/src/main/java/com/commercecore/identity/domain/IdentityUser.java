package com.commercecore.identity.domain;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public record IdentityUser(UUID id, String email, Set<Role> roles, Instant createdAt) {
    public IdentityUser {
        roles = Set.copyOf(roles);
    }
}
