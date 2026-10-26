package com.commercecore.identity.infrastructure.security;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.server.authorization.InMemoryOAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.client.InMemoryRegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.oauth2.server.authorization.token.JwtGenerator;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class MachineAuthorizationConfiguration {
    @Bean
    RegisteredClientRepository registeredClientRepository(PasswordEncoder passwords,
            @Value("${identity.machine.checkout-secret}") String checkoutSecret,
            @Value("${identity.machine.payment-secret}") String paymentSecret,
            @Value("${identity.machine.notification-secret}") String notificationSecret) {
        if (checkoutSecret.isBlank() || paymentSecret.isBlank() || notificationSecret.isBlank()
                || checkoutSecret.equals(paymentSecret) || checkoutSecret.equals(notificationSecret)
                || paymentSecret.equals(notificationSecret)) {
            throw new IllegalStateException("Distinct nonblank machine client secrets are required");
        }
        return new InMemoryRegisteredClientRepository(
                client("checkout-service", checkoutSecret, passwords,
                        List.of("cart.internal", "inventory.internal", "order.internal", "payment.internal", "notification.internal")),
                client("payment-service", paymentSecret, passwords, List.of("checkout.internal")),
                client("notification-service", notificationSecret, passwords, List.of("identity.internal")));
    }

    private RegisteredClient client(String id, String secret, PasswordEncoder passwords, List<String> scopes) {
        return RegisteredClient.withId(id).clientId(id).clientSecret(passwords.encode(secret))
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .scopes(allowed -> allowed.addAll(scopes))
                .tokenSettings(org.springframework.security.oauth2.server.authorization.settings.TokenSettings.builder()
                        .accessTokenTimeToLive(Duration.ofMinutes(5)).build()).build();
    }

    @Bean
    AuthorizationServerSettings authorizationServerSettings(TokenSettings settings) {
        return AuthorizationServerSettings.builder().issuer(settings.issuer()).build();
    }

    @Bean
    OAuth2AuthorizationService authorizationService() {
        return new InMemoryOAuth2AuthorizationService();
    }

    @Bean
    JwtGenerator serviceTokenGenerator(JwtEncoder encoder, SigningKeys keys, Clock clock) {
        JwtGenerator generator = new JwtGenerator(encoder);
        generator.setClock(clock);
        generator.setJwtCustomizer(context -> {
            context.getJwsHeader().algorithm(SignatureAlgorithm.RS256).keyId(keys.keyId());
            context.getClaims().audience(List.of("commercecore-internal"))
                    .claim("client_id", context.getRegisteredClient().getClientId())
                    .claim("token_kind", "service");
        });
        return generator;
    }

    @Bean
    @Order(1)
    SecurityFilterChain machineTokenSecurityFilterChain(HttpSecurity http, JwtGenerator serviceTokenGenerator)
            throws Exception {
        // Restrict the framework chain to token issuance; other protocol endpoints stay denied.
        http.securityMatcher("/oauth2/token")
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable).httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable).requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
                .oauth2AuthorizationServer(server -> server.tokenGenerator(serviceTokenGenerator));
        return http.build();
    }
}
