package de.tum.cit.aet.hephaestus.accounts.auth.export;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PrivacyJobMetrics;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRetentionService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepFixtures;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.ReadyExportFence;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Retention expires the exports of every account in bounded batches, and skips an export that another session holds. */
class AccountExportRetentionIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private AccountExportService accountExportService;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewIntegrationData reviews;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private ResultRetentionService resultRetention;

    /** The same clock the service reads — fixtures are positioned relative to it. */
    @Autowired
    private Clock clock;

    @BeforeEach
    void cleanState() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void expireRetention_expiresReadyExportPastRetention_andNullsPayload() {
        Instant past = Instant.now(clock).minus(Duration.ofHours(1));
        Long first = persistReadyExport(past);
        Long second = persistReadyExport(past);

        assertThat(accountExportService.expireRetention()).isGreaterThanOrEqualTo(2);

        for (long id : new long[] {first, second}) {
            assertThat(PostgreSQLTestContainer.ownerJdbc()
                            .queryForMap(
                                    "SELECT status, payload IS NULL AS cleared FROM account_export WHERE id = ?", id))
                    .containsEntry("status", "EXPIRED")
                    .containsEntry("cleared", true);
        }
    }

    @Test
    void shouldExpireTheOtherExportsWhileAnotherSessionHoldsOneAndExpireItInTheNextRun() throws SQLException {
        Instant past = Instant.now(clock).minus(Duration.ofHours(1));
        long held = persistReadyExport(past);
        long other = persistReadyExport(past);

        TestDatabase owner = PostgreSQLTestContainer.owner();
        try (Connection session = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password())) {
            session.setAutoCommit(false);
            try (var lock = session.prepareStatement("SELECT id FROM account_export WHERE id = ? FOR UPDATE")) {
                lock.setLong(1, held);
                lock.executeQuery().close();
            }

            accountExportService.expireRetention();

            assertExpired(other);
            assertThat(PostgreSQLTestContainer.ownerJdbc()
                            .queryForMap(
                                    "SELECT status, payload IS NOT NULL AS retained FROM account_export WHERE id = ?",
                                    held))
                    .containsEntry("status", "READY")
                    .containsEntry("retained", true);
            session.commit();
        }

        accountExportService.expireRetention();

        assertExpired(held);
    }

    @Test
    void shouldExpireAtMostOneBatchInATransactionAndTheRestInTheNextRun() {
        long accountId = Objects.requireNonNull(
                accountRepository.save(new Account("Export Retention Batch")).getId());
        List<Long> ids = PostgreSQLTestContainer.ownerJdbc()
                .query(
                        ReadyExportFence.CTE + """
                        INSERT INTO account_export(account_id, status, expires_at, payload)
                        SELECT ?, 'READY', TIMESTAMPTZ '2000-01-01 00:00:00+00' + n * INTERVAL '1 second', ?
                        FROM fence, generate_series(1, ?) n RETURNING id
                        """,
                        (rs, row) -> rs.getLong(1),
                        accountId,
                        accountId,
                        "{\"pii\":true}".getBytes(UTF_8),
                        ExportRetentionSweeper.BATCH + 1);

        assertThat(accountExportService.expireRetention()).isEqualTo(ExportRetentionSweeper.BATCH);
        assertThat(readyAmong(ids)).isEqualTo(1);

        new ExportRetentionSweeper(accountExportService, new PrivacyJobMetrics(new SimpleMeterRegistry()), clock)
                .sweep();

        assertThat(readyAmong(ids)).isZero();
    }

    @Test
    void shouldRefuseAnUnknownRuleAndKeepTheDownloadWindowEvenWithALaterCutoff() {
        Long id = persistReadyExport(Instant.now(clock).plus(Duration.ofHours(1)));

        assertThatThrownBy(() -> jdbc.queryForObject(
                        "SELECT public.person_row_sweep('UNKNOWN', NULL, NULL, clock_timestamp())", Integer.class))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.queryForObject(
                        "SELECT public.person_row_sweep('EXPIRED_EXPORTS', NULL::timestamptz)", Integer.class))
                .isInstanceOf(DataAccessException.class);
        jdbc.queryForObject(
                "SELECT public.person_row_sweep('EXPIRED_EXPORTS', NULL, NULL, 'infinity'::timestamptz)",
                Integer.class);

        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForMap(
                                "SELECT status, payload IS NOT NULL AS retained FROM account_export WHERE id = ?", id))
                .containsEntry("status", "READY")
                .containsEntry("retained", true);
    }

    @Test
    void shouldExpireOnlyTheReadersDownloadWhenItsCallIsCleared() {
        assertPrivateCallExpiresExport("UPDATE review_step SET content=NULL WHERE workspace_id=? AND id=?");
    }

    @Test
    void shouldExpireOnlyTheReadersDownloadWhenItsCallIsDeleted() {
        assertPrivateCallExpiresExport("DELETE FROM review_step WHERE workspace_id=? AND id=?");
    }

    @Test
    void shouldExpireOnlyTheReadersDownloadWhenItsCallTextChanges() {
        assertPrivateCallExpiresExport("""
                UPDATE review_step SET content=jsonb_set(content,'{asked,prompt}','"Changed text"'::jsonb)
                WHERE workspace_id=? AND id=?
                """);
    }

    @Test
    void shouldExpireADownloadWhenResultRetentionClearsTheCallThatReadIt() {
        var scenario = reviews.scenario();
        long reader = Objects.requireNonNull(scenario.account().getId());
        var now = Instant.now(clock);
        var old = now.minus(Duration.ofDays(2));
        var prior = reviews.operationalResult(scenario, ResultOutcome.MET, old);
        reviews.end(prior, old.plusSeconds(1));
        var review = admissions.pending(scenario, now, reader);
        long workspace = review.review().getWorkspaceId();
        var content = """
                {"feedbackReader":{"earlier":{"%s":"practice"}},
                 "asked":{"prompt":"Private practice page prompt"},"answer":{"nothing":true}}
                """.formatted(prior.getId());
        var call = ReviewStepFixtures.store(
                workspace, review.jobId(), "feedback", ReviewStepView.State.SUCCEEDED, content);
        var readerKey = AfterReview.readerId(review.review().getId(), reader, AfterReview.Place.PAGE);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                UPDATE review_step SET kind='AGENT', model='STRONG', reader_id=?, reader_key=?
                WHERE workspace_id=? AND id=?
                """, reader, readerKey, workspace, call);
        long ready = persistReadyExport(reader, now.plus(Duration.ofHours(1)), content);

        resultRetention.purgeWorkspace(workspace, now.minus(Duration.ofDays(1)));

        assertThat(owner.queryForList(
                        "SELECT id FROM result WHERE workspace_id=? AND id=?", UUID.class, workspace, prior.getId()))
                .isEmpty();
        assertThat(owner.queryForObject(
                        "SELECT content::text FROM review_step WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        call))
                .as("the call content that read the expired result")
                .isNull();
        assertExpired(ready);
    }

    private void assertPrivateCallExpiresExport(String eraseCall) {
        var scenario = reviews.scenario();
        long reader = Objects.requireNonNull(scenario.account().getId());
        var now = Instant.now(clock);
        var review = admissions.pending(scenario, now, reader);
        long workspace = review.review().getWorkspaceId();
        var content = """
                {"asked":{"prompt":"Private practice page prompt"},"answer":{"nothing":true}}
                """;
        var call = ReviewStepFixtures.store(
                workspace, review.jobId(), "feedback", ReviewStepView.State.SUCCEEDED, content);
        var readerKey = AfterReview.readerId(review.review().getId(), reader, AfterReview.Place.PAGE);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                UPDATE review_step SET kind='AGENT', model='STRONG', reader_id=?, reader_key=?
                WHERE workspace_id=? AND id=?
                """, reader, readerKey, workspace, call);
        var expiresAt = now.plus(Duration.ofHours(1));
        long ready = persistReadyExport(reader, expiresAt, content);
        long other = persistReadyExport(expiresAt);

        assertThat(owner.update(eraseCall, workspace, call)).isEqualTo(1);

        assertExpired(ready);
        assertThat(owner.queryForMap("""
                SELECT status, payload IS NOT NULL AS retained FROM account_export WHERE id=?
                """, other))
                .containsEntry("status", "READY")
                .containsEntry("retained", true);
    }

    private void assertExpired(long id) {
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForMap("SELECT status, payload IS NULL AS cleared FROM account_export WHERE id = ?", id))
                .containsEntry("status", "EXPIRED")
                .containsEntry("cleared", true);
    }

    private long readyAmong(List<Long> ids) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT count(*) FROM account_export WHERE id = ANY(?) AND status = 'READY'",
                        Long.class,
                        (Object) ids.toArray(Long[]::new)));
    }

    private Long persistReadyExport(Instant expiresAt) {
        Account account = new Account("Export Retention Subject");
        long accountId = Objects.requireNonNull(accountRepository.save(account).getId());
        return persistReadyExport(accountId, expiresAt, "{\"pii\":true}");
    }

    private Long persistReadyExport(long accountId, Instant expiresAt, String payload) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        ReadyExportFence.CTE + """
                        INSERT INTO account_export(account_id, status, expires_at, payload)
                        SELECT ?, 'READY', ?, ? FROM fence RETURNING id
                        """,
                        Long.class,
                        accountId,
                        accountId,
                        Timestamp.from(expiresAt),
                        payload.getBytes(UTF_8)));
    }
}
