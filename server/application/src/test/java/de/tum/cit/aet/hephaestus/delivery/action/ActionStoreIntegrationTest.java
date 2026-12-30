package de.tum.cit.aet.hephaestus.delivery.action;

import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackSendAdapter;

import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailAdapter;

import de.tum.cit.aet.hephaestus.delivery.action.thread.ThreadMessageAdapter;

import static de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport.fixtureOperation;
import static de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport.fixtureScope;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.delivery.adapter.ActionPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * The outbox lifecycle against PostgreSQL: claims, lanes, fencing, the reaper and the trigger that refuses what
 * {@link ActionState} does not allow. Every test makes its own lane and keys, so rows of other tests never match.
 */
class ActionStoreIntegrationTest extends BaseIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final Duration MARGIN = Duration.ofSeconds(60);
    private static final long LOST_LEASE_WORKSPACE = 997_960L;

    @Autowired
    private ActionStore store;

    @Autowired
    private AgentActions actions;

    @Autowired
    private ActionRevisions revisions;

    @Autowired
    private ActionPersonDataCatalog erasure;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private MeetingTransactions meetings;

    private ActionExecutor executor() {
        return new ActionExecutor(
                store,
                context.getBean(ObjectMapper.class),
                context.getBean(Workspaces.class),
                context.getBean(ActionKinds.class),
                new SimpleMeterRegistry());
    }

    @Test
    void shouldKeepOneActionPerIdempotencyKey() {
        String key = "test:" + UUID.randomUUID();

        UUID first = actions.enqueue(request(key, key, null, 3));
        UUID second = actions.enqueue(request(key, key, null, 3));

        assertThat(second).isEqualTo(first);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action WHERE idempotency_key = ?", Long.class, key))
                .isEqualTo(1);
        assertThat(store.claim(first, LEASE, ActionTestSupport.untyped()))
                .hasValueSatisfying(claim ->
                        assertThat(claim.deliveryKey()).isEqualTo(DeliveryKeys.fromIdempotencyKey("email", null, key)));
    }

    @Test
    void shouldRunALaneOneActionAtATimeInEnqueueOrder() {
        String lane = "test-lane:" + UUID.randomUUID();
        UUID create = actions.enqueue(request(lane, lane + ":create", null, 3));
        UUID edit = actions.enqueue(request(lane, lane + ":edit", null, 3));

        var first = claimOwn(List.of(create, edit));
        assertThat(first).extracting(ActionStore.Claim::id).containsExactly(create);
        assertThat(claimOwn(List.of(create, edit)))
                .as("the edit waits for the create")
                .isEmpty();

        assertThat(store.settle(first.getFirst(), new ActionResult.Done("ref"), ActionStoreIntegrationTest::ignore))
                .isPresent();

        assertThat(claimOwn(List.of(create, edit)))
                .extracting(ActionStore.Claim::id)
                .containsExactly(edit);
    }

    @Test
    void shouldTakeNoActionWhileAMigrationRunsAndTakeItOnceTheMigrationEnds() throws Exception {
        String lane = "barrier:" + UUID.randomUUID();
        UUID queued = actions.enqueue(request(lane, lane + ":queued", null, 3));
        String started = "barrier-now:" + UUID.randomUUID();

        try (var _ = RunningMigration.start(dataSource)) {
            assertThat(store.claim(1000, LEASE, admission())).isEmpty();
            assertThat(store.claim(queued, LEASE, admission())).isEmpty();
            assertThatThrownBy(() -> store.start(request(started, started, null, 1), LEASE))
                    .isInstanceOf(MaintenanceInProgressException.class);
            assertThatThrownBy(() -> executor().runNow(request(started, started, null, 1)))
                    .as("a caller that waits for the result hears that Hephaestus is updating")
                    .isInstanceOf(MaintenanceInProgressException.class);
        }

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE idempotency_key = ?", Long.class, started))
                .isZero();
        assertThat(store.claim(queued, LEASE, admission()))
                .map(ActionStore.Claim::id)
                .contains(queued);
    }

    /**
     * A migration that waits for work in flight already refuses new starts. The refusal is the barrier's own
     * exception, never an empty answer that a caller would read as an idempotency conflict.
     */
    @Test
    void shouldRefuseAnImmediateActionWhileAMigrationWaitsForWorkInFlight() throws Exception {
        String key = "barrier-queued:" + UUID.randomUUID();
        String lock = "(hashtext('hephaestus'), hashtext('database-migration'))";
        try (Connection inFlight = dataSource.getConnection();
                var statement = inFlight.createStatement()) {
            inFlight.setAutoCommit(true);
            statement.execute("SELECT pg_advisory_lock_shared" + lock);
            var migration = CompletableFuture.runAsync(() -> {
                try (var _ = RunningMigration.start(dataSource)) {
                    // The migration got its turn.
                } catch (SQLException e) {
                    throw new IllegalStateException(e);
                }
            });
            await().atMost(Duration.ofSeconds(20))
                    .until(() -> Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT EXISTS (SELECT 1 FROM pg_locks WHERE locktype = 'advisory' AND NOT granted"
                                    + " AND mode = 'ExclusiveLock' AND objsubid = 2 AND database ="
                                    + " (SELECT oid FROM pg_database WHERE datname = current_database())"
                                    + " AND objid = hashtext('database-migration')::oid)",
                            Boolean.class)));

            assertThatThrownBy(() -> store.start(request(key, key, null, 1), LEASE))
                    .isInstanceOf(MaintenanceInProgressException.class);

            statement.execute("SELECT pg_advisory_unlock_shared" + lock);
            migration.get(20, TimeUnit.SECONDS);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action WHERE idempotency_key = ?", Long.class, key))
                .isZero();
    }

    @Test
    void shouldRefuseANewActionLeaseOfAnyStatementShapeWhileAMigrationRuns() throws Exception {
        String lane = "barrier-shape:" + UUID.randomUUID();
        UUID id = actions.enqueue(request(lane, lane + ":queued", null, 3));

        try (var _ = RunningMigration.start(dataSource)) {
            assertThatThrownBy(() -> jdbc.update(
                            "UPDATE agent_action c SET state = 'EXECUTING', lease_epoch = (c.lease_epoch + 1),"
                                    + " attempts = c.attempts + 1,"
                                    + " leased_until = clock_timestamp() + interval '1 minute' WHERE c.id = ?",
                            id))
                    .hasMessageContaining("takes no new lease");
            assertThatThrownBy(() -> jdbc.update("""
                            INSERT INTO agent_action (id, kind, lane_key, idempotency_key, delivery_key, state, payload, max_attempts,
                              next_attempt_at, created_at, updated_at, lease_epoch, attempts, leased_until, wanted, seen)
                            VALUES (?, 'EMAIL', ?, ?, 'v0:' || gen_random_uuid(), 'EXECUTING', '{}', 3, now(), now(), now(), 1, 1,
                              now() + interval '1 minute', 'PRESENT', 'NOTHING')
                            """, UUID.randomUUID(), lane + ":other", lane + ":inserted"))
                    .hasMessageContaining("takes no new lease");
        }
        assertThat(row(id).get("state")).isEqualTo("ADMITTED");
    }

    @Test
    void shouldLetAnActionClaimedBeforeAMigrationWriteAndSettleWhileTheMigrationRuns() throws Exception {
        UUID id = actions.enqueue(request("lane:" + UUID.randomUUID(), "key:" + UUID.randomUUID(), null, 3));
        var claim = claimOwn(List.of(id)).getFirst();

        try (var _ = RunningMigration.start(dataSource)) {
            assertThat(store.beginWrite(claim, MARGIN, () -> true, () -> true)).isTrue();
            assertThat(store.settle(claim, new ActionResult.Done("in-flight"), ActionStoreIntegrationTest::ignore))
                    .isPresent();
        }
    }

    @Test
    void shouldRefuseWriteWhenTheLeaseLosesItsMarginDuringSourceAdmission() {
        UUID id = actions.enqueue(request("lane:" + UUID.randomUUID(), "key:" + UUID.randomUUID(), null, 3));
        var claim = claimOwn(List.of(id)).getFirst();

        assertThat(store.beginWrite(
                        claim,
                        MARGIN,
                        () -> {
                            jdbc.update("UPDATE agent_action SET leased_until = clock_timestamp() WHERE id = ?", id);
                            return true;
                        },
                        () -> true))
                .isFalse();
        assertThat(row(id)).containsEntry("write_started_at", null);
    }

    @Test
    void shouldCheckTheSourceAndTheProofBeforeItLocksTheActionAndWritesTheMarker() {
        String key = "proof:" + UUID.randomUUID();
        UUID id = actions.enqueue(request(key, key, null, 3));
        var claim = claimOwn(List.of(id)).getFirst();
        var checks = new ArrayList<String>();

        assertThat(store.beginWrite(claim, MARGIN, () -> checks.add("source"), () -> {
                    checks.add("proof");
                    assertThat(row(id)).containsEntry("write_started_at", null);
                    assertThatCode(() -> {
                                try (var connection = dataSource.getConnection();
                                        var statement = connection.prepareStatement(
                                                "SELECT id FROM agent_action WHERE id = ? FOR UPDATE NOWAIT")) {
                                    statement.setObject(1, id);
                                    statement.executeQuery();
                                }
                            })
                            .as("the domain rows are locked first, so the action is still free")
                            .doesNotThrowAnyException();
                    return false;
                }))
                .isFalse();
        assertThat(checks).containsExactly("source", "proof");
        assertThat(row(id)).containsEntry("write_started_at", null);

        assertThat(store.beginWrite(claim, MARGIN, () -> true, () -> true)).isTrue();
        Object admittedAt = row(id).get("write_started_at");
        assertThat(admittedAt).isNotNull();
        assertThat(store.beginWrite(claim, MARGIN, () -> true, () -> false)).isFalse();
        assertThat(row(id)).containsEntry("write_started_at", admittedAt);
    }

    @Test
    void shouldSkipAdditionalProofWhenTheSourceWasWithdrawn() {
        String key = "proof:" + UUID.randomUUID();
        UUID id = actions.enqueue(request(key, key, null, 3));
        var claim = claimOwn(List.of(id)).getFirst();

        assertThatThrownBy(() -> store.beginWrite(claim, MARGIN, () -> false, () -> {
                    throw new AssertionError("Additional proof ran after source withdrawal");
                }))
                .isInstanceOf(ActionStore.SourceWithdrawn.class);
        assertThat(row(id)).containsEntry("write_started_at", null);
    }

    @Test
    void shouldRefuseWriteWhenTheLeaseLosesItsMarginDuringAdditionalProof() {
        String key = "proof:" + UUID.randomUUID();
        UUID id = actions.enqueue(request(key, key, null, 3));
        var claim = claimOwn(List.of(id)).getFirst();

        assertThat(store.beginWrite(claim, MARGIN, () -> true, () -> {
                    jdbc.update("UPDATE agent_action SET leased_until = clock_timestamp() WHERE id = ?", id);
                    return true;
                }))
                .isFalse();
        assertThat(row(id)).containsEntry("write_started_at", null);
    }

    @Test
    void shouldRefuseEveryWriteOfAnAttemptWhoseLeaseWasTakenAgain() {
        UUID id = actions.enqueue(request("lane:" + UUID.randomUUID(), "key:" + UUID.randomUUID(), null, 3));
        var stale = claimOwn(List.of(id)).getFirst();
        expireLease(id);

        var current = claimOwn(List.of(id)).getFirst();
        UUID domain = actions.enqueue(request("lane:" + UUID.randomUUID(), "key:" + UUID.randomUUID(), null, 3));
        var due = Objects.requireNonNull(row(domain).get("next_attempt_at"));
        BooleanSupplier proof =
                () -> jdbc.update("UPDATE agent_action SET next_attempt_at = 'epoch' WHERE id = ?", domain) == 1;

        assertThat(current.epoch()).isEqualTo(stale.epoch() + 1);
        assertThat(store.beginWrite(stale, MARGIN, () -> true, proof)).isFalse();
        assertThat(row(domain))
                .as("what the proof of a lost lease stored is taken back")
                .containsEntry("next_attempt_at", due);
        assertThat(store.settle(stale, new ActionResult.Done("stale"), ActionStoreIntegrationTest::ignore))
                .isEmpty();
        assertThat(store.beginWrite(current, MARGIN, () -> true, proof)).isTrue();
        assertThat(row(domain).get("next_attempt_at")).isNotEqualTo(due);
        assertThat(store.settle(current, new ActionResult.Done("current"), ActionStoreIntegrationTest::ignore))
                .as("the settled action names itself, so its events can")
                .get()
                .satisfies(settled -> {
                    assertThat(settled.id()).isEqualTo(id);
                    assertThat(settled.state()).isEqualTo(ActionState.DONE);
                    assertThat(settled.reason()).isEqualTo(ActionStopReason.COMPLETED);
                });
        assertThat(row(id))
                .containsEntry("readback_ref", "current")
                .containsEntry("stop_reason", "COMPLETED")
                .containsEntry("payload", null);
    }

    @Test
    void shouldNeverTakeAnEmailAgainAfterItsWriteStarted() {
        UUID id = actions.enqueue(request("lane:" + UUID.randomUUID(), "key:" + UUID.randomUUID(), null, 3));
        var claim = claimOwn(List.of(id)).getFirst();
        assertThat(store.beginWrite(claim, MARGIN, () -> true, () -> true)).isTrue();
        expireLease(id);

        assertThat(claimOwn(List.of(id))).isEmpty();
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE agent_action SET lease_epoch = lease_epoch + 1, attempts = attempts + 1 WHERE id = ?",
                        id))
                .hasMessageContaining("never taken again");

        endStale(ActionStoreIntegrationTest::ignore);

        assertThat(row(id))
                .containsEntry("state", "UNCERTAIN")
                .containsEntry("stop_reason", "LEASE_LOST_AFTER_WRITE")
                .containsEntry("payload", null);
        assertThat(store.settle(claim, new ActionResult.Done("late"), ActionStoreIntegrationTest::ignore))
                .as("a result that arrives after the reaper ended the action changes nothing")
                .isEmpty();
    }

    /** The database states each kind's rules again; this keeps them equal to {@link ActionKind}. */
    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport#kinds")
    void shouldEnforceInDatabaseWhatEachKindDeclares(ActionKind kind) {
        String key = "kind:" + UUID.randomUUID();
        UUID id = UUID.randomUUID();
        // Without a workspace: only an instance-level kind may exist so.
        boolean inserted;
        try {
            inserted = jdbc.update("""
                INSERT INTO agent_action (id, kind, operation, lane_key, idempotency_key, delivery_key, state, payload, max_attempts, attempts,
                  lease_epoch, leased_until, write_started_at, next_attempt_at, created_at, updated_at, wanted, seen)
                VALUES (?, ?, ?, ?, ?, 'v0:' || gen_random_uuid(), 'EXECUTING', '{}', 3, 1, 1, now() - interval '1 second', now(), now(), now(), now(), 'PRESENT', 'UNKNOWN')
                """, id, kind.name(), operationName(kind), key, key) == 1;
        } catch (DataAccessException refused) {
            assertThat(sqlState(refused)).isEqualTo("23514");
            inserted = false;
        }
        assertThat(inserted).as("%s without a workspace", kind).isEqualTo(kind.instanceLevel());
        if (!inserted) return;
        boolean reclaimed;
        try {
            reclaimed = jdbc.update(
                            "UPDATE agent_action SET lease_epoch = lease_epoch + 1, attempts = attempts + 1"
                                    + " WHERE id = ?",
                            id)
                    == 1;
        } catch (DataAccessException refused) {
            assertThat(sqlState(refused)).isEqualTo("55000");
            reclaimed = false;
        }
        assertThat(reclaimed).as("%s reclaimed after its write started", kind).isEqualTo(!kind.atMostOnce());
        jdbc.update("DELETE FROM agent_action WHERE id = ?", id);
    }

    @Test
    void shouldNeverRunTwoActionsOfALaneAtOnce() {
        String lane = "late-lane:" + UUID.randomUUID();
        UUID later = actions.enqueue(request(lane, lane + ":later", null, 3));
        claimOwn(List.of(later));
        // An earlier id that commits after a later one was claimed, as from another process.
        UUID earlier = new UUID(later.getMostSignificantBits() - 1, later.getLeastSignificantBits());
        jdbc.update("""
                INSERT INTO agent_action (id, kind, lane_key, idempotency_key, delivery_key, state, payload, max_attempts,
                  next_attempt_at, created_at, updated_at, wanted, seen)
                VALUES (?, 'EMAIL', ?, ?, 'v0:' || gen_random_uuid(), 'ADMITTED', '{}', 3, now(), now(), now(), 'PRESENT', 'NOTHING')
                """, earlier, lane, lane + ":earlier");

        assertThat(claimOwn(List.of(earlier))).as("the lane is busy").isEmpty();
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE agent_action SET state = 'EXECUTING', lease_epoch = 1, attempts = 1,"
                                + " leased_until = now() + interval '1 minute' WHERE id = ?",
                        earlier))
                .as("a second claim in the lane")
                .satisfies(refused ->
                        assertThat(sqlState((DataAccessException) refused)).isEqualTo("23505"));

        // The holder crashed before any write: its lease expires, and it is taken again before the earlier one.
        expireLease(later);
        var reclaimed = claimOwn(List.of(later, earlier));
        assertThat(reclaimed).extracting(ActionStore.Claim::id).containsExactly(later);

        store.settle(reclaimed.getFirst(), new ActionResult.Done(null), ActionStoreIntegrationTest::ignore);
        assertThat(claimOwn(List.of(earlier))).extracting(ActionStore.Claim::id).containsExactly(earlier);
    }

    @Test
    void shouldTakeAnEmailAgainWhenItsLeaseExpiredBeforeAnyWrite() {
        UUID id = actions.enqueue(request("lane:" + UUID.randomUUID(), "key:" + UUID.randomUUID(), null, 3));
        claimOwn(List.of(id));
        expireLease(id);

        assertThat(claimOwn(List.of(id)))
                .singleElement()
                .satisfies(claim -> assertThat(claim.attempts()).isEqualTo(2));
    }

    @Test
    void shouldRetryOnlyUntilTheLastAttemptAndClearTheFenceOfAProvenRetry() {
        UUID id = actions.enqueue(request("lane:" + UUID.randomUUID(), "key:" + UUID.randomUUID(), null, 2));
        var first = claimOwn(List.of(id)).getFirst();
        assertThat(store.beginWrite(first, MARGIN, () -> true, () -> true)).isTrue();

        store.settle(first, new ActionResult.Retry(Duration.ZERO), ActionStoreIntegrationTest::ignore);
        assertThat(row(id)).containsEntry("state", "ADMITTED").containsEntry("write_started_at", null);

        var second = claimOwn(List.of(id)).getFirst();
        store.settle(second, new ActionResult.Retry(Duration.ZERO), ActionStoreIntegrationTest::ignore);
        assertThat(row(id))
                .containsEntry("state", "FAILED")
                .containsEntry("stop_reason", "ATTEMPTS_EXHAUSTED")
                .containsEntry("payload", null);
    }

    @Test
    void shouldNotSpendAnAttemptOnADeferral() {
        UUID id = actions.enqueue(request("lane:" + UUID.randomUUID(), "key:" + UUID.randomUUID(), null, 1));
        var claim = claimOwn(List.of(id)).getFirst();

        store.settle(claim, new ActionResult.Defer(Duration.ZERO), ActionStoreIntegrationTest::ignore);

        assertThat(row(id)).containsEntry("state", "ADMITTED").containsEntry("attempts", 0);
    }

    /** The provider can pause the tool for days, and the action must still be there afterwards. */
    @Test
    void shouldMoveTheExpiryByTheWaitOnlyWhileTheProviderPausesTheTool() {
        var expires = Instant.now().plus(Duration.ofMinutes(30)).truncatedTo(ChronoUnit.MILLIS);
        var claim = startedBy(expires);

        store.settle(claim, new ActionResult.Defer(Duration.ZERO), ActionStoreIntegrationTest::ignore);
        assertThat(row(claim.id())).containsEntry("expires_at", Timestamp.from(expires));

        var next = claimOwn(List.of(claim.id())).getFirst();
        store.settle(next, new ActionResult.ToolPaused(Duration.ofMinutes(5)), ActionStoreIntegrationTest::ignore);
        assertThat(row(claim.id()))
                .containsEntry("state", "ADMITTED")
                .containsEntry("attempts", 0)
                .containsEntry("expires_at", Timestamp.from(expires.plus(Duration.ofMinutes(5))));
    }

    @Test
    void shouldEndAnActionThatExpiredDuringTheAttemptThatFoundTheToolPaused() {
        var claim = startedBy(Instant.now().plusSeconds(3600));
        jdbc.update(
                "UPDATE agent_action SET expires_at = clock_timestamp() - interval '1 second' WHERE id = ?",
                claim.id());

        store.settle(claim, new ActionResult.ToolPaused(Duration.ofMinutes(5)), ActionStoreIntegrationTest::ignore);

        assertThat(endStale(ActionStoreIntegrationTest::ignore))
                .filteredOn(settled -> settled.id().equals(claim.id()))
                .extracting(ActionStore.Settled::reason)
                .containsExactly(ActionStopReason.EXPIRED);
    }

    @Test
    void shouldReadTheLastAttemptWithoutWhatWasWithheldOrHeldByARestore() {
        settledEmail(new ActionResult.Done("ref"));
        assertThat(actions.lastAttempt(EmailAdapter.KIND))
                .map(LastAttempt::state)
                .contains(ActionState.DONE);

        settledEmail(new ActionResult.Cancelled(ActionStopReason.EXPIRED));
        settledEmail(new ActionResult.Cancelled(ActionStopReason.SILENCED));
        UUID stopped = settledEmail(new ActionResult.Retry(Duration.ofHours(1)));
        holdForRestore(stopped);
        assertThat(context.getBean(RestoreCheckStore.class).suppress(stopped, ActionStoreIntegrationTest::ignore))
                .isPresent();
        assertThat(row(stopped)).containsEntry("stop_reason", "RESTORE_UNPROVEN");
        assertThat(actions.lastAttempt(EmailAdapter.KIND))
                .as("none of these reached the provider")
                .map(LastAttempt::state)
                .contains(ActionState.DONE);

        UUID waiting = settledEmail(new ActionResult.Retry(Duration.ofHours(1)));
        var failed = actions.lastAttempt(EmailAdapter.KIND).orElseThrow();
        assertThat(failed.state()).isEqualTo(ActionState.ADMITTED);
        assertThat(failed.waitingForRetry()).isPositive();
        try {
            holdForRestore(waiting);
            var held = actions.lastAttempt(EmailAdapter.KIND).orElseThrow();
            assertThat(held.state()).isEqualTo(ActionState.DONE);
            assertThat(held.waitingForRetry()).isEqualTo(failed.waitingForRetry() - 1);
        } finally {
            // The barrier lift counts every pending row, so no test leaves one.
            jdbc.update("DELETE FROM agent_action WHERE id = ?", waiting);
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = ActionStopReason.class,
            names = {"EXPIRED", "SILENCED", "WITHDRAWN", "RECIPIENT_UNAVAILABLE", "NOT_CONFIGURED"})
    void shouldKeepTheFailureOfAnEmailThatIsWithheldAfterIt(ActionStopReason reason) {
        settledEmail(new ActionResult.Done("ref"));
        UUID failed = settledEmail(new ActionResult.Retry(Duration.ZERO));
        var again = claimOwn(List.of(failed)).getFirst();
        store.settle(again, new ActionResult.Cancelled(reason), ActionStoreIntegrationTest::ignore);

        assertThat(actions.lastAttempt(EmailAdapter.KIND))
                .map(LastAttempt::state)
                .contains(ActionState.CANCELLED);
    }

    private void holdForRestore(UUID id) {
        jdbc.update("""
                UPDATE agent_action SET restore_outcome = 'PENDING', restore_barrier_at = now(),
                  check_after = now() + interval '1 hour' WHERE id = ?
                """, id);
    }

    private UUID settledEmail(ActionResult result) {
        UUID id = actions.enqueue(request("lane:" + UUID.randomUUID(), "key:" + UUID.randomUUID(), null, 3));
        var claim = claimOwn(List.of(id)).getFirst();
        store.settle(claim, result, ActionStoreIntegrationTest::ignore);
        return id;
    }

    /** The first write starts before the action's expiry or never, even when the attempt was claimed in time. */
    @Test
    void shouldRefuseTheWriteFenceOfAnExpiredUnstartedAction() {
        var claim = startedBy(Instant.now().minusSeconds(1));

        assertThat(store.beginWrite(claim, MARGIN, () -> true, () -> true)).isFalse();
        assertThat(row(claim.id())).containsEntry("write_started_at", null);
    }

    /**
     * The first write clears the expiry, so a started action settles however long that takes: a refusal that clears
     * its write fence does not let the expiry end it.
     */
    @Test
    void shouldClearTheExpiryWhenTheFirstWriteStarts() {
        var claim = startedBy(Instant.now().plusSeconds(3600));
        assertThat(store.beginWrite(claim, MARGIN, () -> true, () -> true)).isTrue();
        Object startedAt = row(claim.id()).get("write_started_at");
        assertThat(row(claim.id())).containsEntry("expires_at", null);

        assertThat(store.beginWrite(claim, MARGIN, () -> true, () -> true)).isTrue();
        assertThat(row(claim.id())).containsEntry("write_started_at", startedAt);
        store.settle(claim, new ActionResult.NotWritten(Duration.ZERO), ActionStoreIntegrationTest::ignore);

        assertThat(row(claim.id()))
                .containsEntry("state", "ADMITTED")
                .containsEntry("write_started_at", null)
                .containsEntry("expires_at", null);
        assertThat(endStale(ActionStoreIntegrationTest::ignore))
                .extracting(ActionStore.Settled::id)
                .doesNotContain(claim.id());
        var again = claimOwn(List.of(claim.id()));
        assertThat(again).extracting(ActionStore.Claim::id).containsExactly(claim.id());
        store.settle(again.getFirst(), new ActionResult.Done(null), ActionStoreIntegrationTest::ignore);
    }

    /** What the proof wrote commits with the action's start or not at all. */
    @Test
    void shouldRollBackTheProofWhenTheActionCannotStartAfterIt() {
        var claim = startedBy(Instant.now().plusSeconds(3600));

        assertThat(store.beginWrite(claim, MARGIN, () -> true, () -> {
                    jdbc.update("UPDATE agent_action SET leased_until = clock_timestamp() WHERE id = ?", claim.id());
                    return true;
                }))
                .isFalse();
        assertThat(row(claim.id())).containsEntry("write_started_at", null);
        assertThat(jdbc.queryForObject(
                        "SELECT leased_until > now() FROM agent_action WHERE id = ?", Boolean.class, claim.id()))
                .as("the proof's own write is rolled back")
                .isTrue();
    }

    /** A product-feedback issue, which reads back, claimed now with the given expiry. */
    private ActionStore.Claim startedBy(Instant expiresAt) {
        String key = "expiry:" + UUID.randomUUID();
        return store.start(
                        ActionRequest.keyedByIdempotency(
                                IssueActions.KIND,
                                null,
                                key,
                                key,
                                JsonNodeFactory.instance.objectNode().put("n", 1),
                                new ActionRequest.Options(
                                        null, 3, expiresAt, null, new RestoreScope.SourceTime(Instant.EPOCH))),
                        LEASE)
                .orElseThrow();
    }

    @Test
    void shouldCancelAnActionThatExpiredBeforeItStarted() {
        String key = "key:" + UUID.randomUUID();
        UUID id = actions.enqueue(ActionRequest.keyedByIdempotency(
                EmailAdapter.KIND,
                null,
                key,
                key,
                JsonNodeFactory.instance.objectNode().put("n", 1),
                new ActionRequest.Options(
                        null, 3, Instant.now().minusSeconds(1), null, RestoreScope.NotNeeded.INSTANCE)));

        assertThat(endStale(ActionStoreIntegrationTest::ignore))
                .filteredOn(settled -> settled.id().equals(id))
                .singleElement()
                .satisfies(settled -> {
                    assertThat(settled.state()).isEqualTo(ActionState.CANCELLED);
                    assertThat(settled.reason()).isEqualTo(ActionStopReason.EXPIRED);
                });
        assertThat(claimOwn(List.of(id))).isEmpty();
        assertThat(row(id)).containsEntry("state", "CANCELLED").containsEntry("payload", null);
    }

    /**
     * A lost lease before any write is taken again only while the action has not expired; once it has, the reaper
     * ends it, since nothing reached the provider. The claim and the reaper decide this by kind only through {@link
     * ActionKind#atMostOnce()}, so each kind runs it.
     */
    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport#kinds")
    void shouldRetryALostLeaseBeforeItExpiresAndEndItOnceExpired(ActionKind kind) {
        UUID expired = lostLease(kind, Instant.now().minusSeconds(1), false, 3);
        UUID current = lostLease(kind, Instant.now().plusSeconds(3600), false, 3);

        var claimed = claimOwn(List.of(expired, current));

        assertThat(claimed).extracting(ActionStore.Claim::id).as("%s", kind).containsExactly(current);
        assertThat(claimed.getFirst().attempts()).isEqualTo(2);
        assertThat(endStale(ActionStoreIntegrationTest::ignore))
                .filteredOn(settled -> settled.id().equals(expired))
                .singleElement()
                .satisfies(settled -> {
                    assertThat(settled.state()).isEqualTo(ActionState.CANCELLED);
                    assertThat(settled.reason()).isEqualTo(ActionStopReason.EXPIRED);
                });
        assertThat(row(expired)).containsEntry("state", "CANCELLED").containsEntry("payload", null);
        store.settle(claimed.getFirst(), new ActionResult.Done(null), ActionStoreIntegrationTest::ignore);
    }

    /** Somebody waits for the end of a removal, so no delete starts after its last time, also not a second one. */
    @Test
    void shouldStartNoWriteOfARemovalAfterItsLastTime() {
        var removal = store.start(
                        removingIssue("lost:" + UUID.randomUUID(), Instant.now().plusSeconds(3600)), LEASE)
                .orElseThrow();
        UUID id = removal.id();
        assertThat(store.beginWrite(removal, MARGIN, () -> true, () -> true)).isTrue();
        expireLease(id);
        assertThat(row(id).get("expires_at"))
                .as("only a removal keeps its last time")
                .isNotNull();
        var again = claimOwn(List.of(id)).getFirst();
        assertThat(store.beginWrite(again, MARGIN, () -> true, () -> true)).isTrue();
        jdbc.update("UPDATE agent_action SET expires_at = now() - interval '1 second' WHERE id = ?", id);

        assertThat(store.beginWrite(again, MARGIN, () -> true, () -> true)).isFalse();
        expireLease(id);
        assertThat(claimOwn(List.of(id))).isEmpty();
        assertThat(endStale(ActionStoreIntegrationTest::ignore))
                .filteredOn(settled -> settled.id().equals(id))
                .extracting(ActionStore.Settled::reason)
                .containsExactly(ActionStopReason.LEASE_LOST_AFTER_WRITE);
    }

    /**
     * A lost lease whose write may have started reads back however late, since the first write cleared the expiry, or
     * ends uncertain when it cannot.
     */
    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport#kinds")
    void shouldReadBackALostLeaseWhoseWriteMayHaveStarted(ActionKind kind) {
        UUID id = lostLease(kind, Instant.now().plusSeconds(3600), true, 3);
        assertThat(row(id)).containsEntry("expires_at", null);

        if (kind.atMostOnce()) {
            assertThat(claimOwn(List.of(id))).isEmpty();
            assertThat(endStale(ActionStoreIntegrationTest::ignore))
                    .filteredOn(settled -> settled.id().equals(id))
                    .singleElement()
                    .satisfies(settled -> {
                        assertThat(settled.state()).isEqualTo(ActionState.UNCERTAIN);
                        assertThat(settled.reason()).isEqualTo(ActionStopReason.LEASE_LOST_AFTER_WRITE);
                    });
            return;
        }
        assertThat(endStale(ActionStoreIntegrationTest::ignore))
                .extracting(ActionStore.Settled::id)
                .doesNotContain(id);
        var claimed = claimOwn(List.of(id));
        assertThat(claimed)
                .singleElement()
                .satisfies(claim -> assertThat(claim.writeStarted())
                        .as("%s reads back first", kind)
                        .isTrue());
        store.settle(claimed.getFirst(), new ActionResult.Done(null), ActionStoreIntegrationTest::ignore);
    }

    /** At its last attempt, an expired lost lease that wrote nothing ends EXPIRED, not ATTEMPTS_EXHAUSTED. */
    @Test
    void shouldEndAnExpiredLostLeaseAsExpiredEvenAtItsLastAttempt() {
        UUID id = lostLease(EmailAdapter.KIND, Instant.now().minusSeconds(1), false, 1);

        assertThat(endStale(ActionStoreIntegrationTest::ignore))
                .filteredOn(settled -> settled.id().equals(id))
                .singleElement()
                .satisfies(settled -> {
                    assertThat(settled.state()).isEqualTo(ActionState.CANCELLED);
                    assertThat(settled.reason()).isEqualTo(ActionStopReason.EXPIRED);
                });
    }

    @Test
    void shouldDeleteTheActionsOfAnErasedAccount() {
        Account account = accounts.save(new Account("Outbox " + UUID.randomUUID()));
        long accountId = Objects.requireNonNull(account.getId());
        UUID pending = actions.enqueue(request("lane:" + UUID.randomUUID(), "key:" + UUID.randomUUID(), accountId, 3));
        UUID other = actions.enqueue(request("lane:" + UUID.randomUUID(), "key:" + UUID.randomUUID(), null, 3));

        erasure.eraseAccount(accountId);

        assertThat(jdbc.queryForList("SELECT id FROM agent_action WHERE id = ?", pending))
                .isEmpty();
        assertThat(row(other)).containsEntry("state", "ADMITTED");
    }

    @Test
    void shouldClaimOnlyTheDueLaneHeadEvenWhenCalledById() {
        String lane = "owned:" + UUID.randomUUID();
        UUID head = actions.enqueue(request(lane, lane + ":1", null, 3));
        jdbc.update("UPDATE agent_action SET next_attempt_at = now() + interval '1 day' WHERE id = ?", head);
        UUID next = actions.enqueue(request(lane, lane + ":2", null, 3));

        assertThat(actions.enqueue(request(lane, lane + ":1", null, 3)))
                .as("the existing action keeps its key")
                .isEqualTo(head);
        assertThat(store.claim(next, LEASE, admission()))
                .as("it waits for its lane")
                .isEmpty();
        assertThat(store.claim(head, LEASE, admission()))
                .as("its delay has not passed")
                .isEmpty();
        ActionTestSupport.due(jdbc, lane);
        assertThat(store.claim(head, LEASE, admission()))
                .as("the head is now due")
                .hasValueSatisfying(claim -> assertThat(claim.attempts()).isOne());
        assertThat(store.claim(head, LEASE, admission())).as("taken once").isEmpty();
    }

    @Test
    void shouldKeepOtherRecipientsSecurityNoticesAndRemoveOnlyErasedIdentities() {
        long accountId = Objects.requireNonNull(
                accounts.save(new Account("Role subject")).getId());
        long recipient = Objects.requireNonNull(
                accounts.save(new Account("Role recipient")).getId());
        var mentioned = new ArrayList<UUID>();
        for (String field : List.of("accountId", "actorAccountId")) {
            String key = "role-erasure:" + UUID.randomUUID();
            var payload = JsonNodeFactory.instance.objectNode().put("kind", "ROLE_CHANGED");
            payload.putObject("event").putObject("change").put(field, accountId);
            mentioned.add(actions.enqueue(ActionRequest.keyedByIdempotency(
                    EmailAdapter.KIND,
                    null,
                    key,
                    key,
                    payload,
                    new ActionRequest.Options(recipient, 3, null, null, RestoreScope.NotNeeded.INSTANCE))));
        }
        UUID unrelated =
                actions.enqueue(request("lane:" + UUID.randomUUID(), "key:" + UUID.randomUUID(), recipient, 3));
        UUID addressed =
                actions.enqueue(request("lane:" + UUID.randomUUID(), "key:" + UUID.randomUUID(), accountId, 3));

        erasure.eraseAccount(accountId);

        for (UUID id : mentioned) {
            assertThat(row(id)).containsEntry("state", "ADMITTED");
            assertThat(jdbc.queryForObject(
                            "SELECT payload #>> '{event,change,accountId}' FROM agent_action WHERE id = ?",
                            String.class,
                            id))
                    .isNull();
            assertThat(jdbc.queryForObject(
                            "SELECT payload #>> '{event,change,actorAccountId}' FROM agent_action WHERE id = ?",
                            String.class,
                            id))
                    .isNull();
        }
        assertThat(jdbc.queryForObject(
                        "SELECT payload #>> '{event,change,actorAnonymized}' FROM agent_action WHERE id = ?",
                        String.class,
                        mentioned.get(1)))
                .isEqualTo("true");
        assertThat(jdbc.queryForList("SELECT id FROM agent_action WHERE id = ?", addressed))
                .isEmpty();
        assertThat(row(unrelated)).containsEntry("state", "ADMITTED");
    }

    @Test
    void shouldExportOnlyCleanupProofForAnotherRecipientsNotice() {
        long actor =
                Objects.requireNonNull(accounts.save(new Account("Role actor")).getId());
        long recipient = Objects.requireNonNull(
                accounts.save(new Account("Role recipient")).getId());
        var payload = JsonNodeFactory.instance.objectNode().put("kind", "ROLE_CHANGED");
        payload.putObject("event")
                .put("accountId", recipient)
                .putObject("change")
                .put("actorAccountId", actor);
        String otherKey = "role-export:" + UUID.randomUUID();
        UUID other = actions.enqueue(ActionRequest.keyedByIdempotency(
                EmailAdapter.KIND,
                null,
                otherKey,
                otherKey,
                payload,
                new ActionRequest.Options(recipient, 3, null, null, RestoreScope.NotNeeded.INSTANCE)));
        String ownKey = "own-export:" + UUID.randomUUID();
        UUID own = actions.enqueue(request(ownKey, ownKey, actor, 3));
        var scope = new PersonScope(actor, List.of(), List.of());
        var contributor = erasure.contributors().getFirst();

        var exported = PersonDataBundles.records(contributor, contributor.select(scope), scope);

        assertThat(exported)
                .filteredOn(row -> row.path("id").asString().equals(other.toString()))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.has("payload")).isFalse();
                    assertThat(row.has("subject_account_id")).isFalse();
                    assertThat(row.has("workspace_id")).isFalse();
                    assertThat(row.path("kind").asString()).isEqualTo("EMAIL");
                });
        assertThat(exported)
                .filteredOn(row -> row.path("id").asString().equals(own.toString()))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.path("subject_account_id").asLong()).isEqualTo(actor);
                    assertThat(row.has("payload")).isTrue();
                });
    }

    @Test
    void shouldRejectRoleNoticeChangesOtherThanIdentityErasure() {
        long recipient = Objects.requireNonNull(
                accounts.save(new Account("Role recipient")).getId());
        var payload = JsonNodeFactory.instance.objectNode().put("kind", "ROLE_CHANGED");
        payload.putObject("event")
                .putObject("change")
                .put("accountId", recipient)
                .put("role", "ADMIN");
        String key = "role-immutable:" + UUID.randomUUID();
        UUID id = actions.enqueue(ActionRequest.keyedByIdempotency(
                EmailAdapter.KIND,
                null,
                key,
                key,
                payload,
                new ActionRequest.Options(recipient, 3, null, null, RestoreScope.NotNeeded.INSTANCE)));

        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE agent_action SET payload = jsonb_set(payload, '{event,change,role}', '\"OWNER\"'::jsonb) WHERE id = ?",
                        id))
                .isInstanceOf(DataAccessException.class);
        assertThat(jdbc.queryForObject(
                        "SELECT payload #>> '{event,change,role}' FROM agent_action WHERE id = ?", String.class, id))
                .isEqualTo("ADMIN");
    }

    @Test
    void shouldDeliverAllThreeSlackMessagesThroughTheSameAdapter() {
        var kinds = Set.of(SlackMessageAdapter.POST, SlackMessageAdapter.NOTICE, SlackMessageAdapter.CONSENT);
        assertThat(context.getBeansOfType(ActionAdapter.class).values())
                .filteredOn(adapter -> kinds.contains(adapter.kind()))
                .allSatisfy(adapter -> assertThat(adapter).isExactlyInstanceOf(SlackMessageAdapter.class))
                .extracting(ActionAdapter::kind)
                .containsExactlyInAnyOrderElementsOf(kinds);
    }

    private ActionStore.Claim unansweredSlackWrite(String type) {
        return loseSlackReceipt(firstSlackWrite(type, 8));
    }

    private ActionStore.Claim firstSlackWrite(String type, int maxAttempts) {
        String key = "slack_reply:" + UUID.randomUUID();
        var body = JsonNodeFactory.instance
                .objectNode()
                .put("turnId", UUID.randomUUID().toString());
        body.putObject("reply").put("team", "T1").put("channel", "D1").put("kind", type);
        return store.start(
                        ActionRequest.keyedByIdempotency(
                                SlackMessageAdapter.POST,
                                workspace(),
                                key,
                                key,
                                body,
                                new ActionRequest.Options(
                                        null, maxAttempts, null, null, new RestoreScope.SourceTime(Instant.now()))),
                        LEASE)
                .orElseThrow();
    }

    private ActionStore.Claim loseSlackReceipt(ActionStore.Claim write) {
        assertThat(store.beginWrite(write, MARGIN, () -> true, () -> true)).isTrue();
        store.settle(write, new ActionResult.Reread(Duration.ZERO), ActionStoreIntegrationTest::ignore);
        return claimOwn(List.of(write.id())).getFirst();
    }

    private void reportEmptyHistory(ActionStore.Claim read) {
        assertThat(read.writeStarted()).isTrue();
        store.settle(read, new ActionResult.Absent(Duration.ZERO, true), ActionStoreIntegrationTest::ignore);
    }

    @Test
    void shouldFailARefusedFirstSlackPost() {
        var first = firstSlackWrite("ANSWER", 3);
        assertThat(store.beginWrite(first, MARGIN, () -> true, () -> true)).isTrue();
        store.settle(first, new ActionResult.Failed(ActionStopReason.REJECTED), ActionStoreIntegrationTest::ignore);

        assertThat(row(first.id()))
                .containsEntry("state", "FAILED")
                .containsEntry("stop_reason", "REJECTED")
                .containsEntry("seen", "NOTHING");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldTellTheOwnerOnceWhenTheLastSlackAttemptIsRefusedOrLosesItsLease(boolean refused) {
        var read = loseSlackReceipt(firstSlackWrite("ANSWER", 3));
        reportEmptyHistory(read);
        var second = store.claim(read.id(), LEASE, admission()).orElseThrow();
        var ended = new ArrayList<ActionEnded>();
        if (refused) {
            assertThat(store.beginWrite(second, MARGIN, () -> true, () -> true)).isTrue();
            store.settle(second, new ActionResult.Failed(ActionStopReason.REJECTED), ended::add);
        } else {
            assertThat(second.writeStarted()).isFalse();
            expireLease(second.id());
            assertThat(store.findStale(1000, admission())).contains(second.id());
            store.endStale(second.id(), admission(), ended::add);
        }
        assertThat(store.settle(second, new ActionResult.Done("late"), ended::add))
                .isEmpty();
        assertThat(ended).singleElement().satisfies(end -> {
            assertThat(end.id()).isEqualTo(second.id());
            assertThat(end.state()).isEqualTo(ActionState.UNCERTAIN);
            assertThat(end.reason()).isEqualTo(ActionStopReason.WRITE_UNCONFIRMED);
        });
        assertThat(row(second.id()))
                .containsEntry("state", "UNCERTAIN")
                .containsEntry("stop_reason", "WRITE_UNCONFIRMED")
                .containsEntry("seen", "UNKNOWN");
    }

    @Test
    void shouldNeverPermitAThirdPostEvenWithAttemptsLeftAfterTwoCompleteReads() {
        var read = unansweredSlackWrite("ANSWER");
        UUID id = read.id();
        reportEmptyHistory(read);
        var second = store.claim(id, LEASE, admission()).orElseThrow();
        assertThat(second.writeStarted()).isFalse();
        assertRefused("55000", "UPDATE agent_action SET slack_retry_block = NULL WHERE id = ?", id);

        reportEmptyHistory(loseSlackReceipt(second));

        assertThat(row(id)).containsEntry("state", "UNCERTAIN");
        assertThat(store.claim(id, LEASE, admission())).isEmpty();
    }

    @Test
    void shouldStopAWaitingSecondPostWithoutDenyingTheFirstWhenTheOwnerWithdraws() {
        var read = unansweredSlackWrite("ANSWER");
        reportEmptyHistory(read);

        var ends = context.getBean(MeterRegistry.class)
                .counter(
                        CoreMetrics.ACTION_ENDED,
                        "kind",
                        "SLACK_POST",
                        "state",
                        "UNCERTAIN",
                        "reason",
                        "WRITE_UNCONFIRMED");
        double before = ends.count();
        assertThat(withdraw(read.idempotencyKey())).isEqualTo(Withdrawal.MAY_HAVE_BEEN_SENT);
        assertThat(ends.count()).isEqualTo(before + 1);
        assertThat(row(read.id()))
                .containsEntry("state", "UNCERTAIN")
                .containsEntry("stop_reason", "WRITE_UNCONFIRMED");
        assertThat(store.claim(read.id(), LEASE, admission())).isEmpty();
    }

    @Test
    void shouldNeverRepeatAFailureMessageAfterAnEmptyHistory() {
        var read = unansweredSlackWrite("FAILURE");
        assertRefused("55000", "UPDATE agent_action SET slack_retry_block = 'REPEATED' WHERE id = ?", read.id());
        reportEmptyHistory(read);
        assertThat(row(read.id())).containsEntry("state", "UNCERTAIN");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldStopTheNextWriteWhenSlackReportsTheRemovalOnEitherSideOfTheRead(boolean before) {
        var read = unansweredSlackWrite("ANSWER");
        UUID id = read.id();
        if (!before) reportEmptyHistory(read);
        var held = before ? read : store.claim(id, LEASE, admission()).orElseThrow();

        transaction()
                .executeWithoutResult(status -> context.getBean(SlackAnswerDeletions.class)
                        .removed(Objects.requireNonNull(read.workspaceId()), "T1", "D1", read.deliveryKey()));

        if (before) {
            reportEmptyHistory(read);
            assertThat(row(id)).containsEntry("state", "UNCERTAIN");
        } else {
            assertThatThrownBy(() -> store.beginWrite(held, MARGIN, () -> true, () -> true))
                    .isInstanceOf(ActionStore.SourceWithdrawn.class);
            store.settle(
                    held, new ActionResult.Cancelled(ActionStopReason.WITHDRAWN), ActionStoreIntegrationTest::ignore);
            assertThat(row(id)).containsEntry("state", "UNCERTAIN").containsEntry("stop_reason", "WRITE_UNCONFIRMED");
        }
        assertThat(store.claim(id, LEASE, admission())).isEmpty();
    }

    @Test
    void shouldKeepTheFenceAndTakeTheActionAgainToReadBack() {
        UUID id = actions.enqueue(fileIssue("key:" + UUID.randomUUID(), 3));
        var first = claimOwn(List.of(id)).getFirst();
        assertThat(store.beginWrite(first, MARGIN, () -> true, () -> true)).isTrue();

        store.settle(first, new ActionResult.Reread(Duration.ZERO), ActionStoreIntegrationTest::ignore);

        assertThat(row(id)).containsEntry("state", "EXECUTING");
        assertThat(claimOwn(List.of(id))).singleElement().satisfies(claim -> {
            assertThat(claim.writeStarted())
                    .as("the next attempt reads back first")
                    .isTrue();
            assertThat(claim.epoch()).isEqualTo(first.epoch() + 1);
        });
    }

    /** A refusal proves only that the attempt that got it wrote nothing. */
    @Test
    void shouldKeepTheMarkOfAnEarlierAttemptWhenTheProviderRefusesALaterOne() {
        UUID id = actions.enqueue(fileIssue("key:" + UUID.randomUUID(), 3));
        var first = claimOwn(List.of(id)).getFirst();
        assertThat(store.beginWrite(first, MARGIN, () -> true, () -> true)).isTrue();
        store.settle(first, new ActionResult.Reread(Duration.ZERO), ActionStoreIntegrationTest::ignore);

        for (var refused : List.of(new ActionResult.NotWritten(Duration.ZERO), new ActionResult.Retry(Duration.ZERO))) {
            var later = claimOwn(List.of(id)).getFirst();
            assertThat(later.writeStarted()).as("the attempt after %s", refused).isTrue();
            store.settle(later, refused, ActionStoreIntegrationTest::ignore);
        }

        assertThat(row(id)).containsEntry("state", "EXECUTING").containsEntry("attempts", 2);
        assertThat(claimOwn(List.of(id)))
                .singleElement()
                .satisfies(claim -> assertThat(claim.writeStarted()).isTrue());
    }

    /** Also at the last attempt, and as often as the workspace stays inactive. */
    @Test
    void shouldKeepTheFenceAndTheAttemptOfAWriteThatNobodyCanReadBackNow() {
        UUID id = actions.enqueue(fileIssue("key:" + UUID.randomUUID(), 1));
        var first = claimOwn(List.of(id)).getFirst();
        assertThat(store.beginWrite(first, MARGIN, () -> true, () -> true)).isTrue();

        store.settle(first, new ActionResult.Defer(Duration.ZERO), ActionStoreIntegrationTest::ignore);
        var second = claimOwn(List.of(id)).getFirst();
        assertThat(second.writeStarted()).isTrue();
        store.settle(second, new ActionResult.Defer(Duration.ofHours(1)), ActionStoreIntegrationTest::ignore);

        assertThat(row(id)).containsEntry("state", "EXECUTING").containsEntry("attempts", 0);
        assertThat(claimOwn(List.of(id))).as("the action waits").isEmpty();
        expireLease(id);
        var resumed = claimOwn(List.of(id)).getFirst();
        assertThat(resumed.writeStarted()).as("the resume reads back first").isTrue();
        store.settle(resumed, new ActionResult.Reread(Duration.ZERO), ActionStoreIntegrationTest::ignore);
        assertThat(row(id)).containsEntry("state", "UNCERTAIN");
    }

    @Test
    void shouldHandEveryEndToTheAdapterInTheTransactionThatEndsIt() {
        UUID done = actions.enqueue(fileIssue("key:" + UUID.randomUUID(), 3));
        UUID lost = actions.enqueue(fileIssue("key:" + UUID.randomUUID(), 1));
        var claims = claimOwn(List.of(done, lost));
        var ended = new ArrayList<ActionEnded>();
        for (var claim : claims) {
            if (claim.id().equals(done)) store.settle(claim, new ActionResult.Done("ref"), ended::add);
            else
                assertThat(store.beginWrite(claim, MARGIN, () -> true, () -> true))
                        .isTrue();
        }
        expireLease(lost);

        endStale(ended::add);

        assertThat(ended)
                .filteredOn(end -> end.id().equals(done))
                .singleElement()
                .satisfies(end -> {
                    assertThat(end.state()).isEqualTo(ActionState.DONE);
                    assertThat(end.readbackRef()).isEqualTo("ref");
                });
        assertThat(ended)
                .filteredOn(end -> end.id().equals(lost))
                .singleElement()
                .satisfies(end -> {
                    assertThat(end.state()).isEqualTo(ActionState.UNCERTAIN);
                    assertThat(end.reason()).isEqualTo(ActionStopReason.LEASE_LOST_AFTER_WRITE);
                });
    }

    /**
     * Every pair of states, so the trigger and {@link ActionState} cannot drift apart. A plain write never enters
     * EXECUTING because only a claim takes the next epoch. A restore check or withdrawal of a reserved Slack post
     * can end an admitted action as uncertain. This table uses an action with neither condition.
     */
    @Test
    void shouldRefuseInDatabaseEveryTransitionThatTheStateTableRefuses() {
        for (ActionState from : ActionState.values()) {
            for (ActionState to : ActionState.values()) {
                if (from == to) continue;
                UUID id = inState(from, null);
                boolean accepted;
                try {
                    accepted = jdbc.update(transition(to), "ref", id) == 1;
                } catch (DataAccessException refused) {
                    assertThat(sqlState(refused)).as("%s -> %s", from, to).isIn("23514", "55000");
                    accepted = false;
                }
                assertThat(accepted)
                        .as("%s -> %s", from, to)
                        .isEqualTo(from.canTransitionTo(to) && to != ActionState.EXECUTING && !restoreOnly(from, to));
            }
        }
    }

    private static boolean restoreOnly(ActionState from, ActionState to) {
        return from == ActionState.ADMITTED && (to == ActionState.DONE || to == ActionState.UNCERTAIN);
    }

    /** A repeated message is the row of the first one with a higher revision, so nothing about the first one is lost. */
    @Test
    void shouldStartANewRevisionOfAnEndedActionThatLooksBeforeItWrites() {
        String key = "again:" + UUID.randomUUID();
        UUID id = actions.enqueue(notice(key, key, "first"));
        var first = claimOwn(List.of(id)).getFirst();
        assertThat(first.seen()).isEqualTo(Seen.NOTHING);
        assertThat(store.beginWrite(first, MARGIN, () -> true, () -> true)).isTrue();
        store.settle(
                first,
                new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED),
                ActionStoreIntegrationTest::ignore);

        assertThat(revisions.enqueueAgain(
                        notice(key, "moved:" + key, "second"), Duration.ZERO, Set.of(ActionState.UNCERTAIN)))
                .contains(id);

        assertThat(row(id))
                .containsEntry("state", "ADMITTED")
                .containsEntry("stop_reason", null)
                .containsEntry("write_started_at", null)
                .containsEntry("payload", "{\"n\": \"second\"}")
                .containsEntry("attempts", 0);
        assertThat(jdbc.queryForMap(
                        "SELECT wanted_revision, seen, lane_key, ended_at, lease_epoch FROM agent_action WHERE id = ?",
                        id))
                .containsEntry("wanted_revision", 2)
                .containsEntry("seen", "UNKNOWN")
                .containsEntry("lane_key", "moved:" + key)
                .containsEntry("ended_at", null)
                .containsEntry("lease_epoch", first.epoch());
        assertThat(store.settle(first, new ActionResult.Done("late"), ActionStoreIntegrationTest::ignore))
                .as("a late result of the first revision")
                .isEmpty();
        var second = claimOwn(List.of(id)).getFirst();
        assertThat(second.epoch()).isGreaterThan(first.epoch());
        assertThat(second.writeStarted()).isFalse();
        assertThat(second.seen()).isEqualTo(Seen.UNKNOWN);
        assertThat(store.settle(first, new ActionResult.Done("late"), ActionStoreIntegrationTest::ignore))
                .isEmpty();
        assertThat(store.settle(
                        second,
                        new ActionResult.Cancelled(ActionStopReason.WITHDRAWN),
                        ActionStoreIntegrationTest::ignore))
                .isPresent();
        assertThat(jdbc.queryForObject("SELECT seen FROM agent_action WHERE id = ?", String.class, id))
                .as("an end without a look proves nothing about the first revision")
                .isEqualTo("UNKNOWN");
    }

    /** The adapter of another kind would write a second time without a look for the first write. */
    @Test
    void shouldRefuseANewRevisionOfAKindThatDoesNotLookFirst() {
        String key = "once:" + UUID.randomUUID();

        assertThatThrownBy(() ->
                        revisions.enqueueAgain(request(key, key, null, 3), Duration.ZERO, Set.of(ActionState.FAILED)))
                .hasMessage("EMAIL actions are wanted once");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action WHERE idempotency_key = ?", Long.class, key))
                .isZero();
    }

    /** The payload and the lane are read above. Each value here differs, so two that change places are seen. */
    @Test
    void shouldStoreEachValueOfANewRevision() {
        String key = "values:" + UUID.randomUUID();
        UUID id = actions.enqueue(notice(key, key, "first"));
        store.settle(
                claimOwn(List.of(id)).getFirst(),
                new ActionResult.Failed(ActionStopReason.REJECTED),
                ActionStoreIntegrationTest::ignore);
        long subject = account("ACTIVE");
        var expiresAt = Instant.parse("2030-01-02T03:04:05Z");
        var second = new ActionRequest(
                        SlackMessageAdapter.NOTICE,
                        workspace(),
                        key,
                        key,
                        "delivery:" + key,
                        JsonNodeFactory.instance.objectNode().put("n", "second"),
                        subject,
                        7,
                        expiresAt,
                        new PersonIdentity(3L, "U123", "T123"),
                        new RestoreScope.SourceTime(Instant.EPOCH))
                .removing();

        assertThat(revisions.enqueueAgain(second, Duration.ofMinutes(5), Set.of(ActionState.FAILED)))
                .contains(id);

        assertThat(jdbc.queryForMap("""
                        SELECT kind, idempotency_key, delivery_key, subject_account_id, native_recipient->>'subject' AS recipient,
                          max_attempts, extract(epoch FROM expires_at)::bigint AS expires_at,
                          extract(epoch FROM next_attempt_at - created_at)::int AS delay, wanted
                          FROM agent_action WHERE id = ?""", id))
                .containsEntry("kind", "SLACK_NOTICE")
                .containsEntry("idempotency_key", key)
                .containsEntry("delivery_key", "delivery:" + key)
                .containsEntry("subject_account_id", subject)
                .containsEntry("recipient", "U123")
                .containsEntry("max_attempts", 7)
                .containsEntry("expires_at", expiresAt.getEpochSecond())
                .containsEntry("delay", 300)
                .containsEntry("wanted", "GONE");
    }

    @Test
    void shouldKeepAnActionThatIsLiveOrEndedInAnotherWay() {
        String key = "kept:" + UUID.randomUUID();
        UUID id = actions.enqueue(notice(key, key, "first"));
        var ends = Set.of(ActionState.FAILED, ActionState.CANCELLED);

        assertThat(revisions.enqueueAgain(notice(key, key, "second"), Duration.ZERO, ends))
                .isEmpty();
        var claim = claimOwn(List.of(id)).getFirst();
        assertThat(revisions.enqueueAgain(notice(key, key, "second"), Duration.ZERO, ends))
                .isEmpty();
        store.settle(
                claim,
                new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED),
                ActionStoreIntegrationTest::ignore);
        assertThat(revisions.enqueueAgain(notice(key, key, "second"), Duration.ZERO, ends))
                .isEmpty();

        assertThat(row(id)).containsEntry("state", "UNCERTAIN").containsEntry("payload", null);
        assertThat(jdbc.queryForObject("SELECT wanted_revision FROM agent_action WHERE id = ?", Integer.class, id))
                .isEqualTo(1);
    }

    /** Only the first answer says that nothing reached the provider. */
    @Test
    void shouldSayWhatAWithdrawalFound() {
        String lane = "withdraw:" + UUID.randomUUID();
        assertThat(withdraw(lane)).as("an empty lane").isEqualTo(Withdrawal.NOT_SENT);

        UUID waiting = actions.enqueue(notice(lane + ":waiting", lane, "first"));
        assertThat(withdraw(lane)).as("one that waits").isEqualTo(Withdrawal.NOT_SENT);
        assertThat(row(waiting))
                .containsEntry("state", "CANCELLED")
                .containsEntry("stop_reason", "WITHDRAWN")
                .containsEntry("payload", null);
        assertThat(wanted(waiting)).isEqualTo("PRESENT");
        assertThat(withdraw(lane)).as("one that ended unsent").isEqualTo(Withdrawal.NOT_SENT);

        UUID running = actions.enqueue(notice(lane + ":running", lane, "second"));
        var claim = claimOwn(List.of(running)).getFirst();
        assertThat(withdraw(lane)).as("one that runs without a mark").isEqualTo(Withdrawal.WILL_STOP);
        assertThat(withdraw(lane)).as("the same again").isEqualTo(Withdrawal.WILL_STOP);
        assertThat(row(running)).containsEntry("state", "EXECUTING");
        assertThat(wanted(running)).isEqualTo("NOT_SENT");
        store.settle(claim, new ActionResult.Defer(Duration.ZERO), ActionStoreIntegrationTest::ignore);

        UUID written = actions.enqueue(notice(lane + ":written", lane, "third"));
        var sending = claimOwn(List.of(written)).getFirst();
        assertThat(store.beginWrite(sending, MARGIN, () -> true, () -> true)).isTrue();
        assertThat(withdraw(lane)).as("one with a mark").isEqualTo(Withdrawal.MAY_HAVE_BEEN_SENT);
        assertThat(wanted(written)).as("it goes on").isEqualTo("PRESENT");
        store.settle(sending, new ActionResult.Done("ref"), ActionStoreIntegrationTest::ignore);
        assertThat(withdraw(lane)).as("one that was sent").isEqualTo(Withdrawal.MAY_HAVE_BEEN_SENT);

        UUID later = actions.enqueue(notice(lane + ":later", lane, "later"));
        assertThat(withdraw(lane)).as("one that waits after it").isEqualTo(Withdrawal.MAY_HAVE_BEEN_SENT);
        assertThat(row(later)).containsEntry("state", "CANCELLED");
        assertThat(withdraw(lane)).as("the later one ended unsent").isEqualTo(Withdrawal.MAY_HAVE_BEEN_SENT);
        assertThat(transaction().<Withdrawal>execute(status -> actions.withdrawWithKeyPrefix(workspace(), lane + ":")))
                .as("the same by key")
                .isEqualTo(Withdrawal.MAY_HAVE_BEEN_SENT);

        assertThat(revisions.enqueueAgain(
                        notice(lane + ":written", lane, "fourth"), Duration.ZERO, Set.of(ActionState.DONE)))
                .contains(written);
        assertThat(withdraw(lane)).as("a waiting repeat of one that was sent").isEqualTo(Withdrawal.MAY_HAVE_BEEN_SENT);
        assertThat(row(written)).containsEntry("state", "CANCELLED").containsEntry("stop_reason", "WITHDRAWN");
    }

    @Test
    void shouldWithdrawOnlyTheActionsOfThePrefixWhenOwnersShareALane() {
        String lane = "shared:" + UUID.randomUUID();
        UUID own = actions.enqueue(notice(lane + ":own:1", lane, "own"));
        UUID other = actions.enqueue(notice(lane + ":other:1", lane, "other"));

        assertThat(transaction()
                        .<Withdrawal>execute(status -> actions.withdrawWithKeyPrefix(workspace(), lane + ":own:")))
                .isEqualTo(Withdrawal.NOT_SENT);

        assertThat(row(own)).containsEntry("state", "CANCELLED");
        assertThat(row(other)).containsEntry("state", "ADMITTED");
    }

    /** The attempt stops at its mark. If it reports something else first, that ends the action too. */
    @Test
    void shouldStartNoWriteOfAWithdrawnActionAndTellItsAdapterOfTheEnd() {
        String key = "withdraw:" + UUID.randomUUID();
        UUID id = actions.enqueue(notice(key, key, "first"));
        var claim = claimOwn(List.of(id)).getFirst();
        assertThat(withdraw(key)).isEqualTo(Withdrawal.WILL_STOP);

        assertThatThrownBy(() -> store.beginWrite(claim, MARGIN, () -> true, () -> true))
                .isInstanceOf(ActionStore.SourceWithdrawn.class);
        assertThat(row(id)).containsEntry("write_started_at", null);
        var ended = new ArrayList<ActionEnded>();
        store.settle(claim, new ActionResult.Retry(Duration.ZERO), ended::add);

        assertThat(ended).singleElement().satisfies(end -> {
            assertThat(end.id()).isEqualTo(id);
            assertThat(end.state()).isEqualTo(ActionState.CANCELLED);
            assertThat(end.reason()).isEqualTo(ActionStopReason.WITHDRAWN);
        });
        assertThat(row(id)).containsEntry("state", "CANCELLED").containsEntry("payload", null);
    }

    @Test
    void shouldEndAWithdrawnActionWhoseProcessStoppedAndNeverTakeItAgain() {
        String key = "withdraw:" + UUID.randomUUID();
        UUID id = actions.enqueue(notice(key, key, "first"));
        claimOwn(List.of(id));
        withdraw(key);
        expireLease(id);

        assertThat(claimOwn(List.of(id))).isEmpty();
        assertThat(endStale(ActionStoreIntegrationTest::ignore))
                .filteredOn(settled -> settled.id().equals(id))
                .extracting(ActionStore.Settled::reason)
                .containsExactly(ActionStopReason.WITHDRAWN);
    }

    /** Its attempt will not send, so a caller that took the running action for its own request would lose it. */
    @Test
    void shouldSayThatNothingWasTakenWhileAWithdrawnActionStillRuns() {
        String key = "withdraw:" + UUID.randomUUID();
        var ends = Set.of(ActionState.CANCELLED);
        UUID id = actions.enqueue(notice(key, key, "first"));
        var claim = claimOwn(List.of(id)).getFirst();
        withdraw(key);

        assertThatThrownBy(() -> actions.enqueue(notice(key, key, "second")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("Nothing was enqueued");
        assertThat(revisions.enqueueAgain(notice(key, key, "second"), Duration.ZERO, ends))
                .isEmpty();
        store.settle(claim, new ActionResult.NotWritten(Duration.ZERO), ActionStoreIntegrationTest::ignore);

        assertThat(revisions.enqueueAgain(notice(key, key, "second"), Duration.ZERO, ends))
                .contains(id);
        assertThat(wanted(id)).isEqualTo("PRESENT");
        assertThat(row(id)).containsEntry("state", "ADMITTED").containsEntry("payload", "{\"n\": \"second\"}");
    }

    @Test
    void shouldRefuseInDatabaseToStartOrRestoreAWithdrawnAction() {
        String key = "withdraw:" + UUID.randomUUID();
        UUID id = actions.enqueue(notice(key, key, "first"));
        assertRefused("23514", "UPDATE agent_action SET wanted = 'NOT_SENT' WHERE id = ?", id);
        claimOwn(List.of(id));
        withdraw(key);

        assertRefused("55000", "UPDATE agent_action SET wanted = 'PRESENT' WHERE id = ?", id);
        assertRefused("23514", "UPDATE agent_action SET write_started_at = now() WHERE id = ?", id);
        assertRefused("23514", """
                UPDATE agent_action SET state = 'UNCERTAIN', stop_reason = 'WRITE_UNCONFIRMED', seen = 'UNKNOWN',
                       payload = NULL, leased_until = NULL, ended_at = now() WHERE id = ?
                """, id);
        expireLease(id);
        assertRefused(
                "55000",
                "UPDATE agent_action SET lease_epoch = lease_epoch + 1, attempts = attempts + 1,"
                        + " leased_until = now() + interval '1 minute' WHERE id = ?",
                id);
    }

    private void assertRefused(String state, String sql, UUID id) {
        assertThatThrownBy(() -> jdbc.update(sql, id))
                .as(sql)
                .isInstanceOfSatisfying(
                        DataAccessException.class,
                        refused -> assertThat(sqlState(refused)).isEqualTo(state));
    }

    /** Whoever has the action first decides: the write does not start, or the withdrawal says that it may have. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNeverSayNotSentWhenAWithdrawalMeetsTheStartOfTheWrite(boolean withdrawalFirst) {
        String key = "withdraw:" + UUID.randomUUID();
        UUID id = actions.enqueue(notice(key, key, "first"));
        var claim = claimOwn(List.of(id)).getFirst();
        Tx<Withdrawal> withdrawal = Tx.stopping(() -> withdraw(key), "AS \"mayHaveWritten\"");
        Tx<Boolean> start = Tx.stopping(
                () -> {
                    try {
                        return store.beginWrite(claim, MARGIN, () -> true, () -> true);
                    } catch (ActionStore.SourceWithdrawn stopped) {
                        return false;
                    }
                },
                "SELECT wanted FROM agent_action");

        if (withdrawalFirst) {
            var met = meetings.meet(withdrawal, start);
            assertThat(met.secondWaited()).isTrue();
            assertThat(met.first()).isEqualTo(Withdrawal.WILL_STOP);
            assertThat(met.second()).as("the write started").isFalse();
            assertThat(row(id)).containsEntry("write_started_at", null);
        } else {
            var met = meetings.meet(start, withdrawal);
            assertThat(met.secondWaited()).isTrue();
            assertThat(met.first()).as("the write started").isTrue();
            assertThat(met.second()).isEqualTo(Withdrawal.MAY_HAVE_BEEN_SENT);
            assertThat(wanted(id)).isEqualTo("PRESENT");
        }
        store.settle(claim, new ActionResult.Done(null), ActionStoreIntegrationTest::ignore);
    }

    private Withdrawal withdraw(String lane) {
        return Objects.requireNonNull(transaction().<Withdrawal>execute(status -> actions.withdraw(workspace(), lane)));
    }

    private TransactionTemplate transaction() {
        return new TransactionTemplate(transactionManager);
    }

    private @Nullable String wanted(UUID id) {
        return jdbc.queryForObject("SELECT wanted FROM agent_action WHERE id = ?", String.class, id);
    }

    /** The lane goes by id, and a repeated message keeps its id. */
    @Test
    void shouldRunARepeatedActionBeforeTheOnesThatWaitInItsLane() {
        String lane = "again-lane:" + UUID.randomUUID();
        UUID repeated = actions.enqueue(notice(lane + ":1", lane, "first"));
        store.settle(
                claimOwn(List.of(repeated)).getFirst(),
                new ActionResult.Failed(ActionStopReason.REJECTED),
                ActionStoreIntegrationTest::ignore);
        UUID waiting = actions.enqueue(notice(lane + ":2", lane, "waits"));

        revisions.enqueueAgain(notice(lane + ":1", lane, "second"), Duration.ZERO, Set.of(ActionState.FAILED));

        var ids = List.of(repeated, waiting);
        var head = claimOwn(ids);
        assertThat(head).extracting(ActionStore.Claim::id).containsExactly(repeated);
        store.settle(head.getFirst(), new ActionResult.Done("ref"), ActionStoreIntegrationTest::ignore);
        assertThat(claimOwn(ids)).extracting(ActionStore.Claim::id).containsExactly(waiting);
    }

    /** A copy on reviewed work has its own records, and nobody can look for an email. */
    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport#kinds")
    void shouldRefuseInDatabaseANewRevisionThatNoLookCanMakeSafe(ActionKind kind) {
        boolean ownRecords =
                Set.of(FeedbackSendAdapter.KIND, ThreadMessageAdapter.KIND).contains(kind);
        String again =
                "UPDATE agent_action SET state = 'ADMITTED', wanted_revision = wanted_revision + %d, attempts = 0,"
                        + " payload = '{}', ended_at = NULL, stop_reason = NULL, write_started_at = NULL WHERE id = ?";
        for (boolean started : new boolean[] {false, true}) {
            UUID id = lostLease(kind, null, started, 3);
            jdbc.update("""
                    UPDATE agent_action SET state = CASE WHEN ? THEN 'UNCERTAIN' ELSE 'FAILED' END, payload = NULL,
                        stop_reason = CASE WHEN ? THEN 'LEASE_LOST_AFTER_WRITE' ELSE 'REJECTED' END,
                        leased_until = NULL, ended_at = now() WHERE id = ?""", started, started, id);

            assertThatThrownBy(() -> jdbc.update(again.formatted(0), id)).hasMessageContaining("action is immutable");
            if (ownRecords || (started && kind.equals(EmailAdapter.KIND)))
                assertThatThrownBy(() -> jdbc.update(again.formatted(1), id))
                        .hasMessageContaining("takes no new revision");
            else assertThat(jdbc.update(again.formatted(1), id)).isEqualTo(1);
            jdbc.update("DELETE FROM agent_action WHERE id = ?", id);
        }
    }

    @Test
    void shouldNeverChangeAPayloadOrTheIdentityOfAnAction() {
        UUID id = actions.enqueue(request("lane:" + UUID.randomUUID(), "key:" + UUID.randomUUID(), null, 3));

        assertThatThrownBy(() -> jdbc.update("UPDATE agent_action SET payload = '{\"n\":2}' WHERE id = ?", id))
                .hasMessageContaining("payload changes only to erase role-notice identities");
        assertThatThrownBy(() -> jdbc.update("UPDATE agent_action SET lane_key = 'other' WHERE id = ?", id))
                .hasMessageContaining("identity is immutable");
    }

    @ParameterizedTest
    @EnumSource(ActionState.class)
    void shouldMoveAnActionInAnyStateOnlyFromAnUnclaimedAccountToTheAccountThatClaimsIt(ActionState state) {
        long unclaimed = account("UNCLAIMED");
        long claimed = account("ACTIVE");
        UUID id = inState(state, unclaimed);
        var before = jdbc.queryForMap("SELECT * FROM agent_action WHERE id = ?", id);
        String move = "UPDATE agent_action SET subject_account_id = ? WHERE id = ?";

        assertThatThrownBy(() -> jdbc.update(move, account("UNCLAIMED"), id)).hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.update(move, account("DELETING"), id)).hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.update(move, null, id)).hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE agent_action SET subject_account_id = ?, lane_key = 'other' WHERE id = ?", claimed, id))
                .hasMessageContaining("immutable");

        assertThat(jdbc.update(move, claimed, id)).isOne();

        before.put("subject_account_id", claimed);
        assertThat(jdbc.queryForMap("SELECT * FROM agent_action WHERE id = ?", id))
                .isEqualTo(before);
        assertThatThrownBy(() -> jdbc.update(move, unclaimed, id)).hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.update(move, account("ACTIVE"), id)).hasMessageContaining("immutable");
    }

    @Test
    void shouldKeepTheKeysOfEveryActionThroughTwoJoinsAndStillFindItByItsKeyAfterBothAccountsAreGone() {
        long claimed = account("ACTIVE");
        long first = account("UNCLAIMED");
        long second = account("UNCLAIMED");
        UUID started = inState(ActionState.UNCERTAIN, first);
        UUID waiting = inState(ActionState.ADMITTED, second);
        var startedBefore = jdbc.queryForMap("SELECT * FROM agent_action WHERE id = ?", started);
        var waitingBefore = jdbc.queryForMap("SELECT * FROM agent_action WHERE id = ?", waiting);

        join(claimed, first);
        join(claimed, second);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM account WHERE id IN (?, ?)", Long.class, first, second))
                .isZero();
        startedBefore.put("subject_account_id", claimed);
        waitingBefore.put("subject_account_id", claimed);
        assertThat(jdbc.queryForMap("SELECT * FROM agent_action WHERE id = ?", started))
                .isEqualTo(startedBefore);
        assertThat(jdbc.queryForMap("SELECT * FROM agent_action WHERE id = ?", waiting))
                .isEqualTo(waitingBefore);
        // A send of the same effect finds the action by its original key, and queues no second one.
        assertThat(actions.enqueue(
                        request(text(startedBefore, "lane_key"), text(startedBefore, "idempotency_key"), null, 3)))
                .isEqualTo(started);
        assertThat(actions.enqueue(
                        request(text(waitingBefore, "lane_key"), text(waitingBefore, "idempotency_key"), null, 3)))
                .isEqualTo(waiting);
        // A claimed account is never the source of a join, so no later change moves the action again.
        long other = account("ACTIVE");
        assertThatThrownBy(() ->
                        jdbc.update("UPDATE agent_action SET subject_account_id = ? WHERE id = ?", other, started))
                .hasMessageContaining("immutable");
    }

    @Test
    void shouldReadTheCurrentSubjectOnlyInTheWorkspaceOfTheActionAfterAJoin() {
        long claimed = account("ACTIVE");
        long unclaimed = account("UNCLAIMED");
        long ws = workspace();
        String key = "notice:" + UUID.randomUUID();
        UUID id = actions.enqueue(ActionRequest.keyedByIdempotency(
                SlackMessageAdapter.NOTICE,
                ws,
                key,
                key,
                JsonNodeFactory.instance.objectNode(),
                new ActionRequest.Options(unclaimed, 3, null, null, new RestoreScope.SourceTime(Instant.EPOCH))));
        assertThat(actions.subjectAccount(ws, id)).contains(unclaimed);
        join(claimed, unclaimed);
        assertThat(actions.subjectAccount(ws, id)).contains(claimed);
        assertThat(actions.subjectAccount(ws + 1, id)).isEmpty();
    }

    @Test
    void shouldLetASendThatRunsDuringAJoinSettleOnTheMovedAction() {
        long claimed = account("ACTIVE");
        long unclaimed = account("UNCLAIMED");
        UUID id = actions.enqueue(request("lane:" + UUID.randomUUID(), "key:" + UUID.randomUUID(), unclaimed, 3));
        var claim = claimOwn(List.of(id)).getFirst();
        assertThat(store.beginWrite(claim, MARGIN, () -> true, () -> true)).isTrue();

        join(claimed, unclaimed);

        assertThat(store.settle(claim, new ActionResult.Done("ref"), ActionStoreIntegrationTest::ignore))
                .isPresent();
        assertThat(jdbc.queryForMap("SELECT state, subject_account_id FROM agent_action WHERE id = ?", id))
                .containsEntry("state", "DONE")
                .containsEntry("subject_account_id", claimed);
    }

    @Test
    void shouldKeepTheRestoreOutcomeOfAPendingActionThroughAJoin() {
        long claimed = account("ACTIVE");
        long unclaimed = account("UNCLAIMED");
        UUID id = actions.enqueue(request("lane:" + UUID.randomUUID(), "key:" + UUID.randomUUID(), unclaimed, 3));
        try {
            holdForRestore(id);
            var before = jdbc.queryForMap("SELECT * FROM agent_action WHERE id = ?", id);

            join(claimed, unclaimed);

            before.put("subject_account_id", claimed);
            assertThat(jdbc.queryForMap("SELECT * FROM agent_action WHERE id = ?", id))
                    .isEqualTo(before)
                    .containsEntry("restore_outcome", "PENDING");
        } finally {
            // The barrier lift counts every pending row, so no test leaves one.
            jdbc.update("DELETE FROM agent_action WHERE id = ?", id);
        }
    }

    private static String text(Map<String, @Nullable Object> row, String column) {
        return (String) Objects.requireNonNull(row.get(column));
    }

    private void join(long claimed, long unclaimed) {
        transaction().executeWithoutResult(status -> {
            actions.absorbAccount(claimed, unclaimed);
            jdbc.update("DELETE FROM account WHERE id = ?", unclaimed);
        });
    }

    private long account(String status) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO account(display_name, status) VALUES ('Outbox subject', ?) RETURNING id",
                Long.class,
                status));
    }

    /** An action in the given state, reached the way the server reaches it. */
    private UUID inState(ActionState state, @Nullable Long subject) {
        String key = "walk:" + UUID.randomUUID();
        UUID id = actions.enqueue(request(key, key, subject, 3));
        if (state == ActionState.ADMITTED) return id;
        var claim = claimOwn(List.of(id)).getFirst();
        @Nullable
        ActionResult result = switch (state) {
            case DONE -> new ActionResult.Done(null);
            case UNCERTAIN -> new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED);
            case FAILED -> new ActionResult.Failed(ActionStopReason.REJECTED);
            case CANCELLED -> new ActionResult.Cancelled(ActionStopReason.SILENCED);
            default -> null;
        };
        if (result != null) store.settle(claim, result, ActionStoreIntegrationTest::ignore);
        return id;
    }

    /** The write that moves an action to the state, with the columns the target state needs. */
    private static String transition(ActionState to) {
        return switch (to) {
            case ADMITTED ->
                "UPDATE agent_action SET state = 'ADMITTED', leased_until = NULL, readback_ref = ? WHERE id = ?";
            case EXECUTING ->
                "UPDATE agent_action SET state = 'EXECUTING', leased_until = now() + interval '1 minute',"
                        + " readback_ref = ? WHERE id = ?";
            case DONE, UNCERTAIN, FAILED, CANCELLED ->
                "UPDATE agent_action SET state = '" + to + "', seen = '"
                        + (to == ActionState.DONE ? "PRESENT" : to == ActionState.UNCERTAIN ? "UNKNOWN" : "NOTHING")
                        + "', stop_reason = '"
                        + (to == ActionState.DONE ? "COMPLETED" : "REJECTED")
                        + "', ended_at = now(), payload = NULL, leased_until = NULL, readback_ref = ? WHERE id = ?";
        };
    }

    private List<ActionStore.Claim> claimOwn(List<UUID> ids) {
        // Other tests leave due actions behind; take enough to reach ours, then release the rest at once.
        var claimed = new ArrayList<ActionStore.Claim>();
        for (ActionStore.Claim claim : store.claim(1000, LEASE, admission())) {
            if (ids.contains(claim.id())) claimed.add(claim);
            else
                store.settle(
                        claim,
                        new ActionResult.Cancelled(ActionStopReason.SILENCED),
                        ActionStoreIntegrationTest::ignore);
        }
        return claimed;
    }

    private static @Nullable String sqlState(DataAccessException refused) {
        return refused.getMostSpecificCause() instanceof SQLException sql ? sql.getSQLState() : null;
    }

    private ActionAdmission admission() {
        return ActionTestSupport.untyped();
    }

    private static void ignore(ActionEnded ended) {}

    /** Ends every stale action, as one reaper run does. */
    private List<ActionStore.Settled> endStale(ActionOwners owners) {
        var ended = new ArrayList<ActionStore.Settled>();
        for (UUID id : store.findStale(1000, admission()))
            store.endStale(id, admission(), owners).ifPresent(ended::add);
        return ended;
    }

    private static @Nullable String operationName(ActionKind kind) {
        var operation = fixtureOperation(kind);
        return operation == null ? null : operation.name();
    }

    /** An action of the kind whose first attempt lost its lease, in its own lane, with or without a started write. */
    private UUID lostLease(ActionKind kind, @Nullable Instant expires, boolean writeStarted, int maxAttempts) {
        String key = "lost:" + UUID.randomUUID();
        var claim = store.start(
                        ActionRequest.keyedByIdempotency(
                                kind,
                                kind.instanceLevel() ? null : workspace(),
                                key,
                                key,
                                JsonNodeFactory.instance.objectNode().put("n", 1),
                                new ActionRequest.Options(
                                        null, maxAttempts, expires, null, fixtureScope(kind), fixtureOperation(kind))),
                        LEASE)
                .orElseThrow();
        if (writeStarted)
            assertThat(store.beginWrite(claim, MARGIN, () -> true, () -> true)).isTrue();
        expireLease(claim.id());
        return claim.id();
    }

    /** A workspace for the kinds that belong to one. */
    private long workspace() {
        // Its slug is reserved on insert, so the row is added once rather than upserted.
        Long existing =
                jdbc.queryForObject("SELECT count(*) FROM workspace WHERE id = ?", Long.class, LOST_LEASE_WORKSPACE);
        if (existing == null || existing == 0)
            jdbc.update(
                    """
                    INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
                    VALUES (?, ?, 'Lost leases', ?, 'ORG', 'ACTIVE')
                    """,
                    LOST_LEASE_WORKSPACE,
                    "lost-leases-" + LOST_LEASE_WORKSPACE,
                    "lost-leases-" + LOST_LEASE_WORKSPACE);
        return LOST_LEASE_WORKSPACE;
    }

    private void expireLease(UUID id) {
        jdbc.update("UPDATE agent_action SET leased_until = now() - interval '1 second' WHERE id = ?", id);
    }

    private Map<String, @Nullable Object> row(UUID id) {
        return jdbc.queryForMap(
                "SELECT state, stop_reason, seen, readback_ref, payload::text AS payload, attempts, write_started_at,"
                        + " expires_at, next_attempt_at FROM agent_action WHERE id = ?",
                id);
    }

    private ActionRequest notice(String key, String lane, String n) {
        return ActionRequest.keyedByIdempotency(
                SlackMessageAdapter.NOTICE,
                workspace(),
                lane,
                key,
                JsonNodeFactory.instance.objectNode().put("n", n),
                new ActionRequest.Options(null, 3, null, null, new RestoreScope.SourceTime(Instant.EPOCH)));
    }

    private static ActionRequest removingIssue(String key, Instant expires) {
        return new ActionRequest(
                IssueActions.KIND,
                null,
                key,
                key,
                "v0:" + key,
                JsonNodeFactory.instance.objectNode().put("n", 1),
                null,
                3,
                expires,
                null,
                RestoreScope.NotNeeded.INSTANCE,
                Wanted.GONE,
                null);
    }

    private static ActionRequest fileIssue(String key, int maxAttempts) {
        return ActionRequest.keyedByIdempotency(
                IssueActions.KIND,
                null,
                key,
                key,
                JsonNodeFactory.instance.objectNode().put("n", 1),
                new ActionRequest.Options(null, maxAttempts, null, null, new RestoreScope.SourceTime(Instant.EPOCH)));
    }

    private static ActionRequest request(String lane, String key, @Nullable Long subject, int maxAttempts) {
        return ActionRequest.keyedByIdempotency(
                EmailAdapter.KIND,
                null,
                lane,
                key,
                JsonNodeFactory.instance.objectNode().put("n", 1),
                new ActionRequest.Options(subject, maxAttempts, null, null, RestoreScope.NotNeeded.INSTANCE));
    }
}
