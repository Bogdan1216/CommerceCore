package com.commercecore.notification;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.sun.net.httpserver.HttpServer;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;

final class TestIdentity {
    static final UUID CUSTOMER = UUID.fromString("10000000-0000-0000-0000-000000000001");
    static final String ISSUER = "http://identity.test";
    private static final RSAKey KEY = key();
    private static final NimbusJwtEncoder ENCODER = encoder(KEY);
    private static final HttpServer JWKS = server();

    private TestIdentity() { }

    static void configure(DynamicPropertyRegistry registry) {
        registry.add("commercecore.security.issuer", () -> ISSUER);
        registry.add("commercecore.security.jwks-uri", TestIdentity::jwksUri);
    }

    static String jwksUri() {
        return "http://localhost:" + JWKS.getAddress().getPort() + "/.well-known/jwks.json";
    }

    static String serviceToken() {
        return serviceToken("notification.internal", "");
    }

    static String serviceToken(String scope, String defect) {
        return serviceToken("checkout-service", scope, defect);
    }

    static String serviceToken(String client, String scope, String defect) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder()
                .issuer(defect.equals("issuer") ? "http://wrong.test" : ISSUER)
                .subject(client).issuedAt(now.minusSeconds(10))
                .notBefore(defect.equals("not-before") ? now.plusSeconds(60) : now.minusSeconds(10))
                .expiresAt(defect.equals("expired") ? now.minusSeconds(1) : now.plusSeconds(300))
                .audience(List.of(defect.equals("audience") ? "commercecore-api" : "commercecore-internal"))
                .id(UUID.randomUUID().toString()).claim("scope", scope)
                .claim("token_kind", defect.equals("kind") ? "user" : "service")
                .claim("client_id", defect.equals("client") ? "wrong-service" : client);
        if (defect.equals("roles")) claims.claim("roles", List.of("ADMIN"));
        NimbusJwtEncoder signer = defect.equals("key") ? encoder(key()) : ENCODER;
        return signer.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).keyId("test-key").build(), claims.build())).getTokenValue();
    }

    static String token(UUID customer, String role) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer(ISSUER).subject(customer.toString())
                .issuedAt(now.minusSeconds(10)).notBefore(now.minusSeconds(10)).expiresAt(now.plusSeconds(300))
                .audience(List.of("commercecore-api")).id(UUID.randomUUID().toString())
                .claim("roles", List.of(role)).build();
        return ENCODER.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).keyId("test-key").build(), claims)).getTokenValue();
    }

    private static NimbusJwtEncoder encoder(RSAKey key) {
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
    }

    private static RSAKey key() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            var pair = generator.generateKeyPair();
            return new RSAKey.Builder((RSAPublicKey) pair.getPublic()).privateKey(pair.getPrivate())
                    .keyID("test-key").build();
        } catch (java.security.GeneralSecurityException exception) {
            throw new AssertionError("Cannot generate test signing key", exception);
        }
    }

    private static HttpServer server() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            byte[] json = new JWKSet(KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            server.createContext("/.well-known/jwks.json", exchange -> {
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, json.length);
                try (var output = exchange.getResponseBody()) { output.write(json); }
            });
            server.start();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
            return server;
        } catch (java.io.IOException exception) {
            throw new AssertionError("Cannot start local test JWKS", exception);
        }
    }
}

