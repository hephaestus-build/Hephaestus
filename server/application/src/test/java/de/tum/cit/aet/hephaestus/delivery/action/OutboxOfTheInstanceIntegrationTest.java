package de.tum.cit.aet.hephaestus.delivery.action;

import static de.tum.cit.aet.hephaestus.delivery.action.ActionStoreIntegrationTest.LEASE;
import static de.tum.cit.aet.hephaestus.delivery.action.ActionStoreIntegrationTest.MARGIN;
import static de.tum.cit.aet.hephaestus.delivery.action.ActionStoreIntegrationTest.holdForRestore;
import static de.tum.cit.aet.hephaestus.delivery.action.ActionStoreIntegrationTest.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/** What the outbox does while a migration runs, and the last email of the instance, which its operator reads. */
@Isolated("a migration stops the actions of the whole instance, and it has one last email")
class OutboxOfTheInstanceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ActionStore store;

    @Autowired
    private AgentActions actions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ApplicationContext context;

    @Test
    void shouldTakeNoActionWhileAMigrationRunsAndTakeItOnceTheMigrationEnds() throws Exception {
        String lane = "barrier:" + UUID.randomUUID();
        UUID queued = actions.enqueue(request(lane, lane + ":queued", null, 3));
        String started = "barrier-now:" + UUID.randomUUID();

        try (var _ = RunningMigration.start(dataSource)) {
            assertThat(store.claim(1000, LEASE, ActionTestSupport.untyped())).isEmpty();
            assertThat(store.claim(queued, LEASE, ActionTestSupport.untyped())).isEmpty();
            assertThatThrownBy(() -> store.start(request(started, started, null, 1), LEASE))
                    .isInstanceOf(MaintenanceInProgressException.class);
            assertThatThrownBy(() -> executor().runNow(request(started, started, null, 1)))
                    .as("a caller that waits for the result hears that Hephaestus is updating")
                    .isInstanceOf(MaintenanceInProgressException.class);
        }

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE idempotency_key = ?", Long.class, started))
                .isZero();
        assertThat(store.claim(queued, LEASE, ActionTestSupport.untyped()))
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
            var migration = CompletableFuture.runAsync(
                    () -> {
                        try (var _ = RunningMigration.start(dataSource)) {
                            // The migration got its turn.
                        } catch (SQLException e) {
                            throw new IllegalStateException(e);
                        }
                    },
                    Thread::startVirtualThread);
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
        var claim = store.claim(id, LEASE, ActionTestSupport.untyped()).orElseThrow();

        try (var _ = RunningMigration.start(dataSource)) {
            assertThat(store.beginWrite(claim, MARGIN, () -> true, () -> true)).isTrue();
            assertThat(store.settle(claim, new ActionResult.Done("in-flight"), ActionStoreIntegrationTest::ignore))
                    .isPresent();
        }
    }

    @Test
    void shouldReadTheLastAttemptWithoutWhatWasWithheldOrHeldByARestore() {
        settledEmail(new ActionResult.Done("ref"));
        assertThat(actions.lastAttempt(ActionKind.EMAIL))
                .map(LastAttempt::state)
                .contains(ActionState.DONE);

        settledEmail(new ActionResult.Cancelled(ActionStopReason.EXPIRED));
        settledEmail(new ActionResult.Cancelled(ActionStopReason.SILENCED));
        UUID stopped = settledEmail(new ActionResult.Retry(Duration.ofHours(1)));
        holdForRestore(jdbc, stopped);
        assertThat(context.getBean(RestoreCheckStore.class).suppress(stopped, ActionStoreIntegrationTest::ignore))
                .isPresent();
        assertThat(row(stopped)).containsEntry("stop_reason", "RESTORE_UNPROVEN");
        assertThat(actions.lastAttempt(ActionKind.EMAIL))
                .as("none of these reached the provider")
                .map(LastAttempt::state)
                .contains(ActionState.DONE);

        UUID waiting = settledEmail(new ActionResult.Retry(Duration.ofHours(1)));
        var failed = actions.lastAttempt(ActionKind.EMAIL).orElseThrow();
        assertThat(failed.state()).isEqualTo(ActionState.ADMITTED);
        assertThat(failed.waitingForRetry()).isPositive();
        try {
            holdForRestore(jdbc, waiting);
            var held = actions.lastAttempt(ActionKind.EMAIL).orElseThrow();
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
        var again = store.claim(failed, LEASE, ActionTestSupport.untyped()).orElseThrow();
        store.settle(again, new ActionResult.Cancelled(reason), ActionStoreIntegrationTest::ignore);

        assertThat(actions.lastAttempt(ActionKind.EMAIL))
                .map(LastAttempt::state)
                .contains(ActionState.CANCELLED);
    }

    private UUID settledEmail(ActionResult result) {
        UUID id = actions.enqueue(request("lane:" + UUID.randomUUID(), "key:" + UUID.randomUUID(), null, 3));
        var claim = store.claim(id, LEASE, ActionTestSupport.untyped()).orElseThrow();
        store.settle(claim, result, ActionStoreIntegrationTest::ignore);
        return id;
    }

    private ActionExecutor executor() {
        return new ActionExecutor(
                store,
                context.getBean(ObjectMapper.class),
                context.getBean(WorkspaceSummaryQuery.class),
                List.copyOf(context.getBeansOfType(ActionAdapter.class).values()),
                new SimpleMeterRegistry());
    }

    private Map<String, @Nullable Object> row(UUID id) {
        return jdbc.queryForMap("SELECT state, stop_reason FROM agent_action WHERE id = ?", id);
    }
}
