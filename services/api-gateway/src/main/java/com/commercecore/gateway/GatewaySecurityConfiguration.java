package com.commercecore.gateway;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import io.netty.channel.ChannelOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverterAdapter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.savedrequest.NoOpServerRequestCache;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;
import tools.jackson.databind.ObjectMapper;

@Configuration
@EnableWebFluxSecurity
public class GatewaySecurityConfiguration {
    private static final Logger LOG = LoggerFactory.getLogger(GatewaySecurityConfiguration.class);

    @Bean
    @Order(-2)
    WebExceptionHandler authenticationServiceErrors(ObjectMapper json) {
        return (exchange, failure) -> {
            if (failure instanceof AuthenticationServiceException) {
                LOG.atWarn().addKeyValue("event", "gateway_authentication_unavailable")
                        .log("Authentication key retrieval is unavailable");
                return problem(exchange, json, 503);
            }
            return Mono.error(failure);
        };
    }

    @Bean
    ReactiveJwtDecoder jwtDecoder(@Value("${commercecore.security.issuer}") String issuer,
            @Value("${commercecore.security.jwks-uri}") String jwks,
            @Value("${commercecore.security.audience}") String audience) {
        var keyClient = WebClient.builder().clientConnector(new ReactorClientHttpConnector(HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 3000).responseTimeout(Duration.ofSeconds(10))
                .resolver(resolver -> resolver.cacheMaxTimeToLive(Duration.ofSeconds(10))))).build();
        NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withJwkSetUri(jwks)
                .webClient(keyClient).jwsAlgorithm(SignatureAlgorithm.RS256).build();
        JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setAllowEmptyExpiryClaim(false);
        timestamps.setAllowEmptyNotBeforeClaim(false);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamps, new JwtIssuerValidator(issuer), jwt -> {
            boolean subject;
            try {
                subject = jwt.getSubject() != null && UUID.fromString(jwt.getSubject()).toString().equals(jwt.getSubject());
            } catch (IllegalArgumentException exception) {
                subject = false;
            }
            Object roles = jwt.getClaims().get("roles");
            boolean valid = subject && !jwt.getClaims().containsKey("token_kind") && roles instanceof List<?> list && !list.isEmpty()
                    && list.stream().allMatch(role -> role instanceof String && Set.of("USER", "ADMIN").contains(role))
                    && jwt.getAudience() != null && jwt.getAudience().contains(audience);
            return valid ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "Invalid access token", null));
        }));
        return token -> decoder.decode(token).onErrorMap(IllegalStateException.class, failure ->
                failure.getCause() instanceof WebClientException
                        ? new AuthenticationServiceException("Authentication key retrieval is unavailable", failure)
                        : failure);
    }

    @Bean
    SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http, ObjectMapper json) {
        JwtGrantedAuthoritiesConverter roles = new JwtGrantedAuthoritiesConverter();
        roles.setAuthoritiesClaimName("roles");
        roles.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter authentication = new JwtAuthenticationConverter();
        authentication.setJwtGrantedAuthoritiesConverter(roles);
        return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .requestCache(cache -> cache.requestCache(NoOpServerRequestCache.getInstance()))
                .authorizeExchange(requests -> requests
                        .pathMatchers(HttpMethod.POST, "/api/v1/catalog-assistant/messages").authenticated()
                        .pathMatchers(HttpMethod.GET, "/actuator/health", "/actuator/prometheus").permitAll()
                        .pathMatchers("/internal/**").denyAll()
                        .pathMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login",
                                "/api/v1/auth/refresh", "/api/v1/auth/logout").permitAll()
                        .pathMatchers(HttpMethod.GET, "/.well-known/jwks.json").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/v1/products", "/api/v1/products/**",
                                "/api/v1/categories", "/api/v1/categories/**").permitAll()
                        .pathMatchers("/api/v1/products", "/api/v1/products/**", "/api/v1/categories",
                                "/api/v1/categories/**", "/api/v1/inventory-items", "/api/v1/inventory-items/**",
                                "/api/v1/inventory-reservations", "/api/v1/inventory-reservations/**").hasRole("ADMIN")
                        .pathMatchers(HttpMethod.GET, "/api/v1/auth/me", "/api/v1/payments/{id}").authenticated()
                        .pathMatchers("/api/v1/carts", "/api/v1/carts/**", "/api/v1/checkouts",
                                "/api/v1/checkouts/**", "/api/v1/orders/**").authenticated()
                        .anyExchange().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((exchange, failure) -> problem(exchange, json, 401))
                        .accessDeniedHandler((exchange, failure) -> problem(exchange, json, 403)))
                .oauth2ResourceServer(resource -> resource.jwt(jwt -> jwt.jwtAuthenticationConverter(
                                new ReactiveJwtAuthenticationConverterAdapter(authentication)))
                        .authenticationEntryPoint((exchange, failure) -> problem(exchange, json, 401))
                        .accessDeniedHandler((exchange, failure) -> problem(exchange, json, 403)))
                .build();
    }

    private Mono<Void> problem(ServerWebExchange exchange, ObjectMapper json, int status) {
        var response = exchange.getResponse();
        response.setStatusCode(HttpStatusCode.valueOf(status));
        response.getHeaders().set("Content-Type", "application/problem+json");
        response.getHeaders().set("Cache-Control", "no-store");
        if (status == 401) response.getHeaders().set("WWW-Authenticate", "Bearer");
        String detail = switch (status) {
            case 401 -> "A valid bearer access token is required.";
            case 403 -> "This operation is not permitted.";
            case 503 -> "The authentication service is temporarily unavailable.";
            default -> throw new IllegalArgumentException("Unsupported gateway failure status");
        };
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(status), detail);
        problem.setProperty("code", switch (status) {
            case 401 -> "AUTHENTICATION_REQUIRED";
            case 403 -> "ACCESS_DENIED";
            case 503 -> "AUTHENTICATION_UNAVAILABLE";
            default -> throw new IllegalArgumentException("Unsupported gateway failure status");
        });
        return response.writeWith(Mono.just(response.bufferFactory().wrap(json.writeValueAsBytes(problem))));
    }
}
