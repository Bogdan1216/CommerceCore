package com.commercecore.identity.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CredentialsRequest(@NotBlank @Size(max = 254) String email,
                                 @NotNull @Size(max = 256) String password) {
    @Override
    public String toString() {
        return "CredentialsRequest[credentials=REDACTED]";
    }
}
