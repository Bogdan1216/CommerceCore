package com.commercecore.identity.application;

public record AuthTokens(String accessToken, String refreshToken, String tokenType, long expiresIn) {
    @Override
    public String toString() {
        return "AuthTokens[credentials=REDACTED]";
    }
}
