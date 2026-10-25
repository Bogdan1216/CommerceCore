package com.commercecore.identity.infrastructure.security;

import java.net.URI;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("identity.jwt")
public record TokenSettings(String issuer, String audience, Duration accessLifetime, Duration refreshLifetime) {
    public TokenSettings {
        if (issuer == null || !(issuer.startsWith("https://") || issuer.startsWith("http://"))
                || URI.create(issuer).getHost() == null || audience == null || audience.isBlank()
                || accessLifetime == null || accessLifetime.compareTo(Duration.ofSeconds(1)) < 0
                || accessLifetime.compareTo(Duration.ofHours(1)) > 0
                || refreshLifetime == null || refreshLifetime.compareTo(Duration.ofSeconds(1)) < 0
                || refreshLifetime.compareTo(Duration.ofDays(90)) > 0) {
            throw new IllegalArgumentException("Identity issuer, audience and bounded token lifetimes must be configured");
        }
    }
}
