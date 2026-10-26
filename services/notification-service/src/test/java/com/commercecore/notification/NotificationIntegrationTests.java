package com.commercecore.notification;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.commercecore.notification.api.CheckoutCompletedRequest;
import com.commercecore.notification.application.CheckoutCompletedEvent;
import com.commercecore.notification.application.NotificationDeliveryWorker;
import com.commercecore.notification.infrastructure.email.SmtpOrderConfirmationEmailSender;
import com.commercecore.notification.infrastructure.persistence.NotificationStore;
import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@Timeout(120)
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NotificationIntegrationTests {
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static final IdentityStub IDENTITY = new IdentityStub();
    private static final String RECIPIENT = "buyer@notification.test";

    @Container @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");
    @Container
    static final GenericContainer<?> mailpit = new GenericContainer<>(DockerImageName.parse(
            "axllent/mailpit:v1.32.0@sha256:0790692be935ea4420d085694f7985b1f692ca6a8771ab0e0bd8ba75ac180498"))
            .withExposedPorts(1025, 8025).waitingFor(Wait.forHealthcheck());

    @DynamicPropertySource
    static void configuration(DynamicPropertyRegistry properties) {
        TestIdentity.configure(properties);
        properties.add("commercecore.machine.token-uri", () -> IDENTITY.url() + "/oauth2/token");
        properties.add("commercecore.services.identity", IDENTITY::url);
        properties.add("spring.mail.host", mailpit::getHost);
        properties.add("spring.mail.port", () -> mailpit.getMappedPort(1025));
    }

    private final int port;
    private final ObjectMapper json;
    private final JdbcTemplate jdbc;
    private final NotificationDeliveryWorker worker;
    private final NotificationStore store;
    private final MeterRegistry meters;
    private final TransactionTemplate transactions;
    private CheckoutCompletedEvent event;

    @Autowired
    NotificationIntegrationTests(@LocalServerPort int port, ObjectMapper json, JdbcTemplate jdbc,
            NotificationDeliveryWorker worker, NotificationStore store, MeterRegistry meters, PlatformTransactionManager manager) {
        this.port = port;
        this.json = json;
        this.jdbc = jdbc;
        this.worker = worker;
        this.store = store;
        this.meters = meters;
        transactions = new TransactionTemplate(manager);
    }

    @BeforeEach
    void setup() throws Exception {
        jdbc.execute("TRUNCATE notification.order_confirmations");
        IDENTITY.status = 200;
        IDENTITY.email = RECIPIENT;
        event = new CheckoutCompletedEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                Instant.now().truncatedTo(ChronoUnit.MICROS));
        assertThat(mail("DELETE", "/api/v1/messages").statusCode()).isEqualTo(200);
    }

    @Test
    void shouldDurablyAcceptAndSendOneEmailDespiteDuplicateDeliveryAndReplay() throws Exception {
        double before = meters.get("commercecore.notifications.accepted").counter().count();
        assertThat(put(event, TestIdentity.serviceToken()).statusCode()).isEqualTo(202);
        assertThat(status()).isEqualTo("PENDING");
        assertThat(messageCount()).isZero();
        assertThat(put(event, TestIdentity.serviceToken()).statusCode()).isEqualTo(202);
        assertThat(count()).isEqualTo(1);
        assertThat(meters.get("commercecore.notifications.accepted").counter().count() - before).isEqualTo(1);
        worker.deliverNext();
        assertThat(status()).isEqualTo("SENT");
        assertThat(jdbc.queryForObject("SELECT sent_at IS NOT NULL FROM notification.order_confirmations", Boolean.class)).isTrue();
        assertThat(messageCount()).isEqualTo(1);
        var message = mail("GET", "/api/v1/message/latest");
        assertThat(JsonPath.<String>read(message.body(), "$.Subject")).isEqualTo(SmtpOrderConfirmationEmailSender.SUBJECT);
        assertThat(JsonPath.<String>read(message.body(), "$.To[0].Address")).isEqualTo(RECIPIENT);
        assertThat(JsonPath.<String>read(message.body(), "$.Text")).contains(event.orderId().toString(), "completed successfully");
        assertThat(put(event, TestIdentity.serviceToken()).statusCode()).isEqualTo(202);
        worker.deliverNext();
        assertThat(messageCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM notification.order_confirmations", Integer.class)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"checkout", "order", "customer", "time"})
    void shouldRejectAnEventIdentityWithConflictingImmutablePayload(String field) throws Exception {
        assertThat(put(event, TestIdentity.serviceToken()).statusCode()).isEqualTo(202);
        var changed = new CheckoutCompletedEvent(event.eventId(), field.equals("checkout") ? UUID.randomUUID() : event.checkoutId(),
                field.equals("order") ? UUID.randomUUID() : event.orderId(), field.equals("customer") ? UUID.randomUUID() : event.customerId(),
                field.equals("time") ? event.occurredAt().plus(1, ChronoUnit.MICROS) : event.occurredAt());
        assertThat(put(changed, TestIdentity.serviceToken()).statusCode()).isEqualTo(409);
        assertThat(count()).isEqualTo(1);
        assertThat(status()).isEqualTo("PENDING");
    }

    @Test
    void shouldNotCreateASecondLogicalConfirmationForAnotherEventIdOfTheSameCheckout() throws Exception {
        assertThat(put(event, TestIdentity.serviceToken()).statusCode()).isEqualTo(202);
        var changed = new CheckoutCompletedEvent(UUID.randomUUID(), event.checkoutId(), event.orderId(), event.customerId(), event.occurredAt());
        assertThat(put(changed, TestIdentity.serviceToken()).statusCode()).isEqualTo(409);
        assertThat(count()).isEqualTo(1);
    }

    @Test
    void shouldAcceptConcurrentDuplicateHttpRequestsAsOneDurableCommand() throws Exception {
        try (var callers = Executors.newFixedThreadPool(8)) {
            var futures = java.util.stream.IntStream.range(0, 16).mapToObj(index -> callers.submit(() ->
                    put(event, TestIdentity.serviceToken()).statusCode())).toList();
            for (var future : futures) assertThat(future.get(20, TimeUnit.SECONDS)).isEqualTo(202);
        }
        assertThat(count()).isEqualTo(1);
        worker.deliverNext();
        assertThat(messageCount()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "user", "admin", "expired", "audience", "kind", "client", "roles", "issuer", "key", "not-before", "scope", "payment", "valid"})
    void shouldRequireTheNotificationMachineCapability(String defect) throws Exception {
        String token = switch (defect) {
            case "missing" -> null;
            case "user", "admin" -> TestIdentity.token(TestIdentity.CUSTOMER, defect.equals("user") ? "USER" : "ADMIN");
            case "scope" -> TestIdentity.serviceToken("ungranted.internal", "");
            case "payment" -> TestIdentity.serviceToken("payment-service", "checkout.internal", "");
            default -> TestIdentity.serviceToken("notification.internal", defect);
        };
        int expected = defect.equals("valid") ? 202 : List.of("scope", "payment").contains(defect) ? 403 : 401;
        var response = put(event, token);
        assertThat(response.statusCode()).isEqualTo(expected);
        if (expected != 202) assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(count()).isEqualTo(expected == 202 ? 1 : 0);
    }

    @Test
    void shouldExposeOnlyOperationalHealthAndPrometheus() throws Exception {
        assertThat(request("GET", "/actuator/health", null, null).statusCode()).isEqualTo(200);
        var metrics = request("GET", "/actuator/prometheus", null, null);
        assertThat(metrics.statusCode()).isEqualTo(200);
        assertThat(metrics.body()).contains("commercecore_notifications_accepted_total", "commercecore_notifications_attempts_total",
                "commercecore_notifications_results_total", "hikaricp_connections_active");
        assertThat(request("GET", "/actuator/env", null, null).statusCode()).isEqualTo(401);
        assertThat(request("GET", "/api/v1/notifications", null, TestIdentity.serviceToken()).statusCode()).isEqualTo(401);
    }

    @Test
    void shouldRejectMissingOrLossyPayloadAndMalformedUuid() throws Exception {
        assertThat(request("PUT", "/internal/v1/notification-events/" + event.eventId(), "{}", TestIdentity.serviceToken()).statusCode()).isEqualTo(400);
        assertThat(request("PUT", "/internal/v1/notification-events/not-a-uuid", json.writeValueAsString(payload(event)), TestIdentity.serviceToken()).statusCode()).isEqualTo(400);
        String precise = json.writeValueAsString(payload(event)).replace(event.occurredAt().toString(), "2026-10-26T12:00:00.123456789Z");
        assertThat(request("PUT", "/internal/v1/notification-events/" + event.eventId(), precise, TestIdentity.serviceToken()).statusCode()).isEqualTo(400);
        assertThat(count()).isZero();
    }

    @Test
    void shouldRollbackIngestionAndItsAcceptedCounter() {
        double before = meters.get("commercecore.notifications.accepted").counter().count();
        transactions.executeWithoutResult(status -> { store.accept(event); status.setRollbackOnly(); });
        assertThat(count()).isZero();
        assertThat(meters.get("commercecore.notifications.accepted").counter().count()).isEqualTo(before);
    }

    @Test
    void shouldSkipARowLockedByAnotherWorkerAndNeverClaimItTwice() throws Exception {
        store.accept(event);
        CountDownLatch claimed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> transactions.execute(status -> {
                var claim = store.claimDue().orElseThrow();
                claimed.countDown();
                try { assertThat(release.await(10, TimeUnit.SECONDS)).isTrue(); }
                catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IllegalStateException(failure); }
                return claim;
            }));
            assertThat(claimed.await(10, TimeUnit.SECONDS)).isTrue();
            try { assertThat(workers.submit(store::claimDue).get(5, TimeUnit.SECONDS)).isEmpty(); }
            finally { release.countDown(); }
            assertThat(first.get(10, TimeUnit.SECONDS)).isNotNull();
        }
        assertThat(store.claimDue()).isEmpty();
        assertThat(messageCount()).isZero();
    }

    @Test
    void shouldRecoverAnExpiredLeaseAndRejectStaleWorkerResults() {
        store.accept(event);
        var first = store.claimDue().orElseThrow();
        due();
        var recovered = store.claimDue().orElseThrow();
        assertThat(recovered.token()).isNotEqualTo(first.token());
        assertThat(store.sent(first)).isFalse();
        assertThat(store.failed(first, "stale", true)).isFalse();
        assertThat(store.sent(recovered)).isTrue();
        assertThat(status()).isEqualTo("SENT");
    }

    @Test
    void shouldRetryIdentityOutageWithoutEmailAndRecover() throws Exception {
        store.accept(event);
        IDENTITY.status = 503;
        worker.deliverNext();
        assertThat(status()).isEqualTo("PENDING");
        assertThat(messageCount()).isZero();
        IDENTITY.status = 200;
        due();
        worker.deliverNext();
        assertThat(status()).isEqualTo("SENT");
        assertThat(messageCount()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "invalid"})
    void shouldTreatMissingOrInvalidContactAsTerminal(String defect) throws Exception {
        store.accept(event);
        if (defect.equals("missing")) IDENTITY.status = 404;
        else IDENTITY.email = "not-an-email";
        worker.deliverNext();
        assertThat(status()).isEqualTo("FAILED");
        worker.deliverNext();
        assertThat(messageCount()).isZero();
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM notification.order_confirmations", Integer.class)).isEqualTo(1);
    }

    @Test
    void shouldRetrySmtpOutageWithoutFailingApplicationHealthAndRecover() throws Exception {
        store.accept(event);
        mailpit.getDockerClient().pauseContainerCmd(mailpit.getContainerId()).exec();
        try {
            worker.deliverNext();
            assertThat(status()).isEqualTo("PENDING");
            assertThat(request("GET", "/actuator/health", null, null).statusCode()).isEqualTo(200);
        } finally {
            mailpit.getDockerClient().unpauseContainerCmd(mailpit.getContainerId()).exec();
        }
        Wait.forHealthcheck().waitUntilReady(mailpit);
        due();
        worker.deliverNext();
        assertThat(status()).isEqualTo("SENT");
        assertThat(messageCount()).isEqualTo(1);
    }

    @Test
    void shouldBoundRetriesAndNotSendWhenIdentityRemainsUnavailable() throws Exception {
        store.accept(event);
        IDENTITY.status = 503;
        for (int attempt = 0; attempt < 10; attempt++) { due(); worker.deliverNext(); }
        assertThat(status()).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM notification.order_confirmations", Integer.class)).isEqualTo(10);
        worker.deliverNext();
        assertThat(messageCount()).isZero();
    }

    @Test
    void shouldTerminateACrashedFinalClaimAfterItsLeaseExpires() {
        store.accept(event);
        jdbc.update("UPDATE notification.order_confirmations SET attempt_count = 10, claim_token = ?, next_attempt_at = CURRENT_TIMESTAMP", UUID.randomUUID());
        assertThat(store.claimDue()).isEmpty();
        assertThat(status()).isEqualTo("FAILED");
    }

    @Test
    void shouldRejectNetworkDeliveryInsideAnOuterTransaction() {
        store.accept(event);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> worker.deliverNext()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM notification.order_confirmations", Integer.class)).isZero();
    }

    @Test
    void shouldKeepContactBodyAndCredentialsOutOfFailureLogs(CapturedOutput output) {
        store.accept(event);
        IDENTITY.status = 503;
        worker.deliverNext();
        assertThat(output.getAll()).doesNotContain(RECIPIENT, "test-only-notification-client-credential",
                "test-only-notification-access", "Your checkout has completed successfully");
    }

    private CheckoutCompletedRequest payload(CheckoutCompletedEvent value) {
        return new CheckoutCompletedRequest(value.checkoutId(), value.orderId(), value.customerId(), value.occurredAt());
    }
    private HttpResponse<String> put(CheckoutCompletedEvent value, String token) throws Exception {
        return request("PUT", "/internal/v1/notification-events/" + value.eventId(), json.writeValueAsString(payload(value)), token);
    }
    private HttpResponse<String> request(String method, String path, String body, String token) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(20));
        if (token != null) builder.header("Authorization", "Bearer " + token);
        if (body != null) builder.header("Content-Type", "application/json");
        return HTTP.send(builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
    private HttpResponse<String> mail(String method, String path) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create("http://" + mailpit.getHost() + ":" + mailpit.getMappedPort(8025) + path))
                .timeout(Duration.ofSeconds(10)).method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
    }
    private int messageCount() throws Exception { return JsonPath.read(mail("GET", "/api/v1/messages").body(), "$.total"); }
    private int count() { return jdbc.queryForObject("SELECT count(*) FROM notification.order_confirmations", Integer.class); }
    private String status() { return jdbc.queryForObject("SELECT status FROM notification.order_confirmations", String.class); }
    private void due() { jdbc.update("UPDATE notification.order_confirmations SET next_attempt_at = CURRENT_TIMESTAMP WHERE status = 'PENDING'"); }

    private static final class IdentityStub {
        private final HttpServer server;
        private volatile int status = 200;
        private volatile String email = RECIPIENT;

        private IdentityStub() {
            try {
                server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
                server.createContext("/oauth2/token", exchange -> {
                    exchange.getRequestBody().readAllBytes();
                    byte[] body = "{\"access_token\":\"test-only-notification-access\",\"token_type\":\"Bearer\",\"expires_in\":300}".getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, body.length);
                    try (var out = exchange.getResponseBody()) { out.write(body); }
                });
                server.createContext("/internal/v1/users/", exchange -> {
                    int code = "Bearer test-only-notification-access".equals(exchange.getRequestHeaders().getFirst("Authorization")) ? status : 401;
                    byte[] body = (code == 200 ? "{\"email\":\"" + email + "\"}" : "{}").getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(code, body.length);
                    try (var out = exchange.getResponseBody()) { out.write(body); }
                });
                server.start();
                Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
            } catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
        }
        private String url() { return "http://localhost:" + server.getAddress().getPort(); }
    }
}
