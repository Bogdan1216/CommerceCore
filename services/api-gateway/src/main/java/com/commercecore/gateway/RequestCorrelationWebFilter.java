package com.commercecore.gateway;

import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestCorrelationWebFilter implements WebFilter {
    private static final Logger LOGGER = LoggerFactory.getLogger(RequestCorrelationWebFilter.class);
    private static final String HEADER = "X-Correlation-Id";
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        var values = exchange.getRequest().getHeaders().get(HEADER);
        String id = values != null && values.size() == 1 && SAFE_ID.matcher(values.getFirst()).matches()
                ? values.getFirst() : UUID.randomUUID().toString();
        ServerWebExchange correlated = exchange.mutate().request(request ->
                request.headers(headers -> headers.set(HEADER, id))).build();
        exchange.getResponse().beforeCommit(() -> {
            exchange.getResponse().getHeaders().set(HEADER, id);
            return Mono.empty();
        });
        return chain.filter(correlated).doFinally(signal -> {
            if (!exchange.getRequest().getPath().value().startsWith("/actuator")) {
                LOGGER.atInfo().addKeyValue("event", "gateway_request_finished")
                        .addKeyValue("correlationId", id).addKeyValue("method", exchange.getRequest().getMethod())
                        .log("Gateway request finished");
            }
        });
    }
}
