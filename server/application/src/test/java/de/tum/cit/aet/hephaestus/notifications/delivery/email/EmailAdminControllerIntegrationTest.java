package de.tum.cit.aet.hephaestus.notifications.delivery.email;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionResult;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RestoreRows;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import java.sql.Connection;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@Import(CapturingMailTestConfiguration.class)
@TestPropertySource(properties = "hephaestus.email.from=noreply@hephaestus.test")
class EmailAdminControllerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private CapturingJavaMailSender mailSender;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private DataSource dataSource;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private Emails emails;

    @Autowired
    private TestEmailNotice notice;

    @Autowired
    private ActionExecutor executor;

    @BeforeEach
    void releaseRestoreHold() {
        // Other tests share the Spring context and its captured mailbox.
        clearOutbox();
        setRestoreHold(false);
    }

    @AfterEach
    void clearOutbox() {
        mailSender.failWith(null);
        mailSender.sent().clear();
    }

    @Test
    @WithUser
    void shouldRefuseNonAdmins() {
        webTestClient
                .post()
                .uri("/admin/email/test")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("to", "someone@hephaestus.test"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        assertThat(mailSender.sent()).isEmpty();
    }

    @Test
    void shouldSendToTheGivenAddress() throws Exception {
        EmailTestResponseDTO response = webTestClient
                .post()
                .uri("/admin/email/test")
                .headers(asInstanceAdmin())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("to", "ops@hephaestus.test"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(EmailTestResponseDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.outcome()).isEqualTo(EmailOutcome.SENT);
        assertThat(response.to()).isEqualTo("ops@hephaestus.test");
        assertThat(response.messageId()).endsWith("@hephaestus.test>");
        assertThat(mailSender.sent()).hasSize(1);
        assertThat(mailSender.sent().getFirst().getSubject()).isEqualTo("Test email from Hephaestus");
    }

    @Test
    void shouldAnswerThatHephaestusIsUpdatingWhileAMigrationRunsAndHoldsTheOutboxTable() throws Exception {
        try (var _ = RunningMigration.start(dataSource);
                // A migration runs as the owner of the tables, not as the application.
                Connection ddl = Objects.requireNonNull(
                                PostgreSQLTestContainer.ownerJdbc().getDataSource())
                        .getConnection();
                var statement = ddl.createStatement()) {
            // A change set that rewrites the outbox holds its table: the refusal must not wait for it.
            ddl.setAutoCommit(false);
            statement.execute("LOCK TABLE agent_action IN ACCESS EXCLUSIVE MODE");
            try {
                webTestClient
                        .post()
                        .uri("/admin/email/test")
                        .headers(asInstanceAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(Map.of("to", "ops@hephaestus.test"))
                        .exchange()
                        .expectStatus()
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
                        .expectHeader()
                        .valueEquals(HttpHeaders.RETRY_AFTER, "60")
                        .expectHeader()
                        .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                        .expectBody()
                        .jsonPath("$.status")
                        .isEqualTo(503)
                        .jsonPath("$.title")
                        .isEqualTo("Hephaestus is updating");
            } finally {
                ddl.rollback();
            }
        }
        assertThat(mailSender.sent()).isEmpty();
    }

    @Test
    void shouldRejectAMalformedAddressBeforeTouchingTheRelay() {
        webTestClient
                .post()
                .uri("/admin/email/test")
                .headers(asInstanceAdmin())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("to", "not-an-address"))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo(400);
        assertThat(mailSender.sent()).isEmpty();
    }

    @Test
    void shouldReportRestoreHoldInsteadOfSending() {
        setRestoreHold(true);
        try {
            webTestClient
                    .post()
                    .uri("/admin/email/test")
                    .headers(asInstanceAdmin())
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("to", "ops@hephaestus.test"))
                    .exchange()
                    .expectStatus()
                    .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
                    .expectBody(Void.class);
            assertThat(mailSender.sent()).isEmpty();
        } finally {
            setRestoreHold(false);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldFallBackToTheCallersVerifiedAddress(boolean sendEmptyAddress) {
        String address = "admin-" + UUID.randomUUID() + "@hephaestus.test";
        Account account = new Account("Admin " + address);
        account.setPrimaryEmail(address);
        account.setPrimaryEmailVerifiedAt(Instant.now());
        long accountId = Objects.requireNonNull(accountRepository.save(account).getId());

        var request = webTestClient
                .post()
                .uri("/admin/email/test")
                .headers(headers -> headers.setBearerAuth("mock-jwt-sub-" + accountId));
        var submission = sendEmptyAddress
                ? request.contentType(MediaType.APPLICATION_JSON).bodyValue(Map.of("to", ""))
                : request;
        EmailTestResponseDTO response = submission
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(EmailTestResponseDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.outcome()).isEqualTo(EmailOutcome.SENT);
        assertThat(response.to()).isEqualTo(address);
    }

    @Test
    void shouldReportNoRecipientWhenTheCallerHasNoVerifiedAddress() {
        long accountId = Objects.requireNonNull(
                accountRepository.save(new Account("No address")).getId());

        EmailTestResponseDTO response = webTestClient
                .post()
                .uri("/admin/email/test")
                .headers(headers -> headers.setBearerAuth("mock-jwt-sub-" + accountId))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(EmailTestResponseDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.outcome()).isEqualTo(EmailOutcome.NO_RECIPIENT);
        assertThat(response.to()).isNull();
    }

    @Test
    void shouldShowThatTheLastEmailWasNotSentWhenTheMailServerRefusesTheLogin() {
        mailSender.failWith(new MailAuthenticationException("refused"));
        sendTestEmail();
        status().jsonPath("$.configured")
                .isEqualTo(true)
                .jsonPath("$.lastEmail.result")
                .isEqualTo("NOT_SENT");

        mailSender.failWith(null);
        sendTestEmail();
        status().jsonPath("$.lastEmail.result")
                .isEqualTo("SENT")
                .jsonPath("$.lastEmail.at")
                .exists();
    }

    @Test
    void shouldCountAnEmailThatWaitsForItsNextTry() {
        mailSender.failWith(new MailAuthenticationException("refused"));
        var event = new TestEmailNotice.TestEmail(
                UUID.randomUUID(),
                "ops@hephaestus.test",
                instanceAdmin(),
                Instant.now().plusSeconds(600));
        var request = emails.request(notice, event, Emails.MAX_ATTEMPTS);
        try {
            assertThat(executor.runNow(request)).get().isInstanceOf(ActionResult.Retry.class);

            status().jsonPath("$.lastEmail.result")
                    .isEqualTo("NOT_SENT")
                    .jsonPath("$.waitingForRetry")
                    .value(Integer.class, waiting -> assertThat(waiting).isPositive());
        } finally {
            // An email that waits would reach the mailbox of a later test.
            jdbc.update("DELETE FROM agent_action WHERE idempotency_key = ?", request.idempotencyKey());
        }
    }

    /** All organizations send through one mail server, so a failure in another one is the last result here too. */
    @Test
    void shouldCountTheEmailsOfEveryOrganization() {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        sendTestEmail();
        long before = waitingForRetry();
        try {
            long second = Objects.requireNonNull(owner.queryForObject(
                    "INSERT INTO organization(host,name) VALUES ('mail.example.test','Mail') RETURNING id",
                    Long.class));
            UUID failed = UUID.randomUUID();
            owner.update(
                    """
                    INSERT INTO agent_action (id, organization_id, kind, lane_key, idempotency_key, delivery_key, state,
                      payload, max_attempts, attempts, next_attempt_at, created_at, updated_at, wanted, seen)
                    VALUES (?, ?, ?, ?, ?, ?, 'ADMITTED', '{}'::jsonb, 3, 1, now() + interval '1 day', now(),
                      clock_timestamp(), 'PRESENT', 'NOTHING')
                    """, failed, second, EmailAdapter.KIND.name(), "lane:" + failed, "key:" + failed, "to:" + failed);

            status().jsonPath("$.lastEmail.result").isEqualTo("NOT_SENT");
            assertThat(waitingForRetry()).isEqualTo(before + 1);
        } finally {
            databaseTestUtils.cleanDatabase();
        }
    }

    private long waitingForRetry() {
        return Objects.requireNonNull(webTestClient
                        .get()
                        .uri("/admin/email/status")
                        .headers(asInstanceAdmin())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(EmailAdminController.EmailStatusDTO.class)
                        .returnResult()
                        .getResponseBody())
                .waitingForRetry();
    }

    @Test
    void shouldKeepTheLastResultWhenRestoreHoldWithholdsTheNextEmail() {
        sendTestEmail();
        setRestoreHold(true);
        try {
            sendTestEmail(HttpStatus.SERVICE_UNAVAILABLE);
            status().jsonPath("$.lastEmail.result").isEqualTo("SENT");
        } finally {
            setRestoreHold(false);
        }
    }

    private void sendTestEmail() {
        sendTestEmail(HttpStatus.OK);
    }

    private void sendTestEmail(HttpStatus expected) {
        webTestClient
                .post()
                .uri("/admin/email/test")
                .headers(asInstanceAdmin())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("to", "ops@hephaestus.test"))
                .exchange()
                .expectStatus()
                .isEqualTo(expected)
                .expectBody(Void.class);
    }

    private WebTestClient.BodyContentSpec status() {
        return webTestClient
                .get()
                .uri("/admin/email/status")
                .headers(asInstanceAdmin())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody();
    }

    /**
     * An instance admin of this test's own. The seeded fixture admin does not outlive a workspace test that cleans the
     * shared database between this context's start and this class.
     */
    private Consumer<HttpHeaders> asInstanceAdmin() {
        long adminId = instanceAdmin();
        return headers -> headers.setBearerAuth("mock-jwt-admin-" + adminId);
    }

    private long instanceAdmin() {
        Account admin = new Account("Email admin");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        return Objects.requireNonNull(accountRepository.save(admin).getId());
    }

    private void setRestoreHold(boolean engaged) {
        RestoreRows.set(fixtureSql, engaged);
    }
}
