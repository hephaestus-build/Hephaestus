package de.tum.cit.aet.hephaestus.context.commands.action;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.DrillSummary;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TwoOrganizations;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * The failover drill (#5026): the database is lost and comes back while the outbox writes to a provider. With a
 * synchronous standby, every commit that the server saw survives the failover, so the drill loses the database for a
 * while and gives the same data back. No write repeats, and no receipt is lost: the next attempt reads back.
 *
 * <p>The outage refuses every connection of the application role and ends the open ones, as a lost primary does. It
 * writes {@code build/failover-drill/summary.txt}.
 */
class FailoverDrillIntegrationTest extends BaseIntegrationTest {

    @RegisterExtension
    static final DrillSummary SUMMARY = new DrillSummary("failover-drill");

    @Autowired
    private ActionStore store;

    @Autowired
    private AgentActions actions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationContext context;

    /** What the provider holds: one entry per write, by the action that wrote it. */
    private final Map<UUID, AtomicInteger> provider = new ConcurrentHashMap<>();

    /** A provider with readback, such as a message found by its marker. */
    private ActionAdapter readingBack(Runnable afterWrite) {
        return ActionTestSupport.adapter(SlackMessageAdapter.NOTICE, attempt -> {
            if (attempt.writeStarted()) {
                AtomicInteger written = provider.get(attempt.id());
                return written == null ? new ActionResult.Retry(Duration.ZERO) : new ActionResult.Done("found");
            }
            if (!attempt.fence().beginWrite()) return new ActionResult.Abandoned();
            provider.computeIfAbsent(attempt.id(), id -> new AtomicInteger()).incrementAndGet();
            afterWrite.run();
            return new ActionResult.Done("written");
        });
    }

    @AfterEach
    void restoreTheDatabase() throws SQLException {
        recover();
    }

    @UnboundEntryPoint
    @Test
    void shouldRepeatNoWriteAndLoseNoReceiptWhenThePrimaryIsLostBetweenSendAndReceipt() throws SQLException {
        String lane = "failover:" + UUID.randomUUID();
        UUID id = enqueue(lane);
        var lost = new boolean[1];
        var executor = ActionTestSupport.withAdapter(context, readingBack(() -> {
            try {
                outage(true);
                lost[0] = !canLogIn();
            } catch (SQLException failed) {
                throw new IllegalStateException(failed);
            }
        }));

        fixtureSql.first().bind().run(() -> ActionTestSupport.runLane(executor, jdbc, lane));
        assertThat(lost[0]).as("the outage refused the application role").isTrue();
        recover();

        assertThat(state(id)).as("the receipt did not commit").isEqualTo("EXECUTING");
        ActionTestSupport.expireLease(jdbc, lane);
        // The executor's own claim takes the expired action again, as a replica does after the failover. Its claim
        // spans
        // every lane of the shared database, so the live actions that other tests left wait meanwhile.
        var aside = jdbc.queryForList(
                "SELECT id, next_attempt_at, leased_until FROM agent_action WHERE ended_at IS NULL AND id <> ?", id);
        var scheduled = TwoOrganizations.visitedBy(executor, fixtureSql.first());
        try {
            jdbc.update(
                    "UPDATE agent_action SET next_attempt_at = now() + interval '1 day',"
                            + " leased_until = CASE WHEN state = 'EXECUTING' THEN now() + interval '1 day' ELSE leased_until END"
                            + " WHERE ended_at IS NULL AND id <> ?",
                    id);
            await().pollInSameThread().atMost(Duration.ofSeconds(30)).until(() -> {
                scheduled.runDue();
                executor.awaitIdle(ActionExecutor.LEASE);
                return "DONE".equals(state(id));
            });
        } finally {
            jdbc.batchUpdate(
                    "UPDATE agent_action SET next_attempt_at = ?, leased_until = ? WHERE id = ?",
                    aside.stream()
                            .map(row ->
                                    new Object[] {row.get("next_attempt_at"), row.get("leased_until"), row.get("id")})
                            .toList());
        }

        assertThat(state(id)).isEqualTo("DONE");
        assertThat(jdbc.queryForObject("SELECT readback_ref FROM agent_action WHERE id = ?", String.class, id))
                .isEqualTo("found");
        int writes = provider.getOrDefault(id, new AtomicInteger()).get();
        assertThat(writes).isEqualTo(1);
        SUMMARY.signal("failover.provider.writes", Integer.toString(writes));
    }

    @Test
    void shouldCallNoProviderWhenTheDatabaseIsLostBeforeTheWriteMarkerCommits() throws SQLException {
        String lane = "failover:" + UUID.randomUUID();
        UUID id = enqueue(lane);
        var cut = new boolean[1];
        var fenced = new boolean[1];
        var executor = ActionTestSupport.withAdapter(
                context, ActionTestSupport.adapter(SlackMessageAdapter.NOTICE, attempt -> {
                    try {
                        outage(true);
                        cut[0] = !canLogIn();
                    } catch (SQLException failed) {
                        throw new IllegalStateException(failed);
                    }
                    fenced[0] = true;
                    boolean admitted;
                    try {
                        admitted = attempt.fence().beginWrite();
                    } catch (RuntimeException refused) {
                        admitted = false;
                    }
                    if (!admitted) return new ActionResult.Abandoned();
                    provider.computeIfAbsent(attempt.id(), key -> new AtomicInteger())
                            .incrementAndGet();
                    return new ActionResult.Done(null);
                }));

        ActionTestSupport.runLane(executor, jdbc, lane);
        recover();

        assertThat(cut[0]).as("the outage refused the application role").isTrue();
        assertThat(fenced[0]).as("the attempt reached its write fence").isTrue();
        assertThat(provider).doesNotContainKey(id);
        assertThat(jdbc.queryForObject(
                        "SELECT write_started_at IS NULL FROM agent_action WHERE id = ?", Boolean.class, id))
                .isTrue();
    }

    @Test
    void shouldRecordNothingFromAnOldHolderAfterAnotherReplicaTookTheActionAgain() {
        String lane = "failover:" + UUID.randomUUID();
        UUID id = enqueue(lane);
        var old = ActionTestSupport.claim(jdbc, lane).orElseThrow();
        ActionTestSupport.expireLease(jdbc, lane);
        var replacement = ActionTestSupport.claim(jdbc, lane).orElseThrow();
        assertThat(replacement.epoch()).isGreaterThan(old.epoch());

        // The old holder reports while the replacement still holds the action.
        assertThat(store.settle(old, new ActionResult.Failed(ActionStopReason.REJECTED), ended -> {}))
                .isEmpty();
        assertThat(state(id)).isEqualTo("EXECUTING");

        assertThat(store.settle(replacement, new ActionResult.Done("found"), ended -> {}))
                .isPresent();
        assertThat(state(id)).isEqualTo("DONE");
    }

    /**
     * Refuses every new connection of the application role and ends its open ones, or allows them again. It runs as the
     * administrator, on a connection of its own.
     */
    private void recover() throws SQLException {
        outage(false);
        // The pool still holds the connections that the outage ended; each one fails once, then is replaced.
        await().atMost(Duration.ofSeconds(30))
                .ignoreExceptions()
                .until(() -> Integer.valueOf(1).equals(jdbc.queryForObject("SELECT 1", Integer.class)));
    }

    /** Whether the application role may log in, read as the administrator. */
    private static boolean canLogIn() throws SQLException {
        var admin = PostgreSQLTestContainer.administrator();
        try (var connection = DriverManager.getConnection(admin.jdbcUrl(), admin.username(), admin.password());
                var statement = connection.prepareStatement("SELECT rolcanlogin FROM pg_roles WHERE rolname = ?")) {
            statement.setString(1, PostgreSQLTestContainer.APP_USER);
            try (var result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }

    private static void outage(boolean lost) throws SQLException {
        var admin = PostgreSQLTestContainer.administrator();
        try (var connection = DriverManager.getConnection(admin.jdbcUrl(), admin.username(), admin.password());
                var statement = connection.createStatement()) {
            statement.execute("ALTER ROLE " + PostgreSQLTestContainer.APP_USER + (lost ? " NOLOGIN" : " LOGIN"));
            if (lost)
                statement.execute("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE usename = '"
                        + PostgreSQLTestContainer.APP_USER + "' AND pid <> pg_backend_pid()");
        }
    }

    private UUID enqueue(String lane) {
        long workspace = 997965L;
        jdbc.update("""
 INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
 SELECT id, 'drill-notices', 'Drill', 'drill-notices', 'ORG', 'ACTIVE' FROM (VALUES (?::bigint)) AS drill(id)
 WHERE NOT EXISTS (SELECT FROM workspace w WHERE w.id = drill.id)
 """, workspace);
        return fixtureSql
                .asCaller(actions)
                .enqueue(ActionRequest.keyedByIdempotency(
                        SlackMessageAdapter.NOTICE,
                        workspace,
                        lane,
                        lane + ":" + UUID.randomUUID(),
                        JsonNodeFactory.instance.objectNode(),
                        new ActionRequest.Options(null, 3, null, null, new RestoreScope.SourceTime(Instant.now()))));
    }

    private @Nullable String state(UUID id) {
        return jdbc.queryForObject("SELECT state FROM agent_action WHERE id = ?", String.class, id);
    }
}
