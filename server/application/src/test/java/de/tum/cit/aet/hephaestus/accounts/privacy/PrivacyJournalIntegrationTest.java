package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.NativeId;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ResearchSubjectReference;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("integration")
class PrivacyJournalIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private PrivacyJournal journal;

    @Autowired
    private PrivacyJournalMaintenance maintenance;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private PrivacyJournalShipping shipping;

    @Autowired
    private PrivacyJournalProperties properties;

    @Autowired
    private List<PersonDataCatalog> personDataCatalogs;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private TransactionTemplate transactions;

    @AfterEach
    void clearBackupObservation() {
        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM privacy_journal_backup_horizon WHERE id = 1");
    }

    @Test
    void shouldKeepFactsAndSignalAnUnavailableBackupHorizon() {
        var now = Instant.now();
        var old = journalFactAt(now.minus(Duration.ofDays(100)));

        clearBackupObservation();
        assertThat(maintenance.prune(now)).isZero();
        assertThat(count(old)).isOne();
        assertThat(backupHorizonUnavailable()).isEqualTo(1);

        observeBackup(null, now);
        assertThat(maintenance.prune(now)).isZero();
        assertThat(count(old)).isOne();
        assertThat(backupHorizonUnavailable()).isEqualTo(1);

        observeBackup(now.minus(Duration.ofDays(5)), now.minus(Duration.ofHours(31)));
        assertThat(maintenance.prune(now)).isZero();
        assertThat(count(old)).isOne();
        assertThat(backupHorizonUnavailable()).isEqualTo(1);

        var beforeBackupButWithinAgeLimit = journalFactAt(now.minus(Duration.ofDays(20)));
        observeBackup(now.minus(Duration.ofDays(5)), now);
        maintenance.prune(now);
        assertThat(count(old)).isZero();
        assertThat(count(beforeBackupButWithinAgeLimit)).isZero();
        assertThat(backupHorizonUnavailable()).isZero();
    }

    @Test
    void shouldKeepAnOldFactWhileABackupIsReplacingTheReport() throws Exception {
        var now = Instant.now();
        var old = journalFactAt(now.minus(Duration.ofDays(100)));
        observeBackup(now.minus(Duration.ofDays(5)), now.minusSeconds(1));

        var reporter = HeldTransaction.holdIn(transactions, jdbc, () -> fixtureRows.execute("""
            SELECT pg_advisory_xact_lock(hashtext('hephaestus'), hashtext('privacy-journal-backup-horizon'))
            """));
        var sweep = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(() -> maintenance.prune(now)));
        reporter.commitAfter(sweep);

        assertThat(sweep.get(20, TimeUnit.SECONDS)).isZero();
        assertThat(count(old)).isOne();
    }

    @Test
    void shouldKeepTheReportStableWhileTheSweepWaitsForAJournalRow() throws Exception {
        var now = Instant.now();
        var old = journalFactAt(now.minus(Duration.ofDays(100)));
        observeBackup(now.minus(Duration.ofDays(5)), now.minusSeconds(1));

        var row = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> fixtureRows.queryForObject(
                        "SELECT id FROM privacy_journal WHERE entry_id = ? FOR UPDATE", Long.class, old));
        var sweep = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(() -> maintenance.prune(now)));
        row.commitAfter(
                sweep,
                () -> assertThat(fixtureRows.queryForObject("""
            SELECT pg_try_advisory_xact_lock(hashtext('hephaestus'), hashtext('privacy-journal-backup-horizon'))
            """, Boolean.class)).isFalse());

        sweep.get(20, TimeUnit.SECONDS);
        assertThat(count(old)).isZero();
    }

    @Test
    void shouldPruneByAgeWhenBackupsAreExplicitlyOff() {
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        // Start from no boundary, so the assertion reads this sweep's, whatever another test stored.
        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM privacy_journal_prune_floor WHERE id = 1");
        var old = journalFactAt(now.minus(Duration.ofDays(36)));
        var recent = journalFactAt(now.minus(Duration.ofDays(34)));
        var withoutBackups = new PrivacyJournalMaintenance(
                jdbc,
                Clock.systemUTC(),
                new PrivacyJournalProperties(Duration.ofDays(35), false, properties.s3()),
                shipping,
                meters,
                transactions);

        withoutBackups.prune(now);

        assertThat(count(old)).isZero();
        assertThat(count(recent)).isOne();
        assertThat(prunedBefore())
                .as("a boundary above the cutoff would skip a fact that a restore lost")
                .isEqualTo(now.minus(Duration.ofDays(35)));
    }

    @Test
    void shouldRefuseARetentionThatAFactCanTakeToCommit() {
        assertThatThrownBy(() -> new PrivacyJournalProperties(Duration.ofHours(24), false, properties.s3()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("longer than 24 hours");
    }

    @Test
    void shouldKeepFactsFromOneDayBeforeTheOldestBackupAndRecordTheBoundary() {
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        // Start from no boundary, so the assertion reads this sweep's, whatever another test stored.
        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM privacy_journal_prune_floor WHERE id = 1");
        var oldestBackup = now.minusSeconds(100L * 86400);
        var boundary = oldestBackup.minus(Duration.ofHours(24));
        var before = UUID.randomUUID();
        var at = UUID.randomUUID();
        var after = UUID.randomUUID();
        for (var item : Map.of(before, -1, at, 0, after, 1).entrySet()) {
            fixtureRows.update("""
                INSERT INTO privacy_journal(entry_id, kind, refs, retention_observed_at)
                VALUES (?, 'ACCOUNT_ERASED', '{"accountId":37}', ?)
                """, item.getKey(), Timestamp.from(boundary.plusSeconds(item.getValue())));
        }

        // A failed rotation can leave an old backup in the repository even though the report is fresh.
        observeBackup(oldestBackup, now);
        maintenance.prune(now);

        assertThat(fixtureRows.queryForList(
                        "SELECT entry_id FROM privacy_journal WHERE entry_id IN (?,?,?)",
                        UUID.class,
                        before,
                        at,
                        after))
                .containsExactlyInAnyOrderElementsOf(List.of(at, after));
        assertThat(prunedBefore()).isEqualTo(boundary);

        // A report with an older recovery point never lowers the boundary that pruning already passed.
        observeBackup(oldestBackup.minus(Duration.ofDays(10)), now);
        maintenance.prune(now);
        assertThat(prunedBefore()).isEqualTo(boundary);
    }

    @Test
    void shouldKeepTheFirstFactWhenAWriterRecordsItsEntryIdAgain() {
        var id = UUID.randomUUID();
        transactions.executeWithoutResult(
                status -> journal.record(id, PrivacyJournalKind.ACCOUNT_ERASED, Map.of("accountId", 37L)));

        // Recovery's replay record holds the fact under its entry ID. A replayed writer finds it and adds nothing.
        transactions.executeWithoutResult(
                status -> journal.record(id, PrivacyJournalKind.ACCOUNT_ERASED, Map.of("accountId", 38L)));

        assertThat(fixtureRows.queryForList(
                        "SELECT refs ->> 'accountId' FROM privacy_journal WHERE entry_id = ?", String.class, id))
                .containsExactly("37");
    }

    @Test
    void shouldKeepAFactWhoseTransactionCommitsAfterTheBackupPoint() {
        var id = UUID.randomUUID();
        var backup = Objects.requireNonNull(transactions.execute(status -> {
            journal.record(id, PrivacyJournalKind.ACCOUNT_ERASED, Map.of("accountId", 37L));
            return fixtureRows.queryForObject("SELECT clock_timestamp()", Timestamp.class);
        }));
        assertThat(fixtureRows.queryForList(
                        "SELECT recorded_at < ? FROM privacy_journal WHERE entry_id = ?", Boolean.class, backup, id))
                .containsExactly(true);

        var now = backup.toInstant().plus(Duration.ofDays(100));
        observeBackup(backup.toInstant(), now);
        maintenance.prune(now);

        assertThat(fixtureRows.queryForList(
                        "SELECT retention_observed_at >= ? FROM privacy_journal WHERE entry_id = ?",
                        Boolean.class,
                        backup,
                        id))
                .containsExactly(true);
    }

    @Test
    void storesTheServerIdInTheRecoveryFormat() {
        var id = UUID.randomUUID();
        transactions.executeWithoutResult(status -> journal.record(
                id,
                PrivacyJournalKind.SLACK_CHANNEL_ERASED,
                Map.of("workspaceId", 37L, "channelId", new NativeId("C723"))));

        assertThat(fixtureRows.queryForList(
                        "SELECT refs->>'channelId' FROM privacy_journal WHERE entry_id = ?", String.class, id))
                .containsExactly("C723");
    }

    @Test
    void shouldRollBackTheFactWithItsCause() {
        var id = UUID.randomUUID();
        transactions.executeWithoutResult(status -> {
            journal.record(id, PrivacyJournalKind.RECORD_DELETED, Map.of("recordId", UUID.randomUUID()));
            assertThat(count(id)).isOne();
            status.setRollbackOnly();
        });
        assertThat(count(id)).isZero();
    }

    @Test
    void shouldExportOnlyTheAccountsRecoveryFactsAndKeepThemOnErasure() {
        var entryId = UUID.randomUUID();
        var releaseId = UUID.randomUUID();
        var someoneElse = UUID.randomUUID();
        var now = Instant.now();
        long account = Objects.requireNonNull(fixtureRows.queryForObject(
                "INSERT INTO account(display_name) VALUES ('Member') RETURNING id", Long.class));
        transactions.executeWithoutResult(status -> {
            journal.record(
                    entryId,
                    PrivacyJournalKind.MEMBERSHIP_ENDED,
                    Map.of("workspaceId", 357L, "accountId", account, "endedBy", "ADMIN"));
            journal.record(
                    someoneElse,
                    PrivacyJournalKind.MEMBERSHIP_ENDED,
                    Map.of("workspaceId", 357L, "accountId", account + 1, "endedBy", "ADMIN"));
            journal.record(
                    releaseId,
                    PrivacyJournalKind.RESEARCH_DATASET_RELEASED,
                    Map.of(
                            "datasetId",
                            releaseId,
                            "workspaceId",
                            357L,
                            "receiptDigest",
                            "a".repeat(64),
                            "releasedAt",
                            now,
                            "useUntil",
                            now.plusSeconds(3600),
                            "subjectLinks",
                            List.of(new ResearchSubjectReference(account, "released-row", 17L))));
        });
        var store = TestDataOwner.contributors(personDataCatalogs).stream()
                .map(personDataSteps::of)
                .filter(s -> s.store().equals(CorePrivacyPersonDataCatalog.PRIVACY_JOURNAL))
                .findFirst()
                .orElseThrow();
        var scope = new PersonScope(account, List.of(), List.of());
        var selected = store.select(scope);

        var fixtureIds = List.of(entryId.toString(), releaseId.toString(), someoneElse.toString());
        assertThat(PersonDataBundles.records(store, selected, scope))
                .filteredOn(entry -> fixtureIds.contains(entry.path("entry_id").asString()))
                .allSatisfy(entry -> assertThat(entry.has("refs")).isFalse())
                .extracting(entry -> entry.path("entry_id").asString() + ":"
                        + entry.path("kind").asString())
                .containsExactly(entryId + ":MEMBERSHIP_ENDED");
        assertThat(store.erase(selected, scope)).isZero();
        assertThat(count(entryId)).isOne();
    }

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private PersonDataService personData;

    @Test
    void shouldExportEachFactThatNamesTheExactIdentity() {
        var serverId = Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() ->
                        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")))
                .getId());
        var erasure = UUID.randomUUID();
        var withdrawal = UUID.randomUUID();
        var earlierWithdrawal = UUID.randomUUID();
        var otherTeam = UUID.randomUUID();
        var choice = UUID.randomUUID();
        var scope = new PersonScope(null, List.of(new PersonIdentity(serverId, "U123", "T123")), List.of());
        transactions.executeWithoutResult(status -> {
            journal.record(
                    erasure,
                    PrivacyJournalKind.PERSON_ERASED,
                    Map.of("identities", scope.identities(), "externalCopiesRemoved", false));
            // A fact about an account names the identities that the account had, also after the person lost it.
            journal.record(
                    choice,
                    PrivacyJournalKind.AI_CHOICE_NARROWED,
                    Map.of(
                            "accountId",
                            661L,
                            "choice",
                            "NO_AI",
                            "decidedAt",
                            Instant.now(),
                            "identities",
                            List.of(new PersonDataRecovery.NativeIdentity(
                                    "SLACK", serverId, "U123", "T123", Instant.now()))));
            journal.record(
                    otherTeam,
                    PrivacyJournalKind.PERSON_ERASED,
                    Map.of(
                            "identities",
                            List.of(new PersonIdentity(serverId, "U123", "T999")),
                            "externalCopiesRemoved",
                            false));
            journal.record(
                    withdrawal,
                    PrivacyJournalKind.SLACK_PARTICIPANT_WITHDRAWN,
                    Map.of(
                            "workspaceId",
                            357L,
                            "slackTeamId",
                            "T123",
                            "slackUserIds",
                            List.of("U009", "U123"),
                            "scope",
                            "MONITORED_CHANNELS",
                            "decidedAt",
                            Instant.now()));
            // The shape that an earlier release recorded names one Slack user.
            journal.record(
                    earlierWithdrawal,
                    PrivacyJournalKind.SLACK_PARTICIPANT_WITHDRAWN,
                    Map.of(
                            "workspaceId",
                            357L,
                            "slackTeamId",
                            "T123",
                            "slackUserIds",
                            List.of("U123"),
                            "scope",
                            "MONITORED_CHANNELS",
                            "decidedAt",
                            Instant.now()));
        });

        var store = TestDataOwner.contributors(personDataCatalogs).stream()
                .map(personDataSteps::of)
                .filter(s -> s.store().equals(CorePrivacyPersonDataCatalog.PRIVACY_JOURNAL))
                .findFirst()
                .orElseThrow();
        var fixtureIds = List.of(
                erasure.toString(),
                withdrawal.toString(),
                earlierWithdrawal.toString(),
                otherTeam.toString(),
                choice.toString());
        assertThat(PersonDataBundles.records(store, store.select(scope), scope))
                .filteredOn(entry -> fixtureIds.contains(entry.path("entry_id").asString()))
                .allSatisfy(entry -> assertThat(entry.has("refs")).isFalse())
                .extracting(entry -> entry.path("entry_id").asString())
                .containsExactlyInAnyOrder(
                        erasure.toString(), withdrawal.toString(), earlierWithdrawal.toString(), choice.toString());
    }

    @Test
    void shouldRecordTheAcceptedErasureOnceWithItsRequestId() {
        var administrator = new Account("Recovery operator");
        administrator.setOrganizationAdmin(true);
        var operatorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var accountId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Erasure subject")).getId());
        var serverId = providers
                .saveAndFlush(new IdentityProvider(
                        IdentityProviderType.GITLAB, "https://erasure-" + System.nanoTime() + ".example.test"))
                .getId();
        fixtureRows.update("""
                INSERT INTO identity(account_id, server_id, provider_user_key, provider_team_id, linked_at, linked_via)
                VALUES (?, ?, '42', '', '2026-02-01T00:00:00Z', 'SIGN_IN')
                """, accountId, serverId);
        var id = personData.preview(operatorId, accountId, List.of()).request().getId();

        personData.requestErasure(id, operatorId, false, false);
        personData.requestErasure(id, operatorId, false, false);

        assertThat(fixtureRows.queryForList(
                        "SELECT refs->'identities'->0->>'linkedAt' FROM privacy_journal WHERE entry_id = ?",
                        String.class,
                        id))
                .as("the erasure deletes the link, and a restore needs its time")
                .containsExactly("2026-02-01T00:00:00Z");
        assertThat(fixtureRows.queryForList(
                        "SELECT kind FROM privacy_journal WHERE entry_id = ? AND refs->>'accountId' = ?",
                        String.class,
                        id,
                        accountId.toString()))
                .containsExactly("PERSON_ERASED");
        assertThat(accounts.findById(accountId).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETING);
        assertThat(fixtureRows.queryForList(
                        "SELECT shipped_at IS NULL FROM privacy_journal WHERE entry_id = ?", Boolean.class, id))
                .containsExactly(true);
    }

    @Test
    void shouldLogInternalRecoveryTargetsWithoutIdentityFieldsOrSubjectLinks() {
        var membership = UUID.randomUUID();
        var release = UUID.randomUUID();
        var erasure = UUID.randomUUID();
        var now = Instant.now();
        var appender = new ListAppender<ILoggingEvent>();
        var logger = (Logger) LoggerFactory.getLogger(DatabasePrivacyJournal.class);
        appender.start();
        logger.addAppender(appender);
        try {
            transactions.executeWithoutResult(status -> {
                journal.record(
                        membership,
                        PrivacyJournalKind.MEMBERSHIP_ENDED,
                        Map.of("accountId", 418L, "workspaceId", 357L, "endedBy", "ADMIN"));
                journal.record(
                        release,
                        PrivacyJournalKind.RESEARCH_DATASET_RELEASED,
                        Map.of(
                                "datasetId",
                                release,
                                "workspaceId",
                                357L,
                                "receiptDigest",
                                "a".repeat(64),
                                "releasedAt",
                                now,
                                "useUntil",
                                now.plusSeconds(3600),
                                "subjectLinks",
                                List.of(new ResearchSubjectReference(418L, "released-row", 17L))));
                journal.record(
                        erasure,
                        PrivacyJournalKind.PERSON_ERASED,
                        Map.of(
                                "identities",
                                List.of(new PersonDataRecovery.NativeIdentity(
                                        "SLACK", 42L, "native-person-42", "native-team-42")),
                                "externalCopiesRemoved",
                                false));
            });
        } finally {
            logger.detachAppender(appender);
        }
        assertLoggedIds(
                appender.list,
                membership,
                PrivacyJournalKind.MEMBERSHIP_ENDED,
                Map.of("accountId", 418L, "workspaceId", 357L, "endedBy", "ADMIN"));
        assertLoggedIds(
                appender.list,
                release,
                PrivacyJournalKind.RESEARCH_DATASET_RELEASED,
                Map.of("datasetId", release, "workspaceId", 357L));
        assertLoggedIds(appender.list, erasure, PrivacyJournalKind.PERSON_ERASED, Map.of());
    }

    /** The fact's event carries the highest ID of each sequence that a fact can name, so a recovery can pass them. */
    @Test
    void shouldLogTheHighestIdOfEachJournalSequenceWithTheFact() {
        var id = UUID.randomUUID();
        Map<String, Long> before = new TreeMap<>();
        for (var sequence : JournalIdSequence.values()) {
            before.put(
                    sequence.mark(),
                    Objects.requireNonNull(
                            fixtureRows.queryForObject("SELECT last_value FROM " + sequence.sequence(), Long.class)));
        }
        var appender = new ListAppender<ILoggingEvent>();
        var logger = (Logger) LoggerFactory.getLogger(DatabasePrivacyJournal.class);
        appender.start();
        logger.addAppender(appender);
        try {
            transactions.executeWithoutResult(
                    status -> journal.record(id, PrivacyJournalKind.ACCOUNT_ERASED, Map.of("accountId", 37L)));
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list)
                .filteredOn(event -> event.getKeyValuePairs().stream()
                        .anyMatch(pair -> pair.key.equals("privacy.journal.entry.id") && id.equals(pair.value)))
                .singleElement()
                .satisfies(event -> assertThat(event.getKeyValuePairs())
                        .filteredOn(pair -> pair.key.equals("privacy.journal.id.marks"))
                        .singleElement()
                        .extracting(pair -> pair.value)
                        .asInstanceOf(InstanceOfAssertFactories.map(String.class, Long.class))
                        .containsOnlyKeys(before.keySet())
                        .allSatisfy((table, mark) ->
                                assertThat(mark).isGreaterThanOrEqualTo(Objects.requireNonNull(before.get(table)))));
    }

    private static void assertLoggedIds(
            List<ILoggingEvent> events, UUID id, PrivacyJournalKind kind, Map<String, Object> targets) {
        assertThat(events)
                .filteredOn(event -> event.getKeyValuePairs().stream()
                        .anyMatch(pair -> pair.key.equals("privacy.journal.entry.id") && id.equals(pair.value)))
                .singleElement()
                .satisfies(event -> {
                    // Only these fields: a reference can name a person, and the log would keep it after the erasure.
                    assertThat(event.getKeyValuePairs())
                            .extracting(pair -> pair.key)
                            .containsExactly(
                                    "event.name",
                                    "privacy.journal.kind",
                                    "privacy.journal.organization.id",
                                    "privacy.journal.entry.id",
                                    "privacy.journal.recorded.at",
                                    "privacy.journal.target.ids",
                                    "privacy.journal.id.marks");
                    assertThat(event.getKeyValuePairs())
                            .extracting(pair -> pair.value)
                            .startsWith(
                                    "privacy.journal.recorded",
                                    kind,
                                    OrganizationJobs.requireCurrent().id(),
                                    id,
                                    recordedAt(id),
                                    targets);
                    assertThat(event.getFormattedMessage()).isEqualTo("Recorded a privacy fact");
                });
    }

    private static Instant recordedAt(UUID entryId) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT recorded_at FROM privacy_journal WHERE entry_id = ?", Timestamp.class, entryId))
                .toInstant();
    }

    private void observeBackup(@Nullable Instant oldest, Instant observed) {
        PostgreSQLTestContainer.ownerJdbc()
                .update("""
            INSERT INTO privacy_journal_backup_horizon (id, observed_at, oldest_backup_at) VALUES (1, ?, ?)
            ON CONFLICT (id) DO UPDATE
            SET observed_at = excluded.observed_at, oldest_backup_at = excluded.oldest_backup_at
            """, Timestamp.from(observed), oldest == null ? null : Timestamp.from(oldest));
    }

    private UUID journalFactAt(Instant observed) {
        var entryId = UUID.randomUUID();
        fixtureRows.update("""
            INSERT INTO privacy_journal(entry_id, kind, refs, retention_observed_at)
            VALUES (?, 'ACCOUNT_ERASED', '{"accountId":37}', ?)
            """, entryId, Timestamp.from(observed));
        return entryId;
    }

    private double backupHorizonUnavailable() {
        return meters.get(CoreMetrics.PRIVACY_JOURNAL_BACKUP_HORIZON_UNAVAILABLE)
                .gauge()
                .value();
    }

    private Instant prunedBefore() {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                        "SELECT pruned_before FROM privacy_journal_prune_floor WHERE id = 1", Timestamp.class))
                .toInstant();
    }

    private int count(UUID id) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT count(*) FROM privacy_journal WHERE entry_id = ?", Integer.class, id));
    }
}
