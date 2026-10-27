package com.commercecore.inventory;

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
    static final UUID OTHER = UUID.fromString("20000000-0000-0000-0000-000000000002");
    static final String ISSUER = "http://identity.test";
    private static final RSAKey KEY = key();
    private static final NimbusJwtEncoder ENCODER = encoder(KEY);
    private static final HttpServer JWKS = server();

    private TestIdentity() { }

    static void configure(DynamicPropertyRegistry registry) {
        registry.add("commercecore.security.issuer", () -> ISSUER);
        registry.add("commercecore.security.audience", () -> "commercecore-api");
        registry.add("commercecore.security.jwks-uri", TestIdentity::jwksUri);
    }

    static String jwksUri() {
        return "http://localhost:" + JWKS.getAddress().getPort() + "/.well-known/jwks.json";
    }

    static String serviceToken() {
        return serviceToken("inventory.internal", "");
    }

    static String serviceToken(String scope, String defect) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder()
                .issuer(defect.equals("issuer") ? "http://wrong.test" : ISSUER)
                .subject("checkout-service").issuedAt(now.minusSeconds(10))
                .notBefore(defect.equals("not-before") ? now.plusSeconds(60) : now.minusSeconds(10))
                .expiresAt(defect.equals("expired") ? now.minusSeconds(1) : now.plusSeconds(300))
                .audience(List.of(defect.equals("audience") ? "commercecore-api" : "commercecore-internal"))
                .id(UUID.randomUUID().toString()).claim("scope", scope)
                .claim("token_kind", defect.equals("kind") ? "user" : "service")
                .claim("client_id", defect.equals("client") ? "wrong-service" : "checkout-service");
        if (defect.equals("roles")) claims.claim("roles", List.of("ADMIN"));
        NimbusJwtEncoder signer = defect.equals("key") ? encoder(key()) : ENCODER;
        return signer.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).keyId("test-key").build(), claims.build())).getTokenValue();
    }

    static String bearer() {
        return "Bearer " + token(CUSTOMER, "ADMIN");
    }

    static String token(UUID customer, String role) {
        return issue(customer.toString(), role, "");
    }

    static String invalidToken(String defect) {
        return defect.equals("malformed") ? "not-a-jwt" : issue(
                defect.equals("subject") ? "not-a-uuid" : CUSTOMER.toString(), "USER", defect);
    }

    private static String issue(String subject, String role, String defect) {
        Instant now = Instant.now();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(defect.equals("issuer") ? "http://wrong.test" : ISSUER)
                .subject(subject).issuedAt(now.minusSeconds(600))
                .notBefore(defect.equals("not-before") ? now.plusSeconds(60) : now.minusSeconds(600))
                .expiresAt(defect.equals("expired") ? now.minusSeconds(1) : now.plusSeconds(600))
                .audience(List.of(defect.equals("audience") ? "wrong-api" : "commercecore-api"))
                .id(UUID.randomUUID().toString())
                .claim("roles", defect.equals("roles") ? "ADMIN" : List.of(role));
        if (defect.equals("token-kind")) claims.claim("token_kind", "service");
        NimbusJwtEncoder signer = defect.equals("key") || defect.equals("forged") ? encoder(key()) : ENCODER;
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId("test-key").type("JWT").build();
        if (defect.equals("algorithm")) {
            var symmetric = new com.nimbusds.jose.jwk.OctetSequenceKey.Builder(new java.security.SecureRandom().generateSeed(32))
                    .algorithm(com.nimbusds.jose.JWSAlgorithm.HS256).keyID("test-key").build();
            signer = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(symmetric)));
            header = JwsHeader.with(org.springframework.security.oauth2.jose.jws.MacAlgorithm.HS256).keyId("test-key").type("JWT").build();
        }
        return signer.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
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

