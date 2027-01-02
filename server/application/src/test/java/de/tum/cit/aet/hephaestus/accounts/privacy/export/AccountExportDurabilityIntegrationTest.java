package de.tum.cit.aet.hephaestus.accounts.privacy.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.auth.AccountPurger;
import de.tum.cit.aet.hephaestus.platform.jobs.PublicationRedeliveryJob;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@DisplayName("Account export across an interrupted generation")
class AccountExportDurabilityIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private AccountExportService exports;

    @Autowired
    private ExportGenerationWorker worker;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private AccountPurger purger;

    @Autowired
    private FailedEventPublications failedPublications;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private final JdbcTemplate fixture = PostgreSQLTestContainer.ownerJdbc();

    private TransactionTemplate transactions;

    @BeforeEach
    void callAsAPerson() {
        exports = fixtureSql.asCaller(exports);
        accounts = fixtureSql.asCaller(accounts);
        purger = fixtureSql.asCaller(purger);
        transactions = fixtureSql.asCaller(new TransactionTemplate(transactionManager));
    }

    @Test
    void shouldRollBackTheExportAuditAndPublicationWithTheRequest() {
        long accountId = Objects.requireNonNull(
                accounts.save(new Account("Export rolled back")).getId());
        transactions.executeWithoutResult(tx -> {
            exports.requestExport(PersonActFixture.self(accountId));
            assertThat(publications(accountId)).hasSize(1);
            tx.setRollbackOnly();
        });

        assertExportsGone(accountId);
        assertThat(publications(accountId)).isEmpty();
        assertThat(fixture.queryForList(
                        "SELECT 1 FROM auth_event WHERE account_id = ? AND event_type = 'EXPORT_REQUESTED'",
                        Integer.class,
                        accountId))
                .isEmpty();
    }

    @Test
    void shouldRefuseTheAuthenticatedRequestWhenErasureStartsBeforeExportAdmission() throws Exception {
        long accountId = Objects.requireNonNull(
                accounts.save(new Account("Erasure first")).getId());
        var authenticated = new CompletableFuture<Void>();
        var erased = new CompletableFuture<Void>();
        try (var requests = Executors.newVirtualThreadPerTaskExecutor()) {
            var request = requests.submit(() -> {
                assertThatExceptionOfType(ResponseStatusException.class)
                        .isThrownBy(() -> transactions.executeWithoutResult(tx -> {
                            PersonAct act = authenticatedAct(accountId);
                            authenticated.complete(null);
                            erased.orTimeout(30, TimeUnit.SECONDS).join();
                            exports.requestExport(act);
                        }))
                        .satisfies(e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
            });
            try {
                authenticated.get(30, TimeUnit.SECONDS);
                purger.purge(accountId);
                // The open request holds the erasure, which erases nothing before the request ends.
                assertThat(accounts.findById(accountId).orElseThrow().getStatus())
                        .isEqualTo(Account.Status.DELETING);
            } finally {
                erased.complete(null);
            }
            request.get(30, TimeUnit.SECONDS);
        }
        assertExportsGone(accountId);
        assertThat(publications(accountId)).isEmpty();
        Awaitility.await().pollInSameThread().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            purger.purge(accountId);
            assertThat(accounts.findById(accountId).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETED);
        });
        assertExportsGone(accountId);
    }

    @UnboundEntryPoint
    @Test
    void shouldOrderErasureAfterAnAdmittedExportAndPreventItsRedeliveryFromCreatingABundle() throws Exception {
        long accountId = Objects.requireNonNull(
                accounts.save(new Account("Export admission first")).getId());
        PersonAct act = authenticatedAct(accountId);
        long readyId = Objects.requireNonNull(exports.requestExport(act).getId());
        assertThat(exports.downloadPayload(readyId, act)).isPresent();
        var generation = new CompletableFuture<AccountExportRequested>();
        try (var requests = Executors.newVirtualThreadPerTaskExecutor()) {
            var admission = HeldTransaction.holdIn(transactions, jdbc, () -> {
                long exportId =
                        Objects.requireNonNull(exports.requestExport(act).getId());
                assertThat(publications(accountId)).hasSize(1);
                generation.complete(new AccountExportRequested(exportId, accountId));
            });
            var erasure = CompletableFuture.runAsync(OrganizationJobs.capture(() -> purger.purge(accountId)), requests);
            admission.commitAfter(erasure, () -> assertThat(erasure).isNotDone());
            erasure.get(30, TimeUnit.SECONDS);
        }

        assertThat(accounts.findById(accountId).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETED);
        assertExportsGone(accountId);
        worker.on(generation.join());
        assertExportsGone(accountId);
        assertThat(publications(accountId)).isEmpty();
    }

    @UnboundEntryPoint
    @Test
    void shouldGenerateTheExportWhenTheRegistryResubmitsAnInterruptedGeneration() {
        long accountId = Objects.requireNonNull(
                accounts.save(new Account("Interrupted export subject")).getId());
        long[] exportId = new long[1];
        Map<String, @Nullable Object> owed = Objects.requireNonNull(transactions.execute(status -> {
            exportId[0] = Objects.requireNonNull(
                    exports.requestExport(PersonActFixture.self(accountId)).getId());
            // The owed generation commits with the PENDING row, before any listener runs.
            return fixtureRows.queryForMap(
                    "SELECT organization_id, listener_id, event_type, serialized_event FROM event_publication"
                            + " WHERE serialized_event LIKE ?",
                    publicationOf(exportId[0]));
        }));
        assertThat(status(exportId[0])).isEqualTo("READY");

        // The state a stopped process leaves: the export still pending, its publication marked FAILED by the staleness
        // monitor and older than the redelivery job's minimum age.
        fixture.update(
                "UPDATE account_export SET status = 'PENDING', payload = NULL, completed_at = NULL, expires_at = NULL"
                        + " WHERE id = ?",
                exportId[0]);
        assertThat(owed.get("organization_id")).isEqualTo(fixtureSql.first().id());
        fixtureRows.update(
                "INSERT INTO event_publication (organization_id, id, listener_id, event_type, serialized_event, publication_date,"
                        + " status, completion_attempts) VALUES (?, ?, ?, ?, ?, ?, 'FAILED', 1)",
                owed.get("organization_id"),
                UUID.randomUUID(),
                owed.get("listener_id"),
                owed.get("event_type"),
                owed.get("serialized_event"),
                Timestamp.from(Instant.now().minus(Duration.ofMinutes(10))));

        fixtureSql.first().bind().run(() -> new PublicationRedeliveryJob(failedPublications).resubmitFailed());

        assertThat(status(exportId[0])).isEqualTo("READY");
        assertThat(fixtureRows.queryForList(
                        "SELECT id FROM event_publication WHERE serialized_event LIKE ?", publicationOf(exportId[0])))
                .isEmpty();
    }

    @UnboundEntryPoint
    @Test
    void shouldLeaveAReadyExportUnchangedWhenItsGenerationIsDeliveredAgain() {
        long accountId = Objects.requireNonNull(
                accounts.save(new Account("Redelivered export subject")).getId());
        long exportId = Objects.requireNonNull(
                exports.requestExport(PersonActFixture.self(accountId)).getId());
        assertThat(status(exportId)).isEqualTo("READY");
        Object completedAt =
                fixture.queryForObject("SELECT completed_at FROM account_export WHERE id = ?", Object.class, exportId);

        worker.on(new AccountExportRequested(exportId, accountId));

        assertThat(status(exportId)).isEqualTo("READY");
        assertThat(fixture.queryForObject(
                        "SELECT completed_at FROM account_export WHERE id = ?", Object.class, exportId))
                .isEqualTo(completedAt);
    }

    private String status(long exportId) {
        return Objects.requireNonNull(
                fixture.queryForObject("SELECT status FROM account_export WHERE id = ?", String.class, exportId));
    }

    private static PersonAct authenticatedAct(long accountId) {
        var context = SecurityContextHolder.createEmptyContext();
        var jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject(Long.toString(accountId))
                .jti(UUID.randomUUID().toString())
                .build();
        context.setAuthentication(new JwtAuthenticationToken(jwt));
        SecurityContextHolder.setContext(context);
        try {
            return PersonAct.fromPrincipal();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private List<@Nullable UUID> publications(long accountId) {
        return fixtureRows.queryForList(
                """
                SELECT id FROM event_publication
                WHERE event_type = ? AND serialized_event::jsonb ->> 'accountId' = ?
                """, UUID.class, AccountExportRequested.class.getName(), Long.toString(accountId));
    }

    private void assertExportsGone(long accountId) {
        assertThat(fixture.queryForList("SELECT id FROM account_export WHERE account_id = ?", Long.class, accountId))
                .isEmpty();
    }

    private static String publicationOf(long exportId) {
        return "%\"exportId\":" + exportId + ",%";
    }
}
