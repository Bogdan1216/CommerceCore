package com.commercecore.catalog;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import com.commercecore.catalog.application.ShoppingIntent;
import com.commercecore.catalog.infrastructure.ai.GeminiShoppingInterpreter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/** Explicit browser gate: real Gateway, Catalog, PostgreSQL and JWT verification; controlled Identity/model fixtures.
 * Run with -Dtest=ShoppingAssistantBrowserE2E after installing frontend dependencies and Chromium.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ShoppingAssistantBrowserE2E {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void identity(DynamicPropertyRegistry registry) { TestIdentity.configure(registry); }

    @MockitoBean
    private GeminiShoppingInterpreter interpreter;

    private final int catalogPort;
    private final ObjectMapper json;

    @Autowired
    ShoppingAssistantBrowserE2E(@LocalServerPort int catalogPort, ObjectMapper json) {
        this.catalogPort = catalogPort;
        this.json = json;
    }

    @Test
    void shouldCompleteTheShoppingJourneyThroughRealGatewayAndCatalog() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        while (!Files.isDirectory(root.resolve("frontend"))) root = root.getParent();
        Path evidence = root.resolve(".local/ai-polish");
        Files.createDirectories(evidence);
        try (ServerSocket gatewaySocket = new ServerSocket(8087)) {
            assertThat(gatewaySocket.isBound()).as("The explicit browser gate requires an unused local Gateway port").isTrue();
        }
        try (var fixture = new ClassPathResource("ai/shopping-evaluation.json").getInputStream()) {
            var dataset = json.readTree(fixture);
            Map<String, ShoppingIntent> interpretations = new java.util.HashMap<>();
            for (String section : new String[]{"conversation", "independent"}) {
                for (var turn : dataset.path(section)) {
                    interpretations.put(turn.path("message").asString(), json.treeToValue(turn.path("intent"), ShoppingIntent.class));
                }
            }
            when(interpreter.interpret(anyString(), any())).thenAnswer(call -> {
                ShoppingIntent intent = interpretations.get(call.getArgument(0, String.class));
                if (intent == null) throw new AssertionError("Unplanned model-fixture interaction");
                return intent;
            });
        }
        int browserPort = freePort();
        Process gateway = null;
        Process vite = null;
        Process browser = null;
        try {
            java.util.List<String> gatewayCommand = new java.util.ArrayList<>();
            if (System.getProperty("os.name").startsWith("Windows")) gatewayCommand.addAll(java.util.List.of("cmd.exe", "/c"));
            gatewayCommand.addAll(java.util.List.of(maven(root), "-pl", "services/api-gateway", "spring-boot:run"));
            var gatewayBuilder = new ProcessBuilder(gatewayCommand);
            gatewayBuilder.directory(root.toFile());
            gatewayBuilder.environment().putAll(Map.of("GATEWAY_PORT", "8087",
                    "CATALOG_SERVICE_URL", "http://localhost:" + catalogPort,
                    "COMMERCECORE_API_AUDIENCE", "commercecore-api",
                    "IDENTITY_ISSUER", TestIdentity.ISSUER, "IDENTITY_JWKS_URI", TestIdentity.jwksUri()));
            gateway = gatewayBuilder.redirectErrorStream(true).redirectOutput(evidence.resolve("gateway.log").toFile()).start();
            awaitReady("http://127.0.0.1:8087/actuator/health", gateway);
            vite = new ProcessBuilder("node", "node_modules/vite/bin/vite.js", "--host", "127.0.0.1", "--port", Integer.toString(browserPort), "--strictPort")
                    .directory(root.resolve("frontend").toFile()).redirectErrorStream(true)
                    .redirectOutput(evidence.resolve("vite.log").toFile()).start();
            awaitReady("http://127.0.0.1:" + browserPort, vite);
            var browserBuilder = new ProcessBuilder("node", "e2e/shopping-assistant-real.mjs");
            browserBuilder.directory(root.resolve("frontend").toFile());
            browserBuilder.environment().putAll(Map.of("AI_BROWSER_URL", "http://127.0.0.1:" + browserPort,
                    "AI_ADMIN_JWT", TestIdentity.token(TestIdentity.CUSTOMER, "ADMIN"),
                    "AI_CUSTOMER_JWT", TestIdentity.token(TestIdentity.OTHER, "USER")));
            browser = browserBuilder.redirectErrorStream(true).redirectOutput(evidence.resolve("browser.log").toFile()).start();
            assertThat(browser.waitFor(90, TimeUnit.SECONDS)).as("browser finishes within its deadline").isTrue();
            assertThat(browser.exitValue()).as("See ignored .local/ai-polish/browser.log for safe test diagnostics").isZero();
            org.mockito.Mockito.verify(interpreter, org.mockito.Mockito.times(10)).interpret(anyString(), any());
        } finally {
            stop(browser);
            stop(vite);
            stop(gateway);
        }
    }

    private String maven(Path root) {
        return root.resolve(System.getProperty("os.name").startsWith("Windows") ? "mvnw.cmd" : "mvnw").toString();
    }

    private int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) { return socket.getLocalPort(); }
    }

    private void awaitReady(String url, Process process) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            while (process.isAlive() && System.nanoTime() < deadline) {
                try {
                    if (client.send(HttpRequest.newBuilder(URI.create(url)).header("Accept", "*/*")
                            .timeout(Duration.ofSeconds(2)).build(),
                            HttpResponse.BodyHandlers.discarding()).statusCode() == 200) return;
                } catch (java.io.IOException ignored) {
                    // The run-owned process has not bound its HTTP socket yet.
                }
                Thread.sleep(200);
            }
        }
        throw new AssertionError("Run-owned application did not become ready; inspect ignored fixture logs.");
    }

    private void stop(Process process) throws Exception {
        if (process == null) return;
        var children = process.descendants().toList();
        children.forEach(ProcessHandle::destroy);
        process.destroy();
        if (!process.waitFor(5, TimeUnit.SECONDS)) {
            children.forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
        }
    }
}
