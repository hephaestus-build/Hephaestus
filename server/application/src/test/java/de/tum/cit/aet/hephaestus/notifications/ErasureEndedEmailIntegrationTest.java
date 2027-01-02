package de.tum.cit.aet.hephaestus.notifications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.web.AccountWebController.AccountDeletionDTO;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionTestSupport;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.CapturingJavaMailSender;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.CapturingMailTestConfiguration;
import de.tum.cit.aet.hephaestus.platform.privacy.AccountDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataReplyDeletions.Evidence;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest.State;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RestoreRows;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The address of an erased person is in one place at a time, and in none after the email. */
@Import(CapturingMailTestConfiguration.class)
@TestPropertySource(properties = "hephaestus.email.from=noreply@hephaestus.test")
@ExtendWith(OutputCaptureExtension.class)
class ErasureEndedEmailIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PersonDataService personData;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private AccountDeletion deletion;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private CapturingJavaMailSender sender;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private WebTestClient client;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private final String address = "erased-" + UUID.randomUUID() + "@hephaestus.test";

    @BeforeEach
    void allowDelivery() {
        RestoreRows.turnOff(fixtureSql);
        sender.failWith(null);
    }

    @Test
    void shouldTellThePersonOnceWhenTheirDeletionEndsAndKeepTheAddressNowhere(CapturedOutput output) {
        UUID request = admittedDeletion();

        assertThat(tablesWithTheAddress()).containsExactly("public.account", "public.person_data_request");
        assertThat(adminAnswer(request)).doesNotContain(address);
        ActionTestSupport.drain(executor, fixtureRows);
        assertThat(mailToThePerson()).as("nothing ended yet").isEmpty();

        personData.run(request);
        assertThat(tablesWithTheAddress()).as("the email takes it over").containsExactly("public.agent_action");
        personData.run(request);
        ActionTestSupport.drain(executor, fixtureRows);

        assertThat(mailToThePerson()).containsExactly("Hephaestus has finished erasing your data");
        assertThat(tablesWithTheAddress()).isEmpty();
        assertThat(adminAnswer(request)).doesNotContain(address);
        assertThat(output.getAll()).doesNotContain(address);
    }

    @Test
    void shouldSendTheEmailThatTheAnswerToADeletionPromises() {
        assertThat(delete(account(Instant.now())).emailFollows()).isTrue();

        ActionTestSupport.drain(executor, fixtureRows);

        assertThat(mailToThePerson()).hasSize(1);
        assertThat(tablesWithTheAddress()).isEmpty();
    }

    @Test
    void shouldTellThePersonWhomAnAdministratorErasesAndDropTheAddressOfAnEmailThatIsTooLate() {
        long account = account(Instant.now());
        UUID request = erasureByAnAdministrator(account);
        assertThat(tablesWithTheAddress()).contains("public.person_data_request");

        personData.run(request);
        assertThat(fixtureRows.update(
                        "UPDATE agent_action SET expires_at = now() - interval '1 second' WHERE idempotency_key = ?",
                        "email:erasure_ended:" + request))
                .isOne();
        ActionTestSupport.drain(executor, fixtureRows);

        assertThat(mailToThePerson()).isEmpty();
        assertThat(tablesWithTheAddress()).isEmpty();
    }

    @Test
    void shouldPromiseNoEmailToAPersonWithoutAVerifiedAddress() {
        assertThat(delete(account(null)).emailFollows()).isFalse();

        ActionTestSupport.drain(executor, fixtureRows);

        assertThat(mailToThePerson()).isEmpty();
        assertThat(tablesWithTheAddress()).isEmpty();
    }

    @Test
    void shouldSendNothingWhenARecoveryFinishesTheErasure() {
        UUID request = admittedDeletion();

        personData.runRecovery(request, new Evidence(Set.of(), Set.of()));
        ActionTestSupport.drain(executor, fixtureRows);

        assertThat(personData.get(request).request().getState()).isEqualTo(State.COMPLETE);
        assertThat(mailToThePerson()).isEmpty();
        assertThat(tablesWithTheAddress()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = State.class,
            names = {"ERASING", "FAILED"},
            mode = EnumSource.Mode.EXCLUDE)
    void shouldRefuseToStoreAnAddressOutsideAnOpenErasure(State state) {
        assertThatThrownBy(() -> fixtureRows.update("""
                        INSERT INTO person_data_request
                            (id, organization_id, state, completed_json, counts_json, created_at, expires_at, version,
                             notice_address)
                        SELECT gen_random_uuid(), id, ?, '{}', '{}', now(), now(), 0, ? FROM organization LIMIT 1
                        """, state.name(), address))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_person_data_request_notice_address");
    }

    /** A person's own deletion before its erasure starts. In a test the endpoint also erases, in the same request. */
    private UUID admittedDeletion() {
        long account = account(Instant.now());
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(_ -> {
            var request = Objects.requireNonNull(personData.admitOwnErasure(account));
            deletion.startErasureOnce(account);
            return request.getId();
        }));
    }

    private AccountDeletionDTO delete(long account) {
        return Objects.requireNonNull(client.delete()
                .uri("/user")
                .header("X-Confirm-Delete", Long.toString(account))
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.OK)
                .expectBody(AccountDeletionDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private UUID erasureByAnAdministrator(long account) {
        long administrator = administrator();
        UUID request =
                personData.preview(administrator, account, List.of()).request().getId();
        personData.requestErasure(request, administrator, false, false);
        return request;
    }

    private String adminAnswer(UUID request) {
        return Objects.requireNonNull(client.get()
                .uri("/admin/person-data/{id}", request)
                .headers(headers -> headers.setBearerAuth("mock-jwt-organization-admin-" + administrator()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    private long administrator() {
        var administrator = new Account("Erasure notice administrator");
        administrator.setOrganizationAdmin(true);
        return Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
    }

    private long account(@Nullable Instant verifiedAt) {
        var account = new Account("Person who leaves");
        account.setPrimaryEmail(address);
        account.setPrimaryEmailVerifiedAt(verifiedAt);
        return Objects.requireNonNull(accounts.saveAndFlush(account).getId());
    }

    private List<String> mailToThePerson() {
        return sender.sent().stream()
                .filter(message -> address.equals(header(message, "To")))
                .map(message -> header(message, "Subject"))
                .toList();
    }

    private static String header(MimeMessage message, String name) {
        try {
            return Objects.requireNonNull(message.getHeader(name, null));
        } catch (MessagingException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /** Every table of the database, so a new copy of the address anywhere fails the test. */
    private Set<String> tablesWithTheAddress() {
        var found = new TreeSet<String>();
        // The owner of the tables reads every workspace. The application's role would fail without one.
        var owner = PostgreSQLTestContainer.ownerJdbc();
        for (String table : owner.queryForList("""
                SELECT quote_ident(table_schema) || '.' || quote_ident(table_name) FROM information_schema.tables
                WHERE table_type = 'BASE TABLE' AND table_schema NOT IN ('pg_catalog', 'information_schema')
                """, String.class)) {
            if (Boolean.TRUE.equals(owner.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM " + table + " whole_row WHERE whole_row::text LIKE ?)",
                    Boolean.class,
                    "%" + address + "%"))) found.add(table);
        }
        return found;
    }
}
