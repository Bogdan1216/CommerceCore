package com.commercecore.identity.api;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import com.commercecore.identity.domain.IdentityUser;
import com.commercecore.identity.domain.Role;

public record IdentityUserResponse(UUID id, String email, Set<Role> roles, Instant createdAt) {
    public static IdentityUserResponse from(IdentityUser user) {
        return new IdentityUserResponse(user.id(), user.email(), user.roles(), user.createdAt());
    }
}
