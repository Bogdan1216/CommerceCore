package com.commercecore.identity.infrastructure.security;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import tools.jackson.databind.ObjectMapper;

@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class InternalContactSecurityConfiguration {
    @Bean
    JwtDecoder internalContactJwtDecoder(SigningKeys keys, TokenSettings settings, Clock clock) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(keys.publicKey()).signatureAlgorithm(SignatureAlgorithm.RS256).build();
        JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(clock);
        timestamps.setAllowEmptyExpiryClaim(false);
        timestamps.setAllowEmptyNotBeforeClaim(false);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamps, new JwtIssuerValidator(settings.issuer()), jwt -> {
            boolean valid = jwt.getAudience() != null && jwt.getAudience().contains("commercecore-internal")
                    && "service".equals(jwt.getClaimAsString("token_kind")) && jwt.getSubject() != null
                    && !jwt.getSubject().isBlank() && jwt.getSubject().equals(jwt.getClaimAsString("client_id"))
                    && !jwt.hasClaim("roles") && jwt.getIssuedAt() != null && jwt.getId() != null && !jwt.getId().isBlank()
                    && keys.keyId().equals(jwt.getHeaders().get("kid"));
            return valid ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "Invalid service access token", null));
        }));
        return decoder;
    }

    @Bean
    @Order(2)
    SecurityFilterChain internalContactSecurityFilterChain(HttpSecurity http, ObjectMapper json,
            @Qualifier("internalContactJwtDecoder") JwtDecoder decoder) throws Exception {
        http.securityMatcher("/internal/**").csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable).httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable).requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(HttpMethod.GET, "/internal/v1/users/*/notification-contact").hasAuthority("SCOPE_identity.internal")
                        .anyRequest().denyAll())
                .oauth2ResourceServer(resource -> resource.jwt(jwt -> jwt.decoder(decoder)
                                .jwtAuthenticationConverter(new JwtAuthenticationConverter()))
                        .authenticationEntryPoint((request, response, failure) -> problem(response, json, 401))
                        .accessDeniedHandler((request, response, failure) -> problem(response, json, 403)))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, failure) -> problem(response, json, 401))
                        .accessDeniedHandler((request, response, failure) -> problem(response, json, 403)));
        return http.build();
    }

    private void problem(HttpServletResponse response, ObjectMapper json, int status) throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setHeader("Cache-Control", "no-store");
        if (status == 401) response.setHeader("WWW-Authenticate", "Bearer");
        json.writeValue(response.getOutputStream(), ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(status),
                status == 401 ? "A valid service access token is required." : "This operation is not permitted."));
    }
}
