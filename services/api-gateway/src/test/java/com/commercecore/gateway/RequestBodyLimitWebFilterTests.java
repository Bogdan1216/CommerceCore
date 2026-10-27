package com.commercecore.gateway;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class RequestBodyLimitWebFilterTests {
    @Test
    void shouldExpireAnUnfinishedRequestWithoutCallingDownstream() {
        var filter = new RequestBodyLimitWebFilter(JsonMapper.builder().build(), Duration.ofMillis(50));
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/v1/auth/login").body(Flux.never()));
        var forwarded = new AtomicBoolean();

        filter.filter(exchange, request -> {
            forwarded.set(true);
            return Mono.empty();
        }).block(Duration.ofSeconds(5));

        assertThat(exchange.getResponse().getStatusCode().value()).isEqualTo(408);
        assertThat(exchange.getResponse().getHeaders().getContentType().toString()).isEqualTo("application/problem+json");
        assertThat(forwarded.get()).isFalse();
    }
}
