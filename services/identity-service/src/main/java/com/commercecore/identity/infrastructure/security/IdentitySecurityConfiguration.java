package com.commercecore.identity.infrastructure.security;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

@Configuration
@EnableConfigurationProperties(TokenSettings.class)
public class IdentitySecurityConfiguration {
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        String id = "pbkdf2-sha256-600k-v1";
        PasswordEncoder adaptive = new Pbkdf2PasswordEncoder("", 16, 600_000,
                Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256);
        return new DelegatingPasswordEncoder(id, Map.of(id, adaptive));
    }

    @Bean
    SigningKeys signingKeys(@Value("${identity.jwt.private-key-path}") String privatePath,
            @Value("${identity.jwt.public-key-path}") String publicPath, @Value("${identity.jwt.key-id}") String keyId) {
        try (InputStream privateInput = Files.newInputStream(Path.of(privatePath));
                InputStream publicInput = Files.newInputStream(Path.of(publicPath))) {
            RSAPrivateKey privateKey = RsaKeyConverters.pkcs8().convert(privateInput);
            RSAPublicKey publicKey = RsaKeyConverters.x509().convert(publicInput);
            return new SigningKeys(publicKey, privateKey, keyId);
        } catch (IOException | IllegalArgumentException exception) {
            throw new IllegalStateException("External Identity RSA signing-key configuration is invalid", exception);
        }
    }

    @Bean
    JwtEncoder jwtEncoder(SigningKeys keys) {
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(keys.signingKey())));
    }

    @Bean
    @Primary
    JwtDecoder jwtDecoder(SigningKeys keys, TokenSettings settings, Clock clock) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(keys.publicKey())
                .signatureAlgorithm(SignatureAlgorithm.RS256).build();
        JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(clock);
        timestamps.setAllowEmptyExpiryClaim(false);
        timestamps.setAllowEmptyNotBeforeClaim(false);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamps,
                new JwtIssuerValidator(settings.issuer()), jwt -> {
                    Object roles = jwt.getClaims().get("roles");
                    boolean validRoles = roles instanceof List<?> list && !list.isEmpty()
                            && list.stream().allMatch(role -> role instanceof String
                                && Set.of("USER", "ADMIN").contains(role));
                    boolean validSubject;
                    try {
                        validSubject = jwt.getSubject() != null
                                && UUID.fromString(jwt.getSubject()).toString().equals(jwt.getSubject());
                    } catch (IllegalArgumentException exception) {
                        validSubject = false;
                    }
                    boolean valid = validSubject && validRoles && !jwt.getClaims().containsKey("token_kind")
                            && jwt.getAudience() != null
                            && jwt.getAudience().contains(settings.audience())
                            && keys.keyId().equals(jwt.getHeaders().get("kid")) && jwt.getId() != null && !jwt.getId().isBlank()
                            && jwt.getIssuedAt() != null && !jwt.getIssuedAt().isAfter(clock.instant())
                            && jwt.getExpiresAt() != null && clock.instant().isBefore(jwt.getExpiresAt());
                    return valid ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(
                            new OAuth2Error("invalid_token", "Invalid access token", null));
                }));
        return decoder;
    }
}
