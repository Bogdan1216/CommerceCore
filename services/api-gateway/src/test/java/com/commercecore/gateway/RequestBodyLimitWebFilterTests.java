package com.commercecore.gateway;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.ProblemDetailJacksonMixin;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class RequestBodyLimitWebFilterTests {
    @Test
    void shouldExpireAnUnfinishedRequestWithoutCallingDownstream() {
        var json = JsonMapper.builder().addMixIn(ProblemDetail.class, ProblemDetailJacksonMixin.class).build();
        var filter = new RequestBodyLimitWebFilter(json, Duration.ofMillis(50));
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/v1/auth/login").body(Flux.never()));
        var forwarded = new AtomicBoolean();

        filter.filter(exchange, request -> {
            forwarded.set(true);
            return Mono.empty();
        }).block(Duration.ofSeconds(5));

        assertThat(exchange.getResponse().getStatusCode().value()).isEqualTo(408);
        assertThat(exchange.getResponse().getHeaders().getContentType().toString()).isEqualTo("application/problem+json");
        assertThat(JsonPath.<String>read(exchange.getResponse().getBodyAsString().block(Duration.ofSeconds(5)), "$.code"))
                .isEqualTo("REQUEST_TIMEOUT");
        assertThat(forwarded.get()).isFalse();
    }
}
