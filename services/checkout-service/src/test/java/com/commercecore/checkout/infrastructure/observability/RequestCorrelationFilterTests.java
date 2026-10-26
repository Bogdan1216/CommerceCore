package com.commercecore.checkout.infrastructure.observability;

import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequestCorrelationFilterTests {
    private final RequestCorrelationFilter filter = new RequestCorrelationFilter();

    @Test
    void shouldGenerateAndClearRequestContext() throws Exception {
        var response = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("GET", "/example"), response, (request, reply) ->
                assertThat(MDC.get("correlationId")).isEqualTo(response.getHeader("X-Correlation-Id")));
        assertThat(UUID.fromString(response.getHeader("X-Correlation-Id"))).isNotNull();
        assertThat(MDC.get("correlationId")).isNull();
    }

    @Test
    void shouldPreserveSafeInput() throws Exception {
        var request = new MockHttpServletRequest("GET", "/example");
        request.addHeader("X-Correlation-Id", "client-123");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (incoming, reply) -> assertThat(MDC.get("correlationId")).isEqualTo("client-123"));
        assertThat(response.getHeader("X-Correlation-Id")).isEqualTo("client-123");
        assertThat(MDC.get("correlationId")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"bad value", "bad\r\nheader", "bad@id", "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"})
    void shouldReplaceUnsafeInput(String supplied) throws Exception {
        var request = new MockHttpServletRequest("GET", "/example");
        request.addHeader("X-Correlation-Id", supplied);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (incoming, reply) -> { });
        assertThat(UUID.fromString(response.getHeader("X-Correlation-Id"))).isNotNull();
        assertThat(MDC.get("correlationId")).isNull();
    }

    @Test
    void shouldReplaceDuplicateHeaders() throws Exception {
        var request = new MockHttpServletRequest("GET", "/example");
        request.addHeader("X-Correlation-Id", "first");
        request.addHeader("X-Correlation-Id", "second");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (incoming, reply) -> { });
        assertThat(UUID.fromString(response.getHeader("X-Correlation-Id"))).isNotNull();
    }

    @Test
    void shouldClearMdcWhenTheRequestFails() {
        assertThatThrownBy(() -> filter.doFilter(new MockHttpServletRequest("GET", "/example"),
                new MockHttpServletResponse(), (incoming, reply) -> { throw new ServletException("expected"); }))
                .isInstanceOf(ServletException.class);
        assertThat(MDC.get("correlationId")).isNull();
    }

    @Test
    void shouldIsolateAndCleanReusedWorkerThreads() throws Exception {
        try (var workers = Executors.newFixedThreadPool(2)) {
            var futures = java.util.stream.IntStream.range(0, 12).mapToObj(index -> workers.submit(() -> {
                String id = "worker-" + index;
                var request = new MockHttpServletRequest("GET", "/example");
                request.addHeader("X-Correlation-Id", id);
                filter.doFilter(request, new MockHttpServletResponse(), (incoming, reply) ->
                        assertThat(MDC.get("correlationId")).isEqualTo(id));
                assertThat(MDC.get("correlationId")).isNull();
                return true;
            })).toList();
            for (var future : futures) assertThat(future.get(5, TimeUnit.SECONDS)).isTrue();
        }
    }
}
