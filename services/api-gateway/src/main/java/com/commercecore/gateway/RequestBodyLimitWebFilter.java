package com.commercecore.gateway;

import java.time.Duration;
import java.util.concurrent.TimeoutException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

@Component
public class RequestBodyLimitWebFilter implements WebFilter {
    private static final int MAX_BODY_BYTES = 1024 * 1024;
    private final ObjectMapper json;
    private final Duration readTimeout;

    public RequestBodyLimitWebFilter(ObjectMapper json,
            @Value("${commercecore.http.body-read-timeout:PT30S}") Duration readTimeout) {
        if (readTimeout.isNegative() || readTimeout.isZero()) {
            throw new IllegalArgumentException("Body read timeout must be positive");
        }
        this.json = json;
        this.readTimeout = readTimeout;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (exchange.getRequest().getHeaders().getContentLength() > MAX_BODY_BYTES) {
            return reject(exchange, 413, "Request body must not exceed 1048576 bytes.");
        }
        // Count actual bytes as well: Content-Length is absent for chunked requests.
        return DataBufferUtils.join(exchange.getRequest().getBody(), MAX_BODY_BYTES)
                .timeout(readTimeout)
                .map(buffer -> {
                    byte[] bytes = new byte[buffer.readableByteCount()];
                    buffer.read(bytes);
                    DataBufferUtils.release(buffer);
                    return bytes;
                })
                .defaultIfEmpty(new byte[0])
                .onErrorResume(DataBufferLimitException.class, failure ->
                        reject(exchange, 413, "Request body must not exceed 1048576 bytes.").then(Mono.empty()))
                .onErrorResume(TimeoutException.class, failure ->
                        reject(exchange, 408, "Request body was not received within the allowed time.").then(Mono.empty()))
                .flatMap(bytes -> {
                    var request = new ServerHttpRequestDecorator(exchange.getRequest()) {
                        @Override
                        public Flux<DataBuffer> getBody() {
                            return Flux.defer(() -> Flux.just(exchange.getResponse().bufferFactory().wrap(bytes)));
                        }
                    };
                    return chain.filter(exchange.mutate().request(request).build());
                });
    }

    private Mono<Void> reject(ServerWebExchange exchange, int code, String detail) {
        var status = HttpStatusCode.valueOf(code);
        var response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().set("Content-Type", "application/problem+json");
        response.getHeaders().set("Cache-Control", "no-store");
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setProperty("code", code == 413 ? "REQUEST_TOO_LARGE" : "REQUEST_TIMEOUT");
        return response.writeWith(Mono.just(response.bufferFactory().wrap(json.writeValueAsBytes(problem))));
    }
}
