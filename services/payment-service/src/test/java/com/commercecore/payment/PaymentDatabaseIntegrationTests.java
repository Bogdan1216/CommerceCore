package com.commercecore.payment;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.stream.Stream;

import com.commercecore.payment.application.CreatePaymentAttemptCommand;
import com.commercecore.payment.application.CreatePaymentAttemptService;
import com.commercecore.payment.application.GetPaymentAttemptService;
import com.commercecore.payment.application.MarkPaymentFailedService;
import com.commercecore.payment.application.MarkPaymentSucceededService;
import com.commercecore.payment.application.PaymentAttemptNotFoundException;
import com.commercecore.payment.domain.InvalidPaymentInputException;
import com.commercecore.payment.domain.InvalidPaymentStateException;
import com.commercecore.payment.domain.PaymentStatus;
import com.commercecore.payment.infrastructure.persistence.PaymentAttempt;
import com.commercecore.payment.infrastructure.persistence.PaymentAttemptRepository;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class PaymentDatabaseIntegrationTests {


    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private final JdbcTemplate jdbcTemplate;
    private final EntityManagerFactory entityManagerFactory;
    private final Environment environment;
    private final PaymentAttemptRepository paymentAttemptRepository;
    private final CreatePaymentAttemptService createService;
    private final GetPaymentAttemptService getService;
    private final MarkPaymentSucceededService succeededService;
    private final MarkPaymentFailedService failedService;

    @Autowired
    PaymentDatabaseIntegrationTests(JdbcTemplate jdbcTemplate, EntityManagerFactory entityManagerFactory,
            Environment environment, PaymentAttemptRepository paymentAttemptRepository,
            CreatePaymentAttemptService createService, GetPaymentAttemptService getService,
            MarkPaymentSucceededService succeededService, MarkPaymentFailedService failedService) {
        this.jdbcTemplate = jdbcTemplate;
        this.entityManagerFactory = entityManagerFactory;
        this.environment = environment;
        this.paymentAttemptRepository = paymentAttemptRepository;
        this.createService = createService;
        this.getService = getService;
        this.succeededService = succeededService;
        this.failedService = failedService;
    }

    @BeforeEach
    void clearAttempts() {
        paymentAttemptRepository.deleteAllInBatch();
    }

    @Test
    void shouldApplyFlywayMigrationsWithoutHibernateDdlOrOpenView() {
        assertThat(jdbcTemplate.queryForObject("SELECT version()", String.class)).startsWith("PostgreSQL ");
        assertThat(jdbcTemplate.queryForList("""
                SELECT version FROM public.flyway_schema_history WHERE success ORDER BY installed_rank
                """, String.class)).containsExactly("1", "2", "3", "4", "5", "6", "7");
        assertThat(jdbcTemplate.queryForObject("SELECT to_regclass('payment.payment_attempts')::text", String.class))
                .isEqualTo("payment.payment_attempts");
        assertThat(entityManagerFactory.getProperties().getOrDefault("hibernate.hbm2ddl.auto", "none")).isEqualTo("none");
        assertThat(environment.getProperty("spring.jpa.open-in-view", Boolean.class)).isFalse();
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_schema = 'payment' AND table_name = 'payment_attempts' AND is_nullable = 'NO'
                """, Long.class)).isEqualTo(8);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-0.0001"})
    void shouldRejectNonpositiveDatabaseAmount(String amount) {
        assertThatThrownBy(() -> insertAttempt(UUID.randomUUID(), new BigDecimal(amount), "EUR", "PENDING"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_payment_attempts_amount_positive");
    }

    @ParameterizedTest
    @ValueSource(strings = {"eur", "EU", "E1R"})
    void shouldRejectInvalidDatabaseCurrency(String currency) {
        assertThatThrownBy(() -> insertAttempt(UUID.randomUUID(), BigDecimal.ONE, currency, "PENDING"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_payment_attempts_currency");
    }

    @Test
    void shouldRejectUnsupportedDatabaseStatus() {
        assertThatThrownBy(() -> insertAttempt(UUID.randomUUID(), BigDecimal.ONE, "EUR", "REFUNDED"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_payment_attempts_status");
    }

    @ParameterizedTest
    @MethodSource("missingDatabaseFields")
    void shouldRejectMissingRequiredDatabaseFields(UUID orderId, BigDecimal amount, String currency, String status) {
        assertThatThrownBy(() -> insertAttempt(orderId, amount, currency, status))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    static Stream<Arguments> missingDatabaseFields() {
        return Stream.of(Arguments.of(null, BigDecimal.ONE, "EUR", "PENDING"),
                Arguments.of(UUID.randomUUID(), null, "EUR", "PENDING"),
                Arguments.of(UUID.randomUUID(), BigDecimal.ONE, null, "PENDING"),
                Arguments.of(UUID.randomUUID(), BigDecimal.ONE, "EUR", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"10.5000", "0.0001", "999999999999999.9999", "1.23000"})
    void shouldPersistExactAmountIncludingSupportedPrecisionBoundaries(String amount) {
        UUID orderId = UUID.randomUUID();
        BigDecimal authoritativeAmount = new BigDecimal(amount);

        PaymentAttempt created = createService.create(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, orderId, authoritativeAmount, "RON"));
        PaymentAttempt loaded = getService.getInternal(created.getId());

        assertThat(loaded.getId()).isNotNull();
        assertThat(loaded.getOrderId()).isEqualTo(orderId);
        assertThat(loaded.getAmount()).isEqualByComparingTo(authoritativeAmount);
        assertThat(loaded.getAmount().scale()).isEqualTo(4);
        assertThat(loaded.getCurrency()).isEqualTo("RON");
        assertThat(loaded.getStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(loaded.getCreatedAt()).isNotNull();
        assertThat(loaded.getUpdatedAt()).isEqualTo(loaded.getCreatedAt());
    }

    @ParameterizedTest
    @MethodSource("invalidCommands")
    void shouldRejectInvalidCreationWithoutPersistingAnAttempt(CreatePaymentAttemptCommand command) {
        assertThatThrownBy(() -> createService.create(command)).isInstanceOf(InvalidPaymentInputException.class);
        assertThat(paymentAttemptRepository.count()).isZero();
    }

    static Stream<Arguments> invalidCommands() {
        UUID orderId = UUID.randomUUID();
        return Stream.of(
                Arguments.of((Object) null),
                Arguments.of(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, null, BigDecimal.ONE, "EUR")),
                Arguments.of(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, orderId, null, "EUR")),
                Arguments.of(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, orderId, BigDecimal.ZERO, "EUR")),
                Arguments.of(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, orderId, new BigDecimal("-1"), "EUR")),
                Arguments.of(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, orderId, new BigDecimal("0.00001"), "EUR")),
                Arguments.of(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, orderId, new BigDecimal("1.23456"), "EUR")),
                Arguments.of(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, orderId, new BigDecimal("1000000000000000"), "EUR")),
                Arguments.of(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, orderId, BigDecimal.ONE, null)),
                Arguments.of(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, orderId, BigDecimal.ONE, "")),
                Arguments.of(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, orderId, BigDecimal.ONE, " ")),
                Arguments.of(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, orderId, BigDecimal.ONE, "eur")),
                Arguments.of(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, orderId, BigDecimal.ONE, "EU")),
                Arguments.of(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, orderId, BigDecimal.ONE, "EURO")),
                Arguments.of(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, orderId, BigDecimal.ONE, "E1R")));
    }

    @Test
    void shouldAllowIndependentAttemptsForTheSameOrder() {
        UUID orderId = UUID.randomUUID();
        PaymentAttempt first = createService.create(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, orderId, new BigDecimal("34.00"), "EUR"));
        PaymentAttempt second = createService.create(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, orderId, new BigDecimal("34.00"), "EUR"));

        succeededService.markSucceeded(first.getId());

        assertThat(getService.getInternal(first.getId()).getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(getService.getInternal(second.getId()).getStatus()).isEqualTo(PaymentStatus.PENDING);
        failedService.markFailed(second.getId());
        assertThat(first.getId()).isNotEqualTo(second.getId());
        assertThat(getService.getInternal(first.getId()).getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(getService.getInternal(second.getId()).getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(paymentAttemptRepository.findAll()).hasSize(2)
                .allSatisfy(attempt -> assertThat(attempt.getOrderId()).isEqualTo(orderId));
    }

    @ParameterizedTest
    @EnumSource(value = PaymentStatus.class, names = {"SUCCEEDED", "FAILED"})
    void shouldTransitionPendingAttemptWithoutChangingItsAuthoritativeValues(PaymentStatus terminal) {
        UUID id = createAttempt().getId();
        jdbcTemplate.update("UPDATE payment.payment_attempts SET updated_at = '2026-01-01T00:00:00Z' WHERE id = ?", id);
        PaymentAttempt before = getService.getInternal(id);

        transition(id, terminal);

        PaymentAttempt loaded = getService.getInternal(id);
        assertThat(loaded.getStatus()).isEqualTo(terminal);
        assertThat(loaded.getUpdatedAt()).isAfter(before.getUpdatedAt());
        assertThat(loaded).usingRecursiveComparison().ignoringFields("status", "updatedAt").isEqualTo(before);
    }

    @ParameterizedTest
    @CsvSource({"SUCCEEDED,SUCCEEDED", "FAILED,SUCCEEDED", "FAILED,FAILED", "SUCCEEDED,FAILED"})
    void shouldRejectEveryTerminalTransitionWithoutChangingPersistedState(PaymentStatus first, PaymentStatus second) {
        UUID id = createAttempt().getId();
        transition(id, first);
        PaymentAttempt before = getService.getInternal(id);

        assertThatThrownBy(() -> transition(id, second)).isInstanceOf(InvalidPaymentStateException.class);

        assertThat(getService.getInternal(id)).usingRecursiveComparison().isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"get", "succeed", "fail"})
    void shouldRejectMissingAndNullPaymentIds(String operation) {
        UUID missing = UUID.randomUUID();
        assertThatThrownBy(() -> invoke(operation, missing)).isInstanceOf(PaymentAttemptNotFoundException.class)
                .hasMessageContaining(missing.toString());
        assertThatThrownBy(() -> invoke(operation, null)).isInstanceOf(InvalidPaymentInputException.class);
    }

    private PaymentAttempt invoke(String operation, UUID id) {
        return switch (operation) {
            case "get" -> getService.getInternal(id);
            case "succeed" -> succeededService.markSucceeded(id);
            case "fail" -> failedService.markFailed(id);
            default -> throw new AssertionError("Unknown payment operation");
        };
    }

    private void transition(UUID id, PaymentStatus status) {
        if (status == PaymentStatus.SUCCEEDED) {
            succeededService.markSucceeded(id);
        } else {
            failedService.markFailed(id);
        }
    }

    private PaymentAttempt createAttempt() {
        return createService.create(new CreatePaymentAttemptCommand(TestIdentity.CUSTOMER, UUID.randomUUID(), new BigDecimal("34.00"), "EUR"));
    }

    private void insertAttempt(UUID orderId, BigDecimal amount, String currency, String status) {
        jdbcTemplate.update("""
                INSERT INTO payment.payment_attempts (customer_id, id, order_id, amount, currency, status) VALUES (?, ?, ?, ?, ?, ?)
                """, TestIdentity.CUSTOMER, UUID.randomUUID(), orderId, amount, currency, status);
    }
}
