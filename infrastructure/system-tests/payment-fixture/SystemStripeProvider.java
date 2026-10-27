package com.commercecore.payment.infrastructure.stripe;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;

import com.google.gson.JsonObject;
import com.stripe.Stripe;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** A narrow external-provider protocol fixture, not a CommerceCore service or a Stripe emulator. */
public final class SystemStripeProvider {
    private final Map<String, JsonObject> intents = new HashMap<>();
    private final Map<String, String> keys = new HashMap<>();
    private final Map<String, String> requests = new HashMap<>();
    private final String key = System.getenv("SYSTEM_STRIPE_KEY");

    public static void main(String[] args) throws IOException {
        if (args.length == 1 && args[0].equals("--version")) {
            System.out.println(Stripe.API_VERSION);
            return;
        }
        SystemStripeProvider fixture = new SystemStripeProvider();
        if (fixture.key == null || !fixture.key.startsWith("sk_test_system_")) {
            throw new IllegalStateException("A synthetic system-test key is required");
        }
        HttpServer server = HttpServer.create(new InetSocketAddress(19090), 0);
        server.createContext("/", fixture::handle);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();
    }

    private synchronized void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if (path.equals("/health")) {
            JsonObject health = new JsonObject();
            health.addProperty("apiVersion", Stripe.API_VERSION);
            health.addProperty("intents", intents.size());
            reply(exchange, 200, health);
            return;
        }
        if (!("Bearer " + key).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
            reply(exchange, 401, new JsonObject());
            return;
        }
        if (exchange.getRequestMethod().equals("GET") && path.startsWith("/v1/payment_intents/")) {
            JsonObject intent = intents.get(path.substring(path.lastIndexOf('/') + 1));
            reply(exchange, intent == null ? 404 : 200, intent == null ? new JsonObject() : intent);
            return;
        }
        if (!exchange.getRequestMethod().equals("POST") || !path.equals("/v1/payment_intents")) {
            reply(exchange, 404, new JsonObject());
            return;
        }
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<String, String> form = new HashMap<>();
        for (String pair : body.split("&")) {
            String[] parts = pair.split("=", 2);
            form.put(URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                    parts.length == 2 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "");
        }
        String idempotencyKey = exchange.getRequestHeaders().getFirst("Idempotency-Key");
        if (idempotencyKey == null || !form.keySet().containsAll(java.util.Set.of("amount", "currency",
                "metadata[paymentAttemptId]", "metadata[orderId]"))) {
            reply(exchange, 400, new JsonObject());
            return;
        }
        String existing = keys.get(idempotencyKey);
        if (existing != null) {
            reply(exchange, body.equals(requests.get(idempotencyKey)) ? 200 : 409, intents.get(existing));
            return;
        }
        JsonObject metadata = new JsonObject();
        metadata.addProperty("paymentAttemptId", form.get("metadata[paymentAttemptId]"));
        metadata.addProperty("orderId", form.get("metadata[orderId]"));
        String id = "pi_system" + UUID.randomUUID().toString().replace("-", "");
        JsonObject intent = new JsonObject();
        intent.addProperty("id", id);
        intent.addProperty("object", "payment_intent");
        intent.addProperty("amount", Long.parseLong(form.get("amount")));
        intent.addProperty("currency", form.get("currency"));
        intent.addProperty("status", "requires_payment_method");
        intent.addProperty("client_secret", id + "_secret_system_fixture");
        intent.add("metadata", metadata);
        intents.put(id, intent);
        keys.put(idempotencyKey, id);
        requests.put(idempotencyKey, body);
        reply(exchange, 200, intent);
    }

    private void reply(HttpExchange exchange, int status, JsonObject body) throws IOException {
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) { output.write(bytes); }
        exchange.close();
    }
}
