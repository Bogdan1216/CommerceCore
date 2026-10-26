package com.commercecore.checkout.infrastructure.http;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.ClientCredentialsOAuth2AuthorizedClientProvider;
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.endpoint.RestClientClientCredentialsTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Configuration
public class MachineClientConfiguration {
    @Bean
    ClientRegistrationRepository machineClientRegistrations(
            @Value("${commercecore.machine.token-uri}") String tokenUri,
            @Value("${commercecore.machine.client-secret}") String secret) {
        if (secret.isBlank()) throw new IllegalStateException("Machine client secret is required");
        return new InMemoryClientRegistrationRepository(ClientRegistration.withRegistrationId("internal")
                .clientId("checkout-service").clientSecret(secret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .tokenUri(tokenUri).scope("cart.internal", "inventory.internal", "order.internal", "payment.internal", "notification.internal").build());
    }

    @Bean
    ClientHttpRequestInterceptor machineAuthentication(ClientRegistrationRepository registrations) {
        var clients = new InMemoryOAuth2AuthorizedClientService(registrations);
        var manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, clients);
        var factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(Duration.ofSeconds(10));
        var tokenClient = new RestClientClientCredentialsTokenResponseClient();
        tokenClient.setRestClient(RestClient.builder().requestFactory(factory)
                .configureMessageConverters(converters -> converters.disableDefaults()
                        .addCustomConverter(new FormHttpMessageConverter())
                        .addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
                .defaultStatusHandler(new OAuth2ErrorResponseErrorHandler()).build());
        var provider = new ClientCredentialsOAuth2AuthorizedClientProvider();
        provider.setAccessTokenResponseClient(tokenClient);
        manager.setAuthorizedClientProvider(provider);
        var oauth = new OAuth2ClientHttpRequestInterceptor(request -> {
            // Coalesce concurrent token acquisition; business HTTP runs outside this monitor.
            synchronized (manager) {
                var authorized = manager.authorize(request);
                if (authorized == null) throw new IllegalStateException("Machine client could not be authorized");
                return authorized;
            }
        });
        oauth.setClientRegistrationIdResolver(request -> "internal");
        oauth.setPrincipalResolver(request ->
                new UsernamePasswordAuthenticationToken("checkout-service", null, List.of()));
        oauth.setAuthorizationFailureHandler(OAuth2ClientHttpRequestInterceptor.authorizationFailureHandler(clients));
        return (request, body, execution) -> {
            try {
                return oauth.intercept(request, body, execution);
            } catch (OAuth2AuthorizationException failure) {
                throw new RestClientException("Service authentication is unavailable", failure);
            }
        };
    }
}
