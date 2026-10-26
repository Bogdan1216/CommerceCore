package com.commercecore.checkout.infrastructure.http;

import java.net.http.HttpClient;
import java.time.Duration;

import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Primary;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class CheckoutHttpConfiguration {
    @Bean
    @Primary
    RestClient.Builder checkoutHttpBuilder() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder().requestFactory(factory).requestInterceptor((request, body, execution) -> {
            String id = MDC.get("correlationId");
            if (id != null) request.getHeaders().set("X-Correlation-Id", id);
            return execution.execute(request, body);
        });
    }

    @Bean
    RestClient.Builder internalHttpBuilder(@Qualifier("checkoutHttpBuilder") RestClient.Builder publicBuilder,
            ClientHttpRequestInterceptor machineAuthentication) {
        return publicBuilder.clone().requestInterceptor(machineAuthentication);
    }
}
