package com.commercecore.gateway;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.LongSupplier;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

@Component
@Order(-90) // After Spring Security (-100), before request-body buffering and routing.
public class GatewayRateLimitWebFilter implements WebFilter {
    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final long WINDOW_NANOS = WINDOW.toNanos();
    private static final int MAX_BUCKETS = 10_000;
    private static final List<Policy> POLICIES = List.of(
            policy("login", 30), policy("register", 10), policy("refresh", 60),
            new Policy("shopping-assistant", PathPatternParser.defaultInstance.parse("/api/v1/catalog-assistant/messages"), 12));

    private record Policy(String operation, PathPattern path, int limit) { }
    private record ClientOperation(String peer, String operation) { }
    private record Window(long startedAt, int requests) { }

    private final LinkedHashMap<ClientOperation, Window> windows = new LinkedHashMap<>();
    private final ObjectMapper json;
    private final MeterRegistry meters;
    private final LongSupplier nanoTime;

    @Autowired
    public GatewayRateLimitWebFilter(ObjectMapper json, MeterRegistry meters) {
        this(json, meters, System::nanoTime);
    }

    GatewayRateLimitWebFilter(ObjectMapper json, MeterRegistry meters, LongSupplier nanoTime) {
        this.json = json;
        this.meters = meters;
        this.nanoTime = nanoTime;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (exchange.getRequest().getMethod() != HttpMethod.POST) {
            return chain.filter(exchange);
        }
        for (Policy policy : POLICIES) {
            // Use the same decoded segment matching as Spring routing, including matrix parameters.
            if (policy.path().matches(exchange.getRequest().getPath().pathWithinApplication())) {
                var remote = exchange.getRequest().getRemoteAddress();
                String peer = remote != null && remote.getAddress() != null
                        ? remote.getAddress().getHostAddress() : "unresolved-peer";
                long retryAfter = reserveRequest(peer, policy);
                if (retryAfter > 0) {
                    meters.counter("commercecore.gateway.rate.limited", "operation", policy.operation()).increment();
                    var response = exchange.getResponse();
                    response.setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
                    response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
                    response.getHeaders().setCacheControl("no-store");
                    response.getHeaders().set("Retry-After", Long.toString(retryAfter));
                    ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
                            "Too many requests. Wait before trying again.");
                    problem.setProperty("code", "REQUEST_RATE_LIMITED");
                    return response.writeWith(Mono.just(response.bufferFactory().wrap(json.writeValueAsBytes(problem))));
                }
                break;
            }
        }
        return chain.filter(exchange);
    }

    private synchronized long reserveRequest(String peer, Policy policy) {
        long now = nanoTime.getAsLong();
        // Insertion order is window-start order; expire only the oldest prefix, without scanning active buckets.
        while (!windows.isEmpty() && now - windows.firstEntry().getValue().startedAt() >= WINDOW_NANOS) {
            windows.pollFirstEntry();
        }
        ClientOperation key = new ClientOperation(peer, policy.operation());
        Window window = windows.get(key);
        if (window == null) {
            // Never evict an active budget: rotating identities must not reset an existing quota.
            if (windows.size() >= MAX_BUCKETS) {
                return WINDOW.toSeconds();
            }
            windows.put(key, new Window(now, 1));
            return 0;
        }
        if (window.requests() >= policy.limit()) {
            return Math.ceilDiv(WINDOW_NANOS - (now - window.startedAt()), Duration.ofSeconds(1).toNanos());
        }
        windows.put(key, new Window(window.startedAt(), window.requests() + 1));
        return 0;
    }

    private static Policy policy(String operation, int limit) {
        return new Policy(operation, PathPatternParser.defaultInstance.parse("/api/v1/auth/" + operation), limit);
    }
}
