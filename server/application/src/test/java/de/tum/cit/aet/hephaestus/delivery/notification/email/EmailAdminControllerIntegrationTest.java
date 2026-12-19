package de.tum.cit.aet.hephaestus.delivery.notification.email;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailDeliveryResult.Outcome;
import de.tum.cit.aet.hephaestus.operations.core.settings.InstanceSettings;
import de.tum.cit.aet.hephaestus.operations.core.settings.InstanceSettingsService;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
    private InstanceSettingsService instanceSettingsService;

    @Autowired
    private DataSource dataSource;

    @BeforeEach
    void releaseSilentMode() {
        setSilentMode(false);
    }

    @AfterEach
    void clearOutbox() {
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
        assertThat(response.outcome()).isEqualTo(Outcome.SENT);
        assertThat(response.to()).isEqualTo("ops@hephaestus.test");
        assertThat(response.messageId()).endsWith("@hephaestus.test>");
        assertThat(mailSender.sent()).hasSize(1);
        assertThat(mailSender.sent().getFirst().getSubject()).isEqualTo("Test email from Hephaestus");
    }

    @Test
    void shouldAnswerThatHephaestusIsUpdatingWhileAMigrationRunsAndHoldsTheOutboxTable() throws Exception {
        try (var _ = RunningMigration.start(dataSource);
                Connection ddl = dataSource.getConnection();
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
    void shouldReportSilentModeInsteadOfSending() {
        setSilentMode(true);
        try {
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
            assertThat(response.outcome()).isEqualTo(Outcome.SILENT_MODE);
            assertThat(mailSender.sent()).isEmpty();
        } finally {
            setSilentMode(false);
        }
    }

    @Test
    void shouldFallBackToTheCallersVerifiedAddress() {
        String address = "admin-" + UUID.randomUUID() + "@hephaestus.test";
        Account account = new Account("Admin " + address);
        account.setPrimaryEmail(address);
        account.setPrimaryEmailVerifiedAt(Instant.now());
        long accountId = Objects.requireNonNull(accountRepository.save(account).getId());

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
        assertThat(response.outcome()).isEqualTo(Outcome.SENT);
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
        assertThat(response.outcome()).isEqualTo(Outcome.NO_RECIPIENT);
        assertThat(response.to()).isNull();
    }

    /**
     * An instance admin of this test's own. The seeded fixture admin does not outlive a workspace test that cleans the
     * shared database between this context's start and this class.
     */
    private Consumer<HttpHeaders> asInstanceAdmin() {
        Account admin = new Account("Email admin");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId = Objects.requireNonNull(accountRepository.save(admin).getId());
        return headers -> headers.setBearerAuth("mock-jwt-admin-" + adminId);
    }

    private void setSilentMode(boolean engaged) {
        InstanceSettings current = instanceSettingsService.get();
        if (current.isSilentModeEngaged() != engaged) {
            instanceSettingsService.updateSilentMode(
                    engaged,
                    engaged ? "notification test" : null,
                    null,
                    EntityTagPrecondition.parse("\"" + current.getVersion() + "\""));
        }
    }
}
