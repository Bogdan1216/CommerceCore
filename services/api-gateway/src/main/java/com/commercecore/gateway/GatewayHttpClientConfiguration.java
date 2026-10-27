package com.commercecore.gateway;

import java.time.Duration;

import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class GatewayHttpClientConfiguration {
    @Bean
    HttpClientCustomizer refreshDownstreamAddresses() {
        // Compose can change service IPs on restart; its DNS TTL must not prolong an outage.
        return client -> client.resolver(resolver -> resolver.cacheMaxTimeToLive(Duration.ofSeconds(10)));
    }
}
