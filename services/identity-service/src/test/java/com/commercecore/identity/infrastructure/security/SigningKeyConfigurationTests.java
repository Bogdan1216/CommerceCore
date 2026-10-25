package com.commercecore.identity.infrastructure.security;

import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SigningKeyConfigurationTests {
    @Test
    void shouldFailStartupWithoutExternalSigningKeyConfiguration() {
        new ApplicationContextRunner()
                .withUserConfiguration(IdentitySecurityConfiguration.class)
                .withBean(PropertySourcesPlaceholderConfigurer.class, PropertySourcesPlaceholderConfigurer::new)
                .withPropertyValues("identity.jwt.issuer=http://localhost:8086",
                        "identity.jwt.audience=commercecore-api", "identity.jwt.access-lifetime=PT15M",
                        "identity.jwt.refresh-lifetime=P30D")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("identity.jwt.private-key-path");
                });
    }

    @Test
    void shouldRejectUnavailableExternalKeysInsteadOfGeneratingAReplacement() {
        String missingPath = Path.of(System.getProperty("java.io.tmpdir"), UUID.randomUUID() + ".pem").toString();
        assertThatThrownBy(() -> new IdentitySecurityConfiguration().signingKeys(missingPath, missingPath, "test"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("External Identity RSA signing-key configuration is invalid");
    }

    @Test
    void shouldRejectMismatchedRsaKeyPairs() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair first = generator.generateKeyPair();
        KeyPair second = generator.generateKeyPair();
        assertThatThrownBy(() -> new SigningKeys((RSAPublicKey) first.getPublic(),
                (RSAPrivateKey) second.getPrivate(), "test")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRejectWeakRsaKeys() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(1024);
        KeyPair weak = generator.generateKeyPair();
        assertThatThrownBy(() -> new SigningKeys((RSAPublicKey) weak.getPublic(),
                (RSAPrivateKey) weak.getPrivate(), "test")).isInstanceOf(IllegalArgumentException.class);
    }
}
