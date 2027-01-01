package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.restore.RestoreHold;
import de.tum.cit.aet.hephaestus.accounts.account.restore.RestoreHolds;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreBarrier;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreBarrierReport;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreChecks;
import de.tum.cit.aet.hephaestus.context.commands.silentmode.SilentModeService;
import de.tum.cit.aet.hephaestus.operations.recovery.RestoredSendsHold;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStop;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestrictedRowRepair;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnBackgroundWork;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.runtime.ServerSchedulingConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

class RestoreHoldsIntegrationTest extends BaseIntegrationTest {
    private static final Instant RESTORE_POINT = Instant.parse("2026-01-01T00:00:00.123456Z");

    @Autowired
    private ApplicationContext server;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private SilentModeService silentMode;

    @Autowired
    private EmergencyStop stop;

    @Autowired
    private RestoreBarrier barrier;

    @Autowired
    private ActionExecutor executor;

    @TempDir
    Path directory;

    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        restoreOriginalBackup();
    }

    private void restoreOriginalBackup() {
        databaseTestUtils.cleanDatabase();
        SilentModeRows.turnOff(fixtureSql);
        admit(first);
    }

    @AfterEach
    void clearRestore() {
        jdbc.update("DELETE FROM agent_action WHERE id IN (?, ?)", first, second);
        jdbc.update("DELETE FROM restore_barrier");
        jdbc.update("DELETE FROM database_restore WHERE id = 1");
        jdbc.update("DELETE FROM emergency_stop WHERE id = 1");
        SilentModeRows.turnOn(fixtureSql);
    }

    @Test
    void shouldKeepTheSameBarrierAndCheckProgressWhenRecoveryRestarts() throws IOException {
        recover();
        var held = heldSince();
        assertPending(first, held);
        var restoredAt = restoredAt();
        assertThat(restorePoint()).isEqualTo(RESTORE_POINT);
        assertThat(raisedForRestorePoint()).isEqualTo(RESTORE_POINT);
        var silent = silentMode.current();
        assertThat(silent.engaged()).isTrue();
        assertThat(silent.reason()).isEqualTo("Database restore");
        assertThat(silent.changedByAccountId()).isNull();
        assertThat(silentModeEvents()).isEqualTo(1);

        assertRestartPreservesProgress(held);
        assertThat(silentMode.current()).isEqualTo(silent);
        assertThat(restoredAt()).isEqualTo(restoredAt);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStopTheWorkAfterEachRestoreUntilAnAdminReleasesIt(boolean stoppedInBackup) throws IOException {
        jdbc.update("""
                INSERT INTO emergency_stop (id, engaged, stopped_at) VALUES (1, ?, '2026-01-01T00:00:00Z')
                ON CONFLICT (id) DO UPDATE SET engaged = EXCLUDED.engaged, stopped_at = EXCLUDED.stopped_at
                """, stoppedInBackup);
        var inBackup = jdbc.queryForObject("SELECT revision FROM emergency_stop WHERE id = 1", UUID.class);

        recover();

        assertThat(stop.isOn()).isTrue();
        assertThat(stop.lastOn()).isAfter(RESTORE_POINT);
        assertThat(jdbc.queryForObject("SELECT revision FROM emergency_stop WHERE id = 1", UUID.class))
                .as("a page from before the restore cannot release the stop")
                .isNotEqualTo(inBackup);
        assertThat(fixtureSql.first().bind().call(silentMode::isSilentModeEngaged))
                .isTrue();

        jdbc.update("UPDATE emergency_stop SET engaged = FALSE WHERE id = 1");
        recover();
        assertThat(stop.isOn())
                .as("the same hold leaves the release of the admin")
                .isFalse();
        assertThat(fixtureSql.first().bind().call(silentMode::isSilentModeEngaged))
                .isTrue();

        liftAfterAbsentCheck();
        recover();
        assertThat(stop.isOn()).as("a new hold").isTrue();
    }

    @Test
    void shouldHoldProviderChangesWhenTheBackupHasNoPublicAddress() throws IOException {
        recover();
        long revision = heldAddressRevision();

        recover();

        assertThat(heldAddressRevision()).isEqualTo(revision);
    }

    private long heldAddressRevision() {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT version FROM connection_public_address
                WHERE id = 1 AND provider_changes_held AND public_address IS NULL
                """, Long.class));
    }

    @Test
    void shouldLeaveTheDecisionToTheStoredAddressWhenTheBackupHasOne() throws IOException {
        jdbc.update("INSERT INTO connection_public_address (id, public_address) VALUES (1, 'https://old.example.org')");

        recover();

        assertThat(jdbc.queryForObject("""
                SELECT public_address FROM connection_public_address WHERE id = 1 AND NOT provider_changes_held
                """, String.class)).isEqualTo("https://old.example.org");
    }

    @Test
    void shouldRollBackAllHoldsIfTheAddressDecisionFails() throws IOException {
        try (var context = recovery(true)) {
            // A bean of the same name takes the place of the one in the parent context.
            var addresses = server.getBean("publicAddressService", RestoreHold.class);
            context.registerBean("publicAddressService", RestoreHold.class, () -> new RestoreHold() {
                @Override
                public Duty duty() {
                    return addresses.duty();
                }

                @Override
                public void holdAfterRestore(Instant restorePoint) {
                    addresses.holdAfterRestore(restorePoint);
                    assertThat(barrier.isUp()).isTrue();
                    throw new IllegalStateException("Address decision failed");
                }
            });
            assertThatThrownBy(context::refresh).hasRootCauseMessage("Address decision failed");
        }

        assertThat(silentMode.isSilentModeEngaged()).isFalse();
        assertThat(barrier.isUp()).isFalse();
        assertThat(jdbc.queryForList("SELECT id FROM connection_public_address WHERE id = 1", Long.class))
                .isEmpty();
    }

    private void assertRestartPreservesProgress(Instant held) throws IOException {
        jdbc.update("UPDATE agent_action SET checks = 2 WHERE id = ?", first);
        var progress = action(first);

        recover();

        assertThat(heldSince()).isEqualTo(held);
        assertThat(action(first)).isEqualTo(progress);
    }

    @UnboundEntryPoint
    @Test
    void shouldRaiseANewBarrierWhenTheSameRecoveryRestartsAfterTheLift() throws IOException {
        recover();
        var held = heldSince();
        var restoredAt = restoredAt();
        liftAfterAbsentCheck();
        SilentModeRows.turnOff(fixtureSql);

        recover();

        assertThat(restoredAt()).isEqualTo(restoredAt);
        assertThat(fixtureSql.first().bind().call(silentMode::isSilentModeEngaged))
                .isTrue();
        assertThat(barrier.isUp()).isTrue();
        assertThat(heldSince()).isAfter(held);
        assertPending(first, heldSince());
    }

    @UnboundEntryPoint
    @Test
    void shouldReplaceAnAdminHoldWhenRecoveryRestarts() throws IOException {
        recover();
        liftAfterAbsentCheck();
        var lifted = fixtureSql
                .first()
                .bind()
                .call(() -> server.getBean(RestoreBarrierReport.class).read(null, 1));
        var admin = server.getBean(RestoreChecks.class)
                .hold(Objects.requireNonNull(lifted.heldSince()), lifted.liftedAt(), raised -> {})
                .orElseThrow();
        assertThat(raisedForRestorePoint()).isNull();
        assertPending(first, admin.heldSince());
        jdbc.update("UPDATE agent_action SET checks = 2 WHERE id = ?", first);

        recover();

        assertThat(raisedForRestorePoint()).isEqualTo(RESTORE_POINT);
        assertThat(heldSince()).isNotEqualTo(admin.heldSince());
        assertPending(first, heldSince());
    }

    @Test
    void shouldCheckAgainWhenTheRestorePointChangesButTheCompletionTimeIsTheSame() throws IOException {
        var previousPoint = RESTORE_POINT.minusNanos(1_000);
        Instant previousHold;
        Instant completed;
        try (var context = recovery(true, previousPoint)) {
            context.refresh();
            previousHold = heldSince();
            completed = Objects.requireNonNull(restoredAt());
            jdbc.update("UPDATE agent_action SET restore_outcome = 'ABSENT', check_after = NULL WHERE id = ?", first);

            // Reproduce the committed journal just before engagement when both clocks gave the same millisecond.
            context.getBean(RecoveryJournal.class).recordReplayed(List.of(), RESTORE_POINT);
            jdbc.update("UPDATE database_restore SET restored_at = ? WHERE id = 1", Timestamp.from(completed));
        }
        assertThat(restorePoint()).isEqualTo(RESTORE_POINT);
        assertThat(restoredAt()).isEqualTo(completed);
        assertThat(barrier.isUp()).isTrue();
        assertThat(raisedForRestorePoint()).isEqualTo(previousPoint);
        assertThat(action(first)).containsEntry("state", "ADMITTED").containsEntry("restore_outcome", "ABSENT");

        recover();

        assertThat(restoredAt()).isEqualTo(completed);
        assertThat(raisedForRestorePoint()).isEqualTo(RESTORE_POINT);
        assertThat(barrier.isUp()).isTrue();
        var held = heldSince();
        assertThat(held).isNotEqualTo(previousHold);
        assertPending(first, held);
        assertRestartPreservesProgress(held);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 3600})
    void shouldReplaceAnActiveBackupBarrierEvenWhenItsClockWasEqualOrAhead(long secondsAhead) throws IOException {
        assertBackupBarrierReplaced(secondsAhead, false);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 3600})
    void shouldReplaceALiftedBackupBarrierEvenWhenItsClockWasEqualOrAhead(long secondsAhead) throws IOException {
        assertBackupBarrierReplaced(secondsAhead, true);
    }

    private void assertBackupBarrierReplaced(long secondsAhead, boolean lifted) throws IOException {
        // The journal committed this recovery point before a restart. Its recorded time stays fixed.
        var restoredAt = Instant.parse("2026-01-02T00:00:00Z");
        var old = restoredAt.plusSeconds(secondsAhead);
        jdbc.update("""
                INSERT INTO database_restore (id, restore_point, restored_at) VALUES (1, ?, ?)
                """, Timestamp.from(RESTORE_POINT), Timestamp.from(restoredAt));
        jdbc.update(
                """
                INSERT INTO restore_barrier (id, held_since, raised_for_restore_point, lifted_at, lift_counts)
                VALUES (1, ?, ?, ?, CAST(? AS jsonb))
                """,
                Timestamp.from(old),
                Timestamp.from(RESTORE_POINT.minusSeconds(1)),
                lifted ? Timestamp.from(old.plusSeconds(1)) : null,
                lifted ? "{}" : null);
        jdbc.update("""
                UPDATE agent_action SET restore_barrier_at = ?, restore_outcome = 'ABSENT', checks = 1 WHERE id = ?
                """, Timestamp.from(old), first);
        admit(second);

        recover();

        assertThat(restoredAt()).isEqualTo(restoredAt);
        assertThat(barrier.isUp()).isTrue();
        var held = heldSince();
        assertThat(held).isNotEqualTo(old);
        assertThat(raisedForRestorePoint()).isEqualTo(RESTORE_POINT);
        assertPending(first, held);
        assertPending(second, held);
        assertRestartPreservesProgress(held);
        assertPending(second, held);
    }

    @Test
    void shouldMarkTheSameActionAgainWhenTheOriginalBackupIsRestoredTwice() throws IOException {
        recover();
        var firstHold = heldSince();
        assertPending(first, firstHold);

        restoreOriginalBackup();
        assertThat(restoredAt()).isNull();
        assertThat(action(first)).containsEntry("restore_barrier_at", null);
        recover();

        var secondHold = heldSince();
        assertThat(secondHold).isAfter(firstHold);
        assertPending(first, secondHold);
    }

    @Test
    void shouldMarkEveryLiveActionAgainWhenTheBackupHeldAnOlderBarrier() throws IOException {
        admit(second);
        jdbc.update("INSERT INTO restore_barrier (id, held_since) VALUES (1, now() - interval '1 day')");
        jdbc.update("""
                UPDATE agent_action SET restore_barrier_at = (SELECT held_since FROM restore_barrier WHERE id = 1),
                    restore_outcome = 'ABSENT', checks = 1 WHERE id IN (?, ?)
                """, first, second);
        jdbc.update("""
                UPDATE silent_mode SET engaged = TRUE, reason = 'Maintenance', changed_at = now() - interval '1 day'
                """);
        var inBackup = silentMode.current();
        var older = heldSince();

        recover();

        var held = heldSince();
        assertThat(held).isNotEqualTo(older);
        assertThat(raisedForRestorePoint()).isEqualTo(RESTORE_POINT);
        // A page from before the restore names the revision of the backup, or a later one that the restore undid.
        assertThat(silentMode.current().revision()).isNotEqualTo(inBackup.revision());
        assertThat(silentMode.current())
                .usingRecursiveComparison()
                .ignoringFields("revision")
                .isEqualTo(inBackup);
        assertThat(silentModeEvents()).isZero();
        assertPending(first, held);
        assertPending(second, held);
    }

    @Test
    void shouldRollBackAllMarksAndSilentModeAndRetryTheCommittedReplayWhenTheHoldFails() throws IOException {
        jdbc.update("INSERT INTO restore_barrier (id, held_since) VALUES (1, now() - interval '1 day')");
        admit(second);
        var original = heldSince();
        var firstBefore = action(first);
        var secondBefore = action(second);
        RestoreBarrier failing = mock();
        when(failing.raiseForRestore(RESTORE_POINT)).thenAnswer(invocation -> {
            assertThat(barrier.raiseForRestore(RESTORE_POINT)).isPresent();
            var held = heldSince();
            assertThat(held).isAfter(original);
            assertPending(first, held);
            assertPending(second, held);
            assertThat(silentMode.isSilentModeEngaged()).isTrue();
            throw new IllegalStateException("Hold failed");
        });
        try (var context = recovery(true)) {
            context.registerBean(RestoreBarrier.class, () -> failing, definition -> definition.setPrimary(true));
            assertThatThrownBy(context::refresh).hasRootCauseMessage("Hold failed");
        }

        var replay = Objects.requireNonNull(restoredAt());
        assertThat(silentMode.isSilentModeEngaged()).isFalse();
        assertThat(stop.isOn()).isFalse();
        assertThat(heldSince()).isEqualTo(original);
        assertThat(raisedForRestorePoint()).isNull();
        assertThat(action(first)).isEqualTo(firstBefore);
        assertThat(action(second)).isEqualTo(secondBefore);

        recover();

        assertThat(restoredAt()).isEqualTo(replay);
        assertThat(raisedForRestorePoint()).isEqualTo(RESTORE_POINT);
        assertThat(silentMode.isSilentModeEngaged()).isTrue();
        var held = heldSince();
        assertThat(held).isAfter(original);
        assertPending(first, held);
        assertPending(second, held);
    }

    @Test
    void shouldStoreSilentModeOnWhenTheBackupHasNoRow() throws IOException {
        SilentModeRows.remove(fixtureSql);

        recover();

        assertThat(silentMode.current().engaged()).isTrue();
        assertThat(silentMode.current().revision()).isNotNull();
        assertThat(silentModeEvents()).isZero();
    }

    /** An admin turned silent mode off while the hold of this recovery stays. */
    @Test
    void shouldTurnSilentModeOnAgainWhenTheHoldStays() throws IOException {
        recover();
        var held = heldSince();
        SilentModeRows.turnOff(fixtureSql);

        recover();

        assertThat(heldSince()).isEqualTo(held);
        assertThat(silentMode.current().engaged()).isTrue();
        assertThat(silentMode.current().reason()).isEqualTo("Database restore");
    }

    @Test
    void shouldStopBeforeEngagementWhenAReplayRepairFails() throws IOException {
        var repairRan = new AtomicBoolean();
        try (var context = recovery(true)) {
            context.registerBean(RestrictedRowRepair.class, () -> () -> {
                repairRan.set(true);
                throw new IllegalStateException("Repair failed");
            });
            var failure = catchThrowable(context::refresh);
            assertThat(repairRan).isTrue();
            assertThat(failure).hasStackTraceContaining("Erasure recovery is incomplete (ERASURE_INCOMPLETE)");
        }
        assertThat(restoredAt()).isNull();
        assertThat(silentMode.isSilentModeEngaged()).isFalse();
        assertThat(barrier.isUp()).isFalse();
        assertThat(action(first)).containsEntry("restore_barrier_at", null);
    }

    @Test
    void shouldEngageNeitherHoldWhenManifestValidationFails() throws IOException {
        try (var context = recovery(false)) {
            assertThatThrownBy(context::refresh).hasStackTraceContaining("Erasure recovery is incomplete");
        }

        assertThat(jdbc.queryForList("SELECT held_since FROM restore_barrier WHERE id = 1", Timestamp.class))
                .isEmpty();
        assertThat(restoredAt()).isNull();
        assertThat(silentMode.isSilentModeEngaged()).isFalse();
        assertThat(barrier.isUp()).isFalse();
        assertThat(action(first)).containsEntry("restore_barrier_at", null).containsEntry("restore_outcome", null);
    }

    @UnboundEntryPoint
    @Test
    void shouldHoldTheFirstClaimWhenTheContextRefreshes() throws IOException {
        // This delete repeats safely, so only the instance hold can prevent its claim.
        var owner = fixtureSql.first().bind();
        var workspace = owner.call(() ->
                server.getBean(WorkspaceRepository.class).save(WorkspaceTestFixtures.activeWorkspace("claim-order")));
        jdbc.update("""
                INSERT INTO agent_action (id, workspace_id, kind, lane_key, idempotency_key, delivery_key, state, payload,
                    max_attempts, next_attempt_at, created_at, updated_at, wanted, seen)
                VALUES (?, ?, 'SLACK_REMOVE', ?, ?, ?, 'ADMITTED', jsonb_build_object('erased', ''),
                    3, now(), now(), now(), 'GONE', 'NOTHING')
                """, second, workspace.getId(), "lane:" + second, "slack_reply:" + second, "delivery:" + second);
        var tried = new AtomicBoolean();
        try (var context = recovery(true)) {
            // Spring activates scheduled methods on refresh. Try a claim at that boundary, without the initial delay.
            context.addApplicationListener(event -> {
                if (event instanceof ContextRefreshedEvent) {
                    assertThat(barrier.isUp()).isTrue();
                    executor.runDue();
                    assertThat(owner.call(() -> executor.runNow(first))).isEmpty();
                    assertThat(owner.call(() -> executor.runNow(second))).isEmpty();
                    tried.set(true);
                }
            });
            context.refresh();
            assertThat(context.getBeansOfType(ServerSchedulingConfig.class)).isEmpty();
            assertThat(tried).isTrue();
        }

        assertThat(barrier.isUp()).isTrue();
        assertThat(action(first))
                .containsEntry("state", "ADMITTED")
                .containsEntry("restore_outcome", "PENDING")
                .containsEntry("attempts", 0);
        assertThat(action(second))
                .containsEntry("state", "ADMITTED")
                .containsEntry("restore_outcome", "REPEATS")
                .containsEntry("attempts", 0);

        liftAfterAbsentCheck();

        assertThat(owner.call(() -> executor.runNow(second))).isPresent();
        assertThat(action(second)).containsEntry("attempts", 1);
    }

    private long silentModeEvents() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM auth_event WHERE event_type = 'SILENT_MODE_CHANGED'", Long.class));
    }

    private void liftAfterAbsentCheck() {
        jdbc.update("UPDATE agent_action SET restore_outcome = 'ABSENT', check_after = NULL WHERE id = ?", first);
        server.getBean(RestoreChecks.class).runDue();
        assertThat(ActionTestSupport.confirmBarrier(server)).isTrue();
        assertThat(barrier.isUp()).isFalse();
    }

    private void assertPending(UUID id, Instant held) {
        assertThat(action(id))
                .containsEntry("restore_barrier_at", Timestamp.from(held))
                .containsEntry("restore_outcome", "PENDING")
                .containsEntry("checks", 0);
    }

    private void recover() throws IOException {
        try (var context = recovery(true)) {
            context.refresh();
        }
    }

    /** Start just the recovery profile's beans against the same database on each boot. */
    private AnnotationConfigApplicationContext recovery(boolean noLaterFacts) throws IOException {
        return recovery(noLaterFacts, RESTORE_POINT);
    }

    private AnnotationConfigApplicationContext recovery(boolean noLaterFacts, Instant restorePoint) throws IOException {
        var manifest = Files.writeString(directory.resolve("manifest.json"), """
                {"version":1,"restorePoint":"%s","noLaterFacts":%s,"facts":[]}
                """.formatted(restorePoint, noLaterFacts));
        var context = new AnnotationConfigApplicationContext();
        context.setParent(server);
        var environment = new MockEnvironment()
                .withProperty(RuntimeRole.SERVER_PROPERTY, "true")
                .withProperty(ConditionalOnBackgroundWork.PROPERTY, "false");
        environment.setActiveProfiles("erasure-recovery");
        context.setEnvironment(environment);
        context.registerBean(
                PersonDataRecoveryProperties.class,
                () -> new PersonDataRecoveryProperties(manifest.toString()),
                definition -> definition.setPrimary(true));
        context.register(
                RestoreHolds.class,
                RestoredSendsHold.class,
                PersonDataRecovery.class,
                RecoveryJournal.class,
                RecoveryPeople.class,
                RecoveryResearchSteps.class,
                RecoverySteps.class,
                RecoveryWorkspaceSteps.class,
                RestoredOwnerContent.class,
                RestoredPersonErasures.class,
                ServerSchedulingConfig.class);
        return context;
    }

    private void admit(UUID id) {
        jdbc.update("""
                INSERT INTO agent_action (id, kind, lane_key, idempotency_key, delivery_key, state, payload,
                    max_attempts, next_attempt_at, created_at, updated_at, wanted, seen)
                VALUES (?, 'FILE_ISSUE', ?, ?, ?, 'ADMITTED', '{"wish": "FILE"}'::jsonb, 3,
                    '2025-12-31T23:59:00Z', '2025-12-31T23:59:00Z', '2025-12-31T23:59:00Z', 'PRESENT', 'NOTHING')
                """, id, "lane:" + id, "key:" + id, "delivery:" + id);
    }

    private @Nullable Instant restoredAt() {
        return time("restored_at");
    }

    private @Nullable Instant restorePoint() {
        return time("restore_point");
    }

    private @Nullable Instant time(String column) {
        return jdbc
                .query(
                        "SELECT " + column + " FROM database_restore",
                        (row, index) -> row.getTimestamp(1).toInstant())
                .stream()
                .findFirst()
                .orElse(null);
    }

    private @Nullable Instant raisedForRestorePoint() {
        var raisedFor = jdbc.queryForObject(
                "SELECT raised_for_restore_point FROM restore_barrier WHERE id = 1", Timestamp.class);
        return raisedFor == null ? null : raisedFor.toInstant();
    }

    private Instant heldSince() {
        return Objects.requireNonNull(
                        jdbc.queryForObject("SELECT held_since FROM restore_barrier WHERE id = 1", Timestamp.class))
                .toInstant();
    }

    private Map<String, @Nullable Object> action(UUID id) {
        return jdbc.queryForMap("""
                SELECT state, attempts, restore_barrier_at, restore_outcome, checks, check_after
                FROM agent_action WHERE id = ?
                """, id);
    }
}
