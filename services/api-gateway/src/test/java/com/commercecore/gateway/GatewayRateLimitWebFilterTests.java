package com.commercecore.gateway;

import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.ProblemDetailJacksonMixin;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayRateLimitWebFilterTests {
    @Test
    void shouldBoundAssistantCallsIndependentlyOfCredentialAndCatalogTraffic() {
        for (int request = 0; request < 12; request++) {
            assertThat(post("192.0.2.50", "/api/v1/catalog-assistant/messages").getResponse().getStatusCode().value()).isEqualTo(200);
        }
        var denied = post("192.0.2.50", "/api/v1/catalog-assistant/messages");
        assertThat(denied.getResponse().getStatusCode().value()).isEqualTo(429);
        assertThat(denied.getResponse().getHeaders().getFirst("Retry-After")).isEqualTo("60");
        assertThat(post("192.0.2.50", "/api/v1/auth/login").getResponse().getStatusCode().value()).isEqualTo(200);
        assertThat(post("192.0.2.50", "/api/v1/products").getResponse().getStatusCode().value()).isEqualTo(200);
        now.set(Duration.ofMinutes(1).toNanos());
        assertThat(post("192.0.2.50", "/api/v1/catalog-assistant/messages").getResponse().getStatusCode().value()).isEqualTo(200);
    }

    private final AtomicLong now = new AtomicLong();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final GatewayRateLimitWebFilter filter = new GatewayRateLimitWebFilter(
            JsonMapper.builder().addMixIn(ProblemDetail.class, ProblemDetailJacksonMixin.class).build(), meters, now::get);

    @ParameterizedTest
    @CsvSource({"login,30", "register,10", "refresh,60"})
    void shouldRecoverAtTheExactWindowBoundaryWithoutExtendingItOnDenial(String operation, int limit) {
        for (int request = 0; request < limit; request++) {
            assertThat(post("192.0.2.1", "/api/v1/auth/" + operation).getResponse().getStatusCode().value()).isEqualTo(200);
        }
        now.set(Duration.ofSeconds(59).toNanos());
        var limited = post("192.0.2.1", "/api/v1/auth/" + operation);
        assertThat(limited.getResponse().getStatusCode().value()).isEqualTo(429);
        assertThat(limited.getResponse().getHeaders().getFirst("Retry-After")).isEqualTo("1");
        now.set(Duration.ofMinutes(1).toNanos());
        assertThat(post("192.0.2.1", "/api/v1/auth/" + operation).getResponse().getStatusCode().value()).isEqualTo(200);
        assertThat(meters.get("commercecore.gateway.rate.limited").tag("operation", operation).counter().count()).isEqualTo(1);
    }

    @Test
    void shouldIsolateClientAddressesAndCredentialOperationsWithoutLimitingCatalogOrLogout() {
        for (int request = 0; request < 30; request++) {
            post("192.0.2.1", "/api/v1/auth/login");
        }
        assertThat(post("192.0.2.1", "/api/v1/auth/login").getResponse().getStatusCode().value()).isEqualTo(429);
        for (String path : new String[]{"/api/v1/auth/register", "/api/v1/auth/refresh", "/api/v1/auth/logout", "/api/v1/products"}) {
            assertThat(post("192.0.2.1", path).getResponse().getStatusCode().value()).isEqualTo(200);
        }
        assertThat(post("192.0.2.2", "/api/v1/auth/login").getResponse().getStatusCode().value()).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/auth/%6cogin", "/api/v1/auth/login;source=alternate"})
    void shouldNotResetTheBudgetWithAlternatePathEncoding(String path) {
        for (int request = 0; request < 30; request++) {
            post("192.0.2.1", "/api/v1/auth/login");
        }
        assertThat(post("192.0.2.1", path).getResponse().getStatusCode().value()).isEqualTo(429);
    }

    @Test
    void shouldExpireOlderWindowsWithoutResettingYoungerClientBudgets() {
        post("192.0.2.1", "/api/v1/auth/login");
        now.set(Duration.ofSeconds(30).toNanos());
        post("192.0.2.2", "/api/v1/auth/login");
        now.set(Duration.ofSeconds(45).toNanos());
        post("192.0.2.1", "/api/v1/auth/login");
        now.set(Duration.ofMinutes(1).toNanos());
        for (int request = 0; request < 30; request++) {
            assertThat(post("192.0.2.1", "/api/v1/auth/login").getResponse().getStatusCode().value()).isEqualTo(200);
        }
        for (int request = 1; request < 30; request++) {
            assertThat(post("192.0.2.2", "/api/v1/auth/login").getResponse().getStatusCode().value()).isEqualTo(200);
        }
        assertThat(post("192.0.2.2", "/api/v1/auth/login").getResponse().getStatusCode().value()).isEqualTo(429);
    }

    @Test
    void shouldBoundMemoryWithoutEvictingActiveClientsAndRecoverCapacityAfterExpiry() {
        for (int address = 0; address < 10_000; address++) {
            assertThat(post("198.18." + address / 256 + "." + address % 256, "/api/v1/auth/login")
                    .getResponse().getStatusCode().value()).isEqualTo(200);
        }
        assertThat(post("192.0.2.1", "/api/v1/auth/login").getResponse().getStatusCode().value()).isEqualTo(429);
        assertThat(post("198.18.0.0", "/api/v1/auth/login").getResponse().getStatusCode().value()).isEqualTo(200);
        now.set(Duration.ofMinutes(1).toNanos());
        assertThat(post("192.0.2.1", "/api/v1/auth/login").getResponse().getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void shouldAtomicallyAdmitOnlyTheBudgetUnderConcurrentRequests() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(8)) {
            var outcomes = IntStream.range(0, 50).mapToObj(index -> workers.submit(() -> {
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return post("192.0.2.1", "/api/v1/auth/login").getResponse().getStatusCode().value();
            })).toList();
            start.countDown();
            int admitted = 0;
            int denied = 0;
            for (var outcome : outcomes) {
                int status = outcome.get(10, TimeUnit.SECONDS);
                if (status == 200) admitted++;
                else if (status == 429) denied++;
                else throw new AssertionError("Unexpected credential admission result");
            }
            assertThat(admitted).isEqualTo(30);
            assertThat(denied).isEqualTo(20);
        }
    }

    private MockServerWebExchange post(String address, String path) {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.method(HttpMethod.POST, URI.create(path))
                .remoteAddress(new InetSocketAddress(address, 12345)).build());
        filter.filter(exchange, request -> {
            request.getResponse().setStatusCode(HttpStatus.OK);
            return Mono.empty();
        }).block(Duration.ofSeconds(3));
        return exchange;
    }
}
