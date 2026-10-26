package com.commercecore.checkout.infrastructure.http;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class CorrelationPropagationTests {
    @Test
    void shouldPropagateCorrelationToCartAndCatalogWithoutLeakingBearerToCatalog() {
        var builder = new CheckoutHttpConfiguration().checkoutHttpBuilder();
        var server = MockRestServiceServer.bindTo(builder).build();
        UUID id = UUID.randomUUID();
        server.expect(requestTo("http://cart/api/v1/carts/" + id))
                .andExpect(header("X-Correlation-Id", "propagation-123"))
                .andExpect(header("Authorization", "Bearer test-token"))
                .andRespond(withSuccess("{\"id\":\"" + id + "\",\"items\":[]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://catalog/api/v1/products/" + id))
                .andExpect(header("X-Correlation-Id", "propagation-123"))
                .andExpect(headerDoesNotExist("Authorization"))
                .andRespond(withSuccess("{\"id\":\"" + id + "\",\"name\":\"Example\",\"price\":1,\"currency\":\"EUR\"}", MediaType.APPLICATION_JSON));
        try (var ignored = MDC.putCloseable("correlationId", "propagation-123")) {
            new CartClient(builder, "http://cart").get(id, "test-token");
            new CatalogClient(builder, "http://catalog").get(id);
        }
        server.verify();
    }
}
