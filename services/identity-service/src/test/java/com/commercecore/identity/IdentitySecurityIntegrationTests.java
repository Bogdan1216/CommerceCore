package com.commercecore.identity;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import javax.sql.DataSource;

import com.commercecore.identity.api.CredentialsRequest;
import com.commercecore.identity.api.RefreshRequest;
import com.commercecore.identity.application.AuthTokens;
import com.commercecore.identity.application.AuthenticationService;
import com.commercecore.identity.domain.IdentityUser;
import com.commercecore.identity.infrastructure.persistence.IdentityStore;
import com.commercecore.identity.infrastructure.security.RefreshCredentials;
import com.commercecore.identity.infrastructure.security.SigningKeys;
import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.OctetSequenceKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@Timeout(120)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class IdentitySecurityIntegrationTests {
    private static final Instant NOW = Instant.parse("2026-10-25T12:00:00Z");
    private static final String EMAIL = "buyer@example.test";
    private static final String PASSWORD = "  Unicode ü secret " + UUID.randomUUID() + "  ";
    private static final SigningKeys TEST_KEYS = IdentityTestKeys.generate("identity-test");
    private static final IdentityTestKeys.MutableClock TEST_CLOCK = new IdentityTestKeys.MutableClock();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Container @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @TestBean(name = "signingKeys", methodName = "testKeys")
    private SigningKeys keys;
    @TestBean(name = "clock", methodName = "testClock")
    private Clock clock;

    static SigningKeys testKeys() { return TEST_KEYS; }
    static Clock testClock() { return TEST_CLOCK; }

    private final int port;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final PasswordEncoder passwords;
    private final JwtDecoder decoder;
    private final JwtEncoder encoder;
    private final JwtAuthenticationConverter authentication;
    private final RefreshCredentials refresh;
    private final AuthenticationService auth;
    private final DataSource dataSource;

    @Autowired
    IdentitySecurityIntegrationTests(@LocalServerPort int port, JdbcTemplate jdbc, ObjectMapper json,
            PasswordEncoder passwords, JwtDecoder decoder, JwtEncoder encoder,
            JwtAuthenticationConverter authentication, RefreshCredentials refresh,
            AuthenticationService auth, DataSource dataSource) {
        this.port = port;
        this.jdbc = jdbc;
        this.json = json;
        this.passwords = passwords;
        this.decoder = decoder;
        this.encoder = encoder;
        this.authentication = authentication;
        this.refresh = refresh;
        this.auth = auth;
        this.dataSource = dataSource;
    }

    @BeforeEach
    void setup() {
        TEST_CLOCK.set(NOW);
        jdbc.update("DELETE FROM identity.refresh_tokens");
        jdbc.update("DELETE FROM identity.refresh_families");
        jdbc.update("DELETE FROM identity.user_roles");
        jdbc.update("DELETE FROM identity.users");
    }

    @ParameterizedTest
    @ValueSource(strings = {"checkout-service", "payment-service", "notification-service"})
    void shouldIssueOnlyShortLivedSignedMachineTokensWithAllowedScopes(String client) throws Exception {
        TEST_CLOCK.set(Instant.now());
        String scope = switch (client) {
            case "checkout-service" -> "inventory.internal cart.internal order.internal payment.internal notification.internal";
            case "payment-service" -> "checkout.internal";
            default -> "identity.internal";
        };
        var response = machineToken(client, "test-only-" + client.replace("-service", "") + "-client-credential", scope, "client_credentials");
        assertThat(response.statusCode()).isEqualTo(200);
        Map<String, Object> body = JsonPath.read(response.body(), "$");
        assertThat(body).doesNotContainKey("refresh_token");
        assertThat(((Number) body.get("expires_in")).longValue()).isBetween(299L, 300L);
        String token = (String) body.get("access_token");
        var signed = com.nimbusds.jwt.SignedJWT.parse(token);
        assertThat(signed.verify(new com.nimbusds.jose.crypto.RSASSAVerifier(keys.publicKey()))).isTrue();
        assertThat(signed.getHeader().getAlgorithm().getName()).isEqualTo("RS256");
        assertThat(signed.getHeader().getKeyID()).isEqualTo(keys.keyId());
        var claims = signed.getJWTClaimsSet();
        assertThat(claims.getIssuer()).isEqualTo("http://localhost:8086");
        assertThat(claims.getAudience()).containsExactly("commercecore-internal");
        assertThat(claims.getSubject()).isEqualTo(client);
        assertThat(claims.getStringClaim("client_id")).isEqualTo(client);
        assertThat(claims.getStringClaim("token_kind")).isEqualTo("service");
        assertThat(claims.getClaims()).doesNotContainKey("roles");
        assertThat(claims.getNotBeforeTime()).isNotNull();
        assertThat(claims.getJWTID()).isNotBlank();
        assertThat(Duration.between(claims.getIssueTime().toInstant(), claims.getExpirationTime().toInstant())).isEqualTo(Duration.ofMinutes(5));
        assertThat(claims.getStringListClaim("scope")).containsExactlyInAnyOrder(scope.split(" "));
        assertThat(request("GET", "/api/v1/auth/me", null, token).statusCode()).isEqualTo(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"secret", "client", "scope", "grant"})
    void shouldRejectUntrustedMachineCredentialsAndCapabilities(String defect) {
        var response = machineToken(defect.equals("client") ? "unknown-service" : "checkout-service",
                defect.equals("secret") ? "wrong-test-only-credential" : "test-only-checkout-client-credential",
                defect.equals("scope") ? "checkout.internal" : "inventory.internal",
                defect.equals("grant") ? "password" : "client_credentials");
        assertThat(response.statusCode()).isEqualTo(defect.equals("secret") || defect.equals("client") ? 401 : 400);
        assertThat(response.body()).doesNotContain("test-only-checkout-client-credential", "wrong-test-only-credential", "access_token");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/oauth2/authorize", "/oauth2/introspect", "/oauth2/revoke", "/oauth2/jwks", "/.well-known/oauth-authorization-server", "/connect/register", "/userinfo"})
    void shouldNotExposeUnusedAuthorizationServerProtocolEndpoints(String path) {
        var response = request("GET", path, null, null);
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().allValues("Location")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "user", "admin", "checkout-service", "payment-service", "notification-service", "expired", "audience", "kind"})
    void shouldExposeOnlyMinimalContactToTheNotificationCapability(String caller) {
        assertThat(register(EMAIL, PASSWORD).statusCode()).isEqualTo(201);
        UUID userId = jdbc.queryForObject("SELECT id FROM identity.users", UUID.class);
        String token = null;
        if (caller.equals("user") || caller.equals("admin")) {
            if (caller.equals("admin")) jdbc.update("UPDATE identity.user_roles SET role = 'ADMIN' WHERE user_id = ?", userId);
            token = tokens(login(EMAIL, PASSWORD)).accessToken();
        } else if (caller.endsWith("-service")) {
            String scope = switch (caller) {
                case "checkout-service" -> "notification.internal";
                case "payment-service" -> "checkout.internal";
                default -> "identity.internal";
            };
            var issued = machineToken(caller, "test-only-" + caller.replace("-service", "") + "-client-credential", scope, "client_credentials");
            assertThat(issued.statusCode()).isEqualTo(200);
            token = JsonPath.read(issued.body(), "$.access_token");
        } else if (!caller.equals("missing")) {
            var claims = JwtClaimsSet.builder().issuer("http://localhost:8086").subject("notification-service")
                    .issuedAt(clock.instant().minusSeconds(600)).notBefore(clock.instant().minusSeconds(600)).id(UUID.randomUUID().toString())
                    .expiresAt(caller.equals("expired") ? clock.instant().minusSeconds(1) : clock.instant().plusSeconds(300))
                    .audience(List.of(caller.equals("audience") ? "commercecore-api" : "commercecore-internal"))
                    .claim("client_id", "notification-service").claim("scope", List.of("identity.internal"))
                    .claim("token_kind", caller.equals("kind") ? "user" : "service").build();
            token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).keyId(keys.keyId()).build(), claims)).getTokenValue();
        }
        var response = request("GET", "/internal/v1/users/" + userId + "/notification-contact", null, token);
        int expected = caller.equals("notification-service") ? 200
                : caller.equals("checkout-service") || caller.equals("payment-service") ? 403 : 401;
        assertThat(response.statusCode()).isEqualTo(expected);
        if (expected == 200) {
            assertThat(JsonPath.<Map<String, Object>>read(response.body(), "$")).containsExactly(Map.entry("email", EMAIL));
            assertThat(response.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
        } else {
            assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        }
        assertThat(response.body()).doesNotContain(PASSWORD, "password_hash", "refresh_families", "roles");
    }

    @Test
    void shouldReturnNotFoundForAnUnknownNotificationContact() {
        var issued = machineToken("notification-service", "test-only-notification-client-credential", "identity.internal", "client_credentials");
        assertThat(issued.statusCode()).isEqualTo(200);
        String token = JsonPath.read(issued.body(), "$.access_token");
        var response = request("GET", "/internal/v1/users/" + UUID.randomUUID() + "/notification-contact", null, token);
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("Notification contact not found");
    }

    @ParameterizedTest
    @ValueSource(strings = {"checkout-service", "payment-service"})
    void shouldNeverGrantIdentityContactScopeToOtherMachineClients(String client) {
        var response = machineToken(client, "test-only-" + client.replace("-service", "") + "-client-credential",
                "identity.internal", "client_credentials");
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).doesNotContain("access_token");
    }

    private HttpResponse<String> machineToken(String client, String secret, String scope, String grant) {
        String basic = Base64.getEncoder().encodeToString((client + ":" + secret).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String form = "grant_type=" + grant + "&scope=" + java.net.URLEncoder.encode(scope, java.nio.charset.StandardCharsets.UTF_8);
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/oauth2/token"))
                .timeout(Duration.ofSeconds(20)).header("Authorization", "Basic " + basic)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build();
        try {
            return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (java.io.IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(failure);
        }
    }

    @Test
    void shouldExposeOnlyBasicHealthWithoutAuthentication() {
        HttpResponse<String> health = request("GET", "/actuator/health", null, null);
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<Map<String, Object>>read(health.body(), "$"))
                .containsEntry("status", "UP").doesNotContainKeys("components", "details");
        var metrics = request("GET", "/actuator/prometheus", null, null);
        assertThat(metrics.statusCode()).isEqualTo(200);
        assertThat(metrics.body()).contains("jvm_memory_used_bytes", "hikaricp_connections_active");
        assertThat(request("GET", "/actuator/env", null, null).statusCode()).isEqualTo(401);
    }

    @Test
    void shouldRegisterNormalizedUserWithAdaptivePasswordStorageAndNoCredentialsInResponse() {
        HttpResponse<String> response = register("  BuYeR@Example.Test  ", PASSWORD);
        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(JsonPath.<String>read(response.body(), "$.email")).isEqualTo(EMAIL);
        assertThat(JsonPath.<List<String>>read(response.body(), "$.roles")).containsExactly("USER");
        Map<String, Object> user = JsonPath.read(response.body(), "$");
        assertThat(user.keySet()).containsExactlyInAnyOrder("id", "email", "roles", "createdAt");
        String hash = jdbc.queryForObject("SELECT password_hash FROM identity.users", String.class);
        assertThat(hash.startsWith("{pbkdf2-sha256-600k-v1}")).isTrue();
        assertThat(hash.equals(PASSWORD)).isFalse();
        assertThat(passwords.matches(PASSWORD, hash)).isTrue();
        assertThat(response.body().contains(PASSWORD)).isFalse();
        HttpResponse<String> duplicate = register(EMAIL.toUpperCase(java.util.Locale.ROOT), PASSWORD);
        assertThat(duplicate.statusCode()).isEqualTo(409);
        assertThat(JsonPath.<String>read(duplicate.body(), "$.code")).isEqualTo("DUPLICATE_EMAIL");
        assertThat(count("identity.users")).isEqualTo(1);
    }

    @Test
    void shouldRejectRoleEscalationInsteadOfBindingCallerRoles() {
        String ordinary = json.writeValueAsString(new CredentialsRequest(EMAIL, PASSWORD));
        String elevated = ordinary.substring(0, ordinary.length() - 1) + ",\"roles\":[\"ADMIN\"]}";
        assertThat(request("POST", "/api/v1/auth/register", elevated, null).statusCode()).isEqualTo(400);
        assertThat(count("identity.users")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"bad-email", "short-password", "too-long-password", "invalid-unicode"})
    void shouldRejectInvalidRegistrationInput(String invalid) {
        String email = invalid.equals("bad-email") ? "not-an-email" : EMAIL;
        String password = switch (invalid) {
            case "short-password" -> "too short";
            case "too-long-password" -> "x".repeat(129);
            case "invalid-unicode" -> "valid length " + '\uD800';
            default -> PASSWORD;
        };
        HttpResponse<String> response = invalid.equals("invalid-unicode")
                ? request("POST", "/api/v1/auth/register",
                    "{\"email\":\"" + EMAIL + "\",\"password\":\"valid length \\uD800\"}", null)
                : register(email, password);
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo("INVALID_IDENTITY_INPUT");
        assertThat(count("identity.users")).isZero();
    }

    @Test
    void shouldSupport128UnicodeCharactersAndPreservePasswordWhitespace() {
        String longPassword = "😀".repeat(128);
        assertThat(register(EMAIL, longPassword).statusCode()).isEqualTo(201);
        assertThat(login(EMAIL, longPassword).statusCode()).isEqualTo(200);
        assertThat(register("spaces@example.test", PASSWORD).statusCode()).isEqualTo(201);
        assertThat(login("spaces@example.test", PASSWORD).statusCode()).isEqualTo(200);
        assertThat(login("spaces@example.test", PASSWORD.trim()).statusCode()).isEqualTo(401);
    }

    @Test
    void shouldUseTheSamePublicLoginFailureForMissingEmailAndWrongPassword() {
        register(EMAIL, PASSWORD);
        HttpResponse<String> incorrect = login(EMAIL, "incorrect password");
        HttpResponse<String> unknown = login("missing@example.test", "incorrect password");
        assertThat(incorrect.statusCode()).isEqualTo(401);
        assertThat(JsonPath.<String>read(incorrect.body(), "$.code")).isEqualTo("AUTHENTICATION_FAILED");
        assertThat(unknown.statusCode()).isEqualTo(401);
        assertThat(incorrect.body()).isEqualTo(unknown.body());
        assertThat(incorrect.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
        assertThat(count("identity.refresh_tokens")).isZero();
    }

    @Test
    void shouldIssueShortRs256AccessTokenWithExplicitClaimsAndNoStoreHeaders() {
        register(EMAIL, PASSWORD);
        HttpResponse<String> response = login(EMAIL, PASSWORD);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(response.headers().firstValue("Pragma")).contains("no-cache");
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        AuthTokens tokens = tokens(response);
        Jwt jwt = decoder.decode(tokens.accessToken());
        assertThat(jwt.getHeaders().get("alg")).isEqualTo("RS256");
        assertThat(jwt.getHeaders().get("kid")).isEqualTo("identity-test");
        assertThat(jwt.getSubject()).isEqualTo(jdbc.queryForObject("SELECT id FROM identity.users", UUID.class).toString());
        assertThat(jwt.getIssuer().toString()).isEqualTo("http://localhost:8086");
        assertThat(jwt.getAudience()).containsExactly("commercecore-api");
        assertThat(jwt.getId()).isNotBlank();
        assertThat(jwt.getIssuedAt()).isEqualTo(NOW);
        assertThat(jwt.getNotBefore()).isEqualTo(NOW);
        assertThat(jwt.getExpiresAt()).isEqualTo(NOW.plusSeconds(900));
        assertThat(jwt.getClaims().keySet()).containsExactlyInAnyOrder("iss", "sub", "aud", "iat", "exp", "nbf", "jti", "roles");
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("USER");
        assertThat(authentication.convert(jwt).getAuthorities()).extracting("authority").contains("ROLE_USER");
        assertThat(tokens.expiresIn()).isEqualTo(900);
        assertThat(tokens.tokenType()).isEqualTo("Bearer");
        assertThat(tokens.toString().contains(tokens.accessToken())).isFalse();
        assertThat(tokens.toString().contains(tokens.refreshToken())).isFalse();
    }

    @Test
    void shouldAuthenticateMeFromSubjectAndNotCallerSuppliedIdentity() {
        AuthTokens tokens = registeredTokens();
        IdentityUser another = auth.register("other@example.test", PASSWORD);
        HttpResponse<String> me = request("GET", "/api/v1/auth/me?id=" + another.id(), null, tokens.accessToken());
        assertThat(me.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(me.body(), "$.email")).isEqualTo(EMAIL);
        assertThat(JsonPath.<String>read(me.body(), "$.id")).isEqualTo(decoder.decode(tokens.accessToken()).getSubject());
    }

    @Test
    void shouldPublishOnlyPublicJwkMaterialThatVerifiesAnIssuedToken() throws Exception {
        AuthTokens tokens = registeredTokens();
        HttpResponse<String> response = request("GET", "/.well-known/jwks.json", null, null);
        assertThat(response.statusCode()).isEqualTo(200);
        Map<String, Object> jwk = JsonPath.read(response.body(), "$.keys[0]");
        assertThat(jwk.get("kid")).isEqualTo("identity-test");
        assertThat(jwk.get("kty")).isEqualTo("RSA");
        assertThat(jwk.get("use")).isEqualTo("sig");
        assertThat(jwk.get("alg")).isEqualTo("RS256");
        assertThat(jwk.keySet()).contains("n", "e").doesNotContain("d", "p", "q", "dp", "dq", "qi", "oth", "k");
        NimbusJwtDecoder publicDecoder = NimbusJwtDecoder.withPublicKey(RSAKey.parse(jwk).toRSAPublicKey())
                .signatureAlgorithm(SignatureAlgorithm.RS256).build();
        JwtTimestampValidator times = new JwtTimestampValidator(Duration.ZERO);
        times.setClock(TEST_CLOCK);
        publicDecoder.setJwtValidator(times);
        assertThat(publicDecoder.decode(tokens.accessToken()).getSubject()).isEqualTo(decoder.decode(tokens.accessToken()).getSubject());
    }

    @ParameterizedTest
    @ValueSource(strings = {"issuer", "audience", "expired", "future-nbf", "missing-exp", "missing-aud",
            "bad-roles", "unknown-role", "bad-subject", "malformed", "signature", "other-key", "hmac", "token-kind"})
    void shouldRejectForgedOrUntrustedJwtThroughTheRealFilterChain(String invalid) throws Exception {
        AuthTokens ordinary = registeredTokens();
        String token;
        if (invalid.equals("malformed")) {
            token = "not-a-jwt";
        } else if (invalid.equals("signature")) {
            String signed = ordinary.accessToken();
            int firstSignature = signed.lastIndexOf('.') + 1;
            token = signed.substring(0, firstSignature) + (signed.charAt(firstSignature) == 'A' ? "B" : "A")
                    + signed.substring(firstSignature + 1);
        } else {
            JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                    .issuer(invalid.equals("issuer") ? "http://wrong-issuer" : "http://localhost:8086")
                    .subject(invalid.equals("bad-subject") ? "not-a-uuid" : decoder.decode(ordinary.accessToken()).getSubject())
                    .issuedAt(invalid.equals("expired") ? NOW.minusSeconds(900) : NOW)
                    .notBefore(invalid.equals("future-nbf") ? NOW.plusSeconds(60) : NOW.minusSeconds(900))
                    .id(UUID.randomUUID().toString()).claim("roles", invalid.equals("bad-roles") ? "ADMIN"
                            : invalid.equals("unknown-role") ? List.of("ROLE_ADMIN") : List.of("USER"));
            if (invalid.equals("token-kind")) claims.claim("token_kind", "service");
            if (!invalid.equals("missing-aud")) claims.audience(List.of(invalid.equals("audience") ? "wrong-api" : "commercecore-api"));
            if (!invalid.equals("missing-exp")) claims.expiresAt(invalid.equals("expired") ? NOW.minusSeconds(1) : NOW.plusSeconds(900));
            JwtEncoder signer = encoder;
            JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId("identity-test").type("JWT").build();
            if (invalid.equals("other-key")) {
                KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
                generator.initialize(2048);
                KeyPair pair = generator.generateKeyPair();
                RSAKey unrelated = new RSAKey.Builder((RSAPublicKey) pair.getPublic()).privateKey(pair.getPrivate())
                        .keyID("identity-test").build();
                signer = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(unrelated)));
            }
            if (invalid.equals("hmac")) {
                OctetSequenceKey symmetric = new OctetSequenceKey.Builder(new byte[32])
                        .algorithm(JWSAlgorithm.HS256).keyID("identity-test").build();
                signer = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(symmetric)));
                header = JwsHeader.with(MacAlgorithm.HS256).keyId("identity-test").type("JWT").build();
            }
            token = signer.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
        }
        HttpResponse<String> response = request("GET", "/api/v1/auth/me", null, token);
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
        assertThat(response.body().contains(token)).isFalse();
    }

    @Test
    void shouldExpireAccessTokensWithControlledClockAndNoSleep() {
        AuthTokens tokens = registeredTokens();
        TEST_CLOCK.set(NOW.plusSeconds(900));
        assertThat(request("GET", "/api/v1/auth/me", null, tokens.accessToken()).statusCode()).isEqualTo(401);
    }

    @Test
    void shouldLoadCurrentRolesAtLoginAndRefreshWithoutPublicRoleAdministration() {
        AuthTokens tokens = registeredTokens();
        UUID userId = jdbc.queryForObject("SELECT id FROM identity.users", UUID.class);
        jdbc.update("INSERT INTO identity.user_roles(user_id, role) VALUES (?, 'ADMIN')", userId);
        AuthTokens rotated = tokens(refresh(tokens.refreshToken()));
        assertThat(decoder.decode(rotated.accessToken()).getClaimAsStringList("roles")).containsExactly("ADMIN", "USER");
        assertThat(authentication.convert(decoder.decode(rotated.accessToken())).getAuthorities())
                .extracting("authority").contains("ROLE_USER", "ROLE_ADMIN");
        assertThat(decoder.decode(tokens(login(EMAIL, PASSWORD)).accessToken()).getClaimAsStringList("roles"))
                .containsExactly("ADMIN", "USER");
    }

    @Test
    void shouldRotateOpaqueCredentialsAndStoreOnlyDigestsWithinTheSameFamily() {
        AuthTokens original = registeredTokens();
        assertThat(original.refreshToken().matches("[A-Za-z0-9_-]{43}")).isTrue();
        assertThat(Base64.getUrlDecoder().decode(original.refreshToken())).hasSize(32);
        String hash = jdbc.queryForObject("SELECT token_hash FROM identity.refresh_tokens", String.class);
        assertThat(hash.equals(refresh.digest(original.refreshToken()).orElseThrow())).isTrue();
        assertThat(hash.equals(original.refreshToken())).isFalse();
        UUID family = jdbc.queryForObject("SELECT family_id FROM identity.refresh_tokens", UUID.class);
        HttpResponse<String> response = refresh(original.refreshToken());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        AuthTokens rotated = tokens(response);
        assertThat(rotated.refreshToken().equals(original.refreshToken())).isFalse();
        assertThat(rotated.accessToken().equals(original.accessToken())).isFalse();
        assertThat(jdbc.queryForList("SELECT DISTINCT family_id FROM identity.refresh_tokens", UUID.class)).containsExactly(family);
        assertThat(jdbc.queryForObject("SELECT status FROM identity.refresh_tokens WHERE token_hash = ?", String.class, hash))
                .isEqualTo("ROTATED");
        assertThat(activeTokens()).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE table_schema = 'identity'",
                String.class)).doesNotContain("password", "access_token", "refresh_token", "raw_token");
    }

    @Test
    void shouldCommitReuseRevocationBeforeReturningUnauthorized() {
        AuthTokens original = registeredTokens();
        AuthTokens rotated = tokens(refresh(original.refreshToken()));
        assertThat(refresh(original.refreshToken()).statusCode()).isEqualTo(401);
        assertThat(activeTokens()).isZero();
        assertThat(jdbc.queryForObject("SELECT revoked_at IS NOT NULL FROM identity.refresh_families", Boolean.class)).isTrue();
        assertThat(refresh(rotated.refreshToken()).statusCode()).isEqualTo(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"unknown", "expired", "revoked"})
    void shouldRejectInvalidRefreshCredentials(String invalid) {
        AuthTokens original = registeredTokens();
        String credential = original.refreshToken();
        if (invalid.equals("unknown")) credential = refresh.generate();
        if (invalid.equals("expired")) TEST_CLOCK.set(NOW.plus(Duration.ofDays(30)));
        if (invalid.equals("revoked")) post("/api/v1/auth/logout", new RefreshRequest(credential));
        assertThat(refresh(credential).statusCode()).isEqualTo(401);
    }

    @Test
    void shouldRevokeLogoutFamilyIdempotentlyButNotBlacklistAccessJwt() {
        AuthTokens tokens = registeredTokens();
        assertThat(post("/api/v1/auth/logout", new RefreshRequest(tokens.refreshToken())).statusCode()).isEqualTo(204);
        assertThat(post("/api/v1/auth/logout", new RefreshRequest(tokens.refreshToken())).statusCode()).isEqualTo(204);
        assertThat(post("/api/v1/auth/logout", new RefreshRequest(refresh.generate())).statusCode()).isEqualTo(204);
        assertThat(activeTokens()).isZero();
        assertThat(refresh(tokens.refreshToken()).statusCode()).isEqualTo(401);
        assertThat(request("GET", "/api/v1/auth/me", null, tokens.accessToken()).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema = 'identity'",
                String.class)).containsExactlyInAnyOrder("users", "user_roles", "refresh_families", "refresh_tokens");
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldRollBackRotationIfReplacementPersistenceFails(CapturedOutput output) {
        AuthTokens original = registeredTokens();
        jdbc.execute("ALTER TABLE identity.refresh_tokens ADD CONSTRAINT test_reject_new_active CHECK (status <> 'ACTIVE') NOT VALID");
        try {
            assertThat(refresh(original.refreshToken()).statusCode()).isEqualTo(500);
        } finally {
            jdbc.execute("ALTER TABLE identity.refresh_tokens DROP CONSTRAINT test_reject_new_active");
        }
        assertThat(activeTokens()).isEqualTo(1);
        assertThat(count("identity.refresh_tokens")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT rotated_at IS NULL FROM identity.refresh_tokens", Boolean.class)).isTrue();
        assertThat(refresh(original.refreshToken()).statusCode()).isEqualTo(200);
        assertThat(output.getAll().contains(original.refreshToken())).isFalse();
        assertThat(output.getAll().contains(original.accessToken())).isFalse();
        assertThat(output.getAll().contains(PASSWORD)).isFalse();
        assertThat(output.getAll().contains(refresh.digest(original.refreshToken()).orElseThrow())).isFalse();
    }

    @Test
    void shouldHandleSimultaneousRefreshAsOneRotationThenFamilyRevocation() throws Exception {
        AuthTokens original = registeredTokens();
        UUID family = jdbc.queryForObject("SELECT family_id FROM identity.refresh_tokens", UUID.class);
        try (Connection lock = dataSource.getConnection();
                var statement = lock.prepareStatement("SELECT id FROM identity.refresh_families WHERE id = ? FOR UPDATE")) {
            lock.setAutoCommit(false);
            statement.setObject(1, family);
            statement.executeQuery().close();
            CompletableFuture<HttpResponse<String>> first = CompletableFuture.supplyAsync(() -> refresh(original.refreshToken()));
            CompletableFuture<HttpResponse<String>> second = CompletableFuture.supplyAsync(() -> refresh(original.refreshToken()));
            awaitBlockedRequests();
            lock.commit();
            HttpResponse<String> one = first.get(30, TimeUnit.SECONDS);
            HttpResponse<String> two = second.get(30, TimeUnit.SECONDS);
            assertThat(List.of(one.statusCode(), two.statusCode())).containsExactlyInAnyOrder(200, 401);
            AuthTokens winner = tokens(one.statusCode() == 200 ? one : two);
            assertThat(activeTokens()).isZero();
            assertThat(refresh(winner.refreshToken()).statusCode()).isEqualTo(401);
        }
        assertThat(count("identity.refresh_tokens")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT revoked_at IS NOT NULL FROM identity.refresh_families", Boolean.class)).isTrue();
    }

    @Test
    void shouldRegisterOnlyOneIdentityUnderConcurrentNormalizedEmailRequests() throws Exception {
        try (Connection lock = dataSource.getConnection();
                var statement = lock.prepareStatement("LOCK TABLE identity.users IN SHARE ROW EXCLUSIVE MODE")) {
            lock.setAutoCommit(false);
            statement.execute();
            CompletableFuture<HttpResponse<String>> first = CompletableFuture.supplyAsync(() -> register(EMAIL, PASSWORD));
            CompletableFuture<HttpResponse<String>> second =
                    CompletableFuture.supplyAsync(() -> register("  BUYER@example.test ", PASSWORD));
            awaitBlockedRequests();
            lock.commit();
            assertThat(List.of(first.get(30, TimeUnit.SECONDS).statusCode(), second.get(30, TimeUnit.SECONDS).statusCode()))
                    .containsExactlyInAnyOrder(201, 409);
        }
        assertThat(count("identity.users")).isEqualTo(1);
        assertThat(count("identity.user_roles")).isEqualTo(1);
    }

    @Test
    void shouldUseStatelessBearerSecurityWithoutFormBasicOrPublicUnknownRoutes() {
        assertThat(request("GET", "/api/v1/auth/me", null, null).statusCode()).isEqualTo(401);
        HttpResponse<String> form = request("GET", "/login", null, null);
        assertThat(form.statusCode()).isEqualTo(401);
        assertThat(form.headers().allValues("Location")).isEmpty();
        assertThat(form.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(form.headers().firstValue("WWW-Authenticate")).contains("Bearer");
        AuthTokens tokens = registeredTokens();
        assertThat(request("GET", "/unknown", null, null).statusCode()).isEqualTo(401);
        assertThat(request("GET", "/unknown", null, tokens.accessToken()).statusCode()).isEqualTo(403);
        HttpRequest basic = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/me"))
                .header("Authorization", "Basic Zm9vOmJhcg==").GET().build();
        try {
            assertThat(HTTP.send(basic, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
        } catch (java.io.IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    @Test
    void shouldRedactCredentialObjectsRatherThanRelyOnLoggingDiscipline() {
        assertThat(new CredentialsRequest(EMAIL, PASSWORD).toString().contains(PASSWORD)).isFalse();
        String rawRefresh = refresh.generate();
        assertThat(new RefreshRequest(rawRefresh).toString().contains(rawRefresh)).isFalse();
        assertThat(TEST_KEYS.toString()).isEqualTo("SigningKeys[privateMaterial=REDACTED]");
        register(EMAIL, PASSWORD);
        IdentityStore.StoredUser stored = new IdentityStore.StoredUser(auth.me(
                jdbc.queryForObject("SELECT id FROM identity.users", UUID.class)), "sensitive-hash");
        assertThat(stored.toString()).doesNotContain("sensitive-hash");
    }

    private void awaitBlockedRequests() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        int blocked = 0;
        while (System.nanoTime() < deadline) {
            blocked = jdbc.queryForObject("""
                    SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()
                        AND state = 'active' AND wait_event_type = 'Lock' AND pid <> pg_backend_pid()
                    """, Integer.class);
            if (blocked >= 2) break;
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
        assertThat(blocked).as("both security operations must contend in PostgreSQL").isGreaterThanOrEqualTo(2);
    }

    private long activeTokens() {
        return jdbc.queryForObject("SELECT count(*) FROM identity.refresh_tokens WHERE status = 'ACTIVE'", Long.class);
    }

    private long count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }

    private AuthTokens registeredTokens() {
        assertThat(register(EMAIL, PASSWORD).statusCode()).isEqualTo(201);
        HttpResponse<String> response = login(EMAIL, PASSWORD);
        assertThat(response.statusCode()).isEqualTo(200);
        return tokens(response);
    }

    private AuthTokens tokens(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readValue(response.body(), AuthTokens.class);
    }

    private HttpResponse<String> register(String email, String password) {
        return post("/api/v1/auth/register", new CredentialsRequest(email, password));
    }

    private HttpResponse<String> login(String email, String password) {
        return post("/api/v1/auth/login", new CredentialsRequest(email, password));
    }

    private HttpResponse<String> refresh(String credential) {
        return post("/api/v1/auth/refresh", new RefreshRequest(credential));
    }

    private HttpResponse<String> post(String path, Object body) {
        return request("POST", path, json.writeValueAsString(body), null);
    }

    private HttpResponse<String> request(String method, String path, String body, String access) {
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json");
            if (access != null) request.header("Authorization", "Bearer " + access);
            request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (java.io.IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
