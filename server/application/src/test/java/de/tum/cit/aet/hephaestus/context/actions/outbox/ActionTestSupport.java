package de.tum.cit.aet.hephaestus.context.actions.outbox;

import de.tum.cit.aet.hephaestus.context.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.actions.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.actions.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.context.actions.spi.SendPermission;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionTools;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionDispatcher;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelJoinActions;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailAdapter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.converter.TypedArgumentConverter;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** Runs the outbox in a test. */
public final class ActionTestSupport {
    private ActionTestSupport() {}

    public static ActionKind integrationKind(ApplicationContext context) {
        return context.getBean(IntegrationOutbox.class).kind();
    }

    /**
     * The kind of a comment on reviewed work, whose sends say what they do. No adapter of the server carries it. The
     * outbox still orders the sends of this kind in a lane.
     */
    public static final ActionKind WORK_COMMENT =
            ActionKind.readBack("WORK_COMMENT", "work", RestoreScopeRule.TARGET).withOperation();

    /** The kind of each adapter of the server and {@link #WORK_COMMENT}, for a test that goes through every kind. */
    public static final List<ActionKind> KINDS = List.of(
            EmailAdapter.KIND,
            WORK_COMMENT,
            SlackMessageAdapter.REMOVE,
            SlackMessageAdapter.NOTICE,
            SlackChannelJoinActions.KIND,
            SlackMessageAdapter.CONSENT,
            IntegrationOutbox.KIND);

    /** {@link #KINDS}, as the arguments of a parameterized test. */
    public static List<ActionKind> kinds() {
        return KINDS;
    }

    /** The kind of a stored name. */
    static ActionKind kind(String name) {
        return KINDS.stream()
                .filter(kind -> kind.name().equals(name))
                .findFirst()
                .orElseThrow();
    }

    /**
     * The kind of a name in the arguments of a parameterized test. Without it, JUnit finds {@link ActionKind#unknown} by
     * itself, and every kind of the test is one that nothing carries.
     */
    static final class StoredKind extends TypedArgumentConverter<String, ActionKind> {
        StoredKind() {
            super(String.class, ActionKind.class);
        }

        @Override
        protected ActionKind convert(@Nullable String name) {
            return kind(Objects.requireNonNull(name));
        }
    }

    static RestoreScope fixtureScope(ActionKind kind) {
        return switch (kind.restoreScopeRule()) {
            case SOURCE_TIME -> new RestoreScope.SourceTime(Instant.EPOCH);
            case TARGET -> new RestoreScope.Target("work:" + UUID.randomUUID(), Instant.EPOCH);
            case NOT_NEEDED -> RestoreScope.NotNeeded.INSTANCE;
        };
    }

    /** What an integration action stores when it takes back an earlier one. */
    static ObjectNode undo() {
        var payload = JsonNodeFactory.instance.objectNode();
        payload.putObject("source").put("undo", true);
        return payload;
    }

    /** What a comment on the work does in a test that does not ask for more: it posts. */
    static @Nullable FeedbackSendAction fixtureOperation(ActionKind kind) {
        return kind.equals(WORK_COMMENT) ? FeedbackSendAction.POST : null;
    }

    static RestoreScope fixtureScope(FeedbackSendAction operation) {
        return switch (operation) {
            case POST, READBACK -> fixtureScope(WORK_COMMENT);
            case EDIT, RETRACT -> RestoreScope.NotNeeded.INSTANCE;
        };
    }

    /** Uses the real executor and store with one test-owned provider adapter, including its end callback. */
    public static ActionExecutor withAdapter(ApplicationContext context, ActionAdapter replacement) {
        return new ActionExecutor(
                context.getBean(ActionStore.class),
                context.getBean(ObjectMapper.class),
                context.getBean(Workspaces.class),
                adapters(context, replacement),
                new SimpleMeterRegistry());
    }

    /** The executor of a server that started again: it knows only what the database holds. */
    public static ActionExecutor restarted(ApplicationContext context) {
        return new ActionExecutor(
                context.getBean(ActionStore.class),
                context.getBean(ObjectMapper.class),
                context.getBean(Workspaces.class),
                context.getBean(ActionKinds.class),
                new SimpleMeterRegistry());
    }

    /** @param executor carries out what {@code actions} queues */
    public record Outbox(IntegrationActions actions, ActionExecutor executor) {}

    /** The real outbox of the integrations with one tool of the test in place of the connected ones. */
    public static Outbox outbox(
            ApplicationContext context,
            ConnectionClients clients,
            ActionDispatcher.Provider tool,
            IntegrationActions.Authority authority) {
        var outbox = new IntegrationOutbox(
                context.getBean(AgentActions.class),
                context.getBean(AgentActionRepository.class),
                clients,
                context.getBean(ConnectionTools.class),
                context.getBeanProvider(SendPermission.class).orderedStream().toList(),
                context.getBean(OutboundEgressGuard.class),
                context.getBean(ObjectMapper.class),
                context,
                new StaticListableBeanFactory(Map.of("tool", tool)).getBeanProvider(ActionDispatcher.Provider.class),
                List.of(authority),
                List.of(),
                context.getBean(SyncConnections.class),
                new SimpleMeterRegistry());
        return new Outbox(outbox, withAdapter(context, outbox));
    }

    /** Uses the real restore checks and store with one test-owned provider adapter, including its end callback. */
    public static RestoreChecks restoreChecksWith(ApplicationContext context, ActionAdapter replacement) {
        return new RestoreChecks(
                context.getBean(OrganizationJobs.class),
                context.getBean(RestoreCheckStore.class),
                context.getBean(ObjectMapper.class),
                adapters(context, replacement),
                new SimpleMeterRegistry());
    }

    /** Confirm the current hold in a drill that does not use the admin API. */
    public static boolean confirmBarrier(ApplicationContext context) {
        var heldSince = context.getBean(RestoreBarrier.class).lastHeldSince().orElseThrow();
        return context.getBean(RestoreCheckStore.class).confirm(heldSince, () -> {});
    }

    /** Raises the restore barrier as a restore does. */
    public static Instant raiseBarrier(ApplicationContext context) {
        return context.getBean(RestoreBarrier.class).raise().heldSince();
    }

    /** Each check that waits decides {@code decision}, then an instance admin lifts the barrier raised at {@code heldSince}. */
    public static void liftBarrier(ApplicationContext context, Instant heldSince, CheckResult.Decision decision) {
        var checks = context.getBean(RestoreCheckStore.class);
        checks.claim(10, Duration.ofMinutes(1))
                .forEach(claim -> checks.settle(claim, decision, () -> {}, owners(context)));
        if (!checks.confirm(heldSince, () -> {})) throw new IllegalStateException("A check still waits");
    }

    private static List<ActionAdapter> adapters(ApplicationContext context, ActionAdapter replacement) {
        return Stream.concat(
                        context.getBean(ActionKinds.class).adapters().stream()
                                .filter(adapter -> !adapter.kind().equals(replacement.kind())),
                        Stream.of(replacement))
                .toList();
    }

    /** Applies the real terminal-outcome retention policy. */
    public static void pruneEnded(ApplicationContext context, Duration age) {
        context.getBean(ActionStore.class).deleteEnded(age);
    }

    /**
     * Joins a scheduled run, then runs due actions and waits for their attempts, while holding the same test-only
     * barrier. An EXECUTING row can
     * be an ended attempt waiting for readback, so database state does not say whether a Java call still runs.
     */
    public static void drain(ActionExecutor executor, JdbcTemplate jdbc) {
        Object target = AopTestUtils.getUltimateTargetObject(executor);
        synchronized (target) {
            jdbc.update("UPDATE agent_action SET next_attempt_at = now() WHERE state = 'ADMITTED'");
            for (int run = 0; run < 100; run++) {
                executor.runDue();
                executor.awaitIdle(ActionExecutor.LEASE);
                Long due = jdbc.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE state = 'ADMITTED' AND next_attempt_at <= now()",
                        Long.class);
                if (due == null || due == 0) return;
            }
        }
    }

    /** The lane of the newest action in the workspace whose key starts with {@code keyPrefix}. */
    public static Optional<String> laneOf(JdbcTemplate jdbc, long workspaceId, String keyPrefix) {
        return jdbc
                .query("""
                        SELECT lane_key FROM agent_action WHERE workspace_id = ? AND starts_with(idempotency_key, ?)
                        ORDER BY created_at DESC, id DESC LIMIT 1
                        """, (row, index) -> Objects.requireNonNull(row.getString("lane_key")), workspaceId, keyPrefix)
                .stream()
                .findFirst();
    }

    /**
     * Makes a lane's head due now: an admitted action as if its backoff had passed, and an action that waits to read
     * back as if its wait had ended. A running attempt keeps its lease.
     */
    public static void due(JdbcTemplate jdbc, String laneKey) {
        jdbc.update(
                "UPDATE agent_action SET next_attempt_at = now() - interval '1 second'"
                        + " WHERE lane_key = ? AND state = 'ADMITTED'",
                laneKey);
        jdbc.update(
                "UPDATE agent_action SET leased_until = now() - interval '1 second'"
                        + " WHERE lane_key = ? AND state = 'EXECUTING' AND next_attempt_at > updated_at",
                laneKey);
    }

    /** Runs a due lane head, including lease recovery, with the executor's registered adapter. */
    public static Optional<ActionResult> runLane(ActionExecutor executor, JdbcTemplate jdbc, String laneKey) {
        return claim(jdbc, laneKey).map(executor::run);
    }

    /** The same for an action of any kind that the server carries, also one that only an integration declares. */
    public static Optional<ActionResult> runLane(
            ApplicationContext context, ActionExecutor executor, JdbcTemplate jdbc, String laneKey) {
        return claim(jdbc, laneKey, context.getBean(ActionKinds.class)::of).map(executor::run);
    }

    /**
     * Claims the due head of one lane as the executor would, and carries it out with {@code adapter} in place of the
     * kind's own; the kind's own adapter still learns of an end. Empty when the lane has no due head.
     */
    public static Optional<ActionResult> runLane(
            ActionExecutor executor, JdbcTemplate jdbc, String laneKey, ActionAdapter adapter) {
        return claim(jdbc, laneKey).map(claim -> executor.run(claim, adapter));
    }

    /**
     * Claims one waiting action as the executor would, and returns what carries out its attempt with an adapter in
     * place of the kind's own. Empty when nothing can be claimed.
     */
    public static Optional<Function<ActionAdapter, ActionResult>> claim(
            ApplicationContext context, ActionExecutor executor, UUID id) {
        return context.getBean(ActionStore.class)
                .claim(id, ActionExecutor.LEASE)
                .map(claim -> adapter -> executor.run(claim, adapter));
    }

    /**
     * Claims the due head of one lane as the executor would, and returns the attempt without carrying it out, as if
     * the process that holds it stopped at any point. Its fence uses the store's write transaction.
     */
    public static Optional<ActionAttempt> claimLane(
            JdbcTemplate jdbc, ObjectMapper mapper, String laneKey, ApplicationContext context) {
        var store = context.getBean(ActionStore.class);
        return claim(jdbc, laneKey)
                .map(claim -> new ActionAttempt(
                        claim.id(),
                        claim.workspaceId(),
                        claim.kind(),
                        claim.idempotencyKey(),
                        claim.deliveryKey(),
                        mapper.readTree(claim.payload()),
                        claim.attempts(),
                        claim.epoch(),
                        claim.writeStarted(),
                        MessageRule.begin(claim.writeStarted(), claim.seen()) instanceof MessageRule.Step.LookFirst,
                        claim.readbackRef(),
                        proof -> store.beginWrite(claim, ActionExecutor.WRITE_MARGIN, () -> true, proof),
                        claim.nativeRecipient() == null
                                ? null
                                : mapper.readValue(claim.nativeRecipient(), PersonIdentity.class)));
    }

    /**
     * Records an attempt's result as the executor would, for a test that drove the attempt itself. Each adapter of the
     * kind holds its row before the action is locked, and learns of an end.
     */
    public static void record(ApplicationContext context, ActionAttempt attempt, ActionResult result) {
        var adapters = context.getBeansOfType(ActionAdapter.class).values().stream()
                .filter(adapter -> adapter.kind().equals(attempt.kind()))
                .toList();
        var claim = new ActionStore.Claim(
                attempt.id(),
                attempt.workspaceId(),
                attempt.kind(),
                attempt.idempotencyKey(),
                attempt.deliveryKey(),
                attempt.payload().toString(),
                attempt.attempt(),
                attempt.epoch(),
                attempt.writeStarted(),
                attempt.writeStarted() || attempt.lookFirst() ? Seen.UNKNOWN : Seen.NOTHING,
                attempt.readbackRef(),
                null);
        context.getBean(ActionStore.class).settle(claim, result, new ActionOwners() {
            @Override
            public void hold(ActionRef action) {
                adapters.forEach(adapter -> adapter.holdOwner(action));
            }

            @Override
            public void ended(ActionEnded ended) {
                adapters.forEach(adapter -> adapter.ended(ended));
            }
        });
    }

    /** Settles the test's claimed row through the real check token and transaction. */
    public static Runnable restoreCheck(
            ApplicationContext context, ActionAdapter adapter, ActionCheck check, UUID token, Runnable beforeFollowUp) {
        var store = context.getBean(RestoreCheckStore.class);
        var claim = new RestoreCheckStore.CheckClaim(
                check.id(),
                check.workspaceId(),
                check.kind(),
                check.idempotencyKey(),
                check.deliveryKey(),
                check.payload().toString(),
                check.readbackRef(),
                null,
                check.barrierHeldSince(),
                token,
                1,
                check.mayHaveWritten());
        var result = adapter.check(check);
        var owners = new AdapterOwners(Map.of(adapter.kind(), adapter));
        return () -> {
            switch (result) {
                case CheckResult.WithFollowUp followed ->
                    store.settle(
                            claim,
                            followed.decision(),
                            () -> {
                                beforeFollowUp.run();
                                ((RestoreFollowUp) adapter).apply(check, followed.data());
                            },
                            owners);
                case CheckResult.Decision decision -> store.settle(claim, decision, () -> {}, owners);
            }
        };
    }

    /** Records proof for a restore check whose token the test installed on this action. */
    public static boolean recordRestoreFound(
            ApplicationContext context, ActionAttempt attempt, UUID token, String readbackRef) {
        return recordRestoreDecision(context, attempt, token, new CheckResult.Found(readbackRef));
    }

    /** Settles a restore check of the attempt with this decision, as a restore check worker would. */
    public static boolean recordRestoreDecision(
            ApplicationContext context, ActionAttempt attempt, UUID token, CheckResult.Decision decision) {
        var claim = new RestoreCheckStore.CheckClaim(
                attempt.id(),
                attempt.workspaceId(),
                attempt.kind(),
                attempt.idempotencyKey(),
                attempt.deliveryKey(),
                attempt.payload().toString(),
                null,
                null,
                Instant.now(),
                token,
                1,
                false);
        return context.getBean(RestoreCheckStore.class)
                .settle(claim, decision, () -> {}, owners(context))
                .isPresent();
    }

    /** Ends one pending action as the barrier ends a kind that no provider can prove. */
    public static void suppress(ApplicationContext context, UUID id) {
        context.getBean(RestoreCheckStore.class).suppress(id, owners(context));
    }

    /** Ends one pending check as an instance admin who stops the checks of the barrier raised at {@code heldSince}. */
    public static void stopCheck(ApplicationContext context, UUID id, Instant heldSince) {
        context.getBean(RestoreCheckStore.class).stop(id, heldSince, owners(context));
    }

    /** An adapter that carries out one kind with {@code execute} and decodes any payload. */
    public static ActionAdapter adapter(ActionKind kind, Function<ActionAttempt, ActionResult> execute) {
        return new ActionAdapter() {
            @Override
            public ActionKind kind() {
                return kind;
            }

            @Override
            public void holdOwner(ActionRef action) {}

            @Override
            public void ended(ActionEnded ended) {}

            @Override
            public CheckResult check(ActionCheck check) {
                return new CheckResult.Unknown();
            }

            @Override
            public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
                return true;
            }

            @Override
            public @Nullable ActionStopReason switchedOff(
                    @Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
                return null;
            }

            @Override
            public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
                return InactiveWorkspace.ADAPTER_DECIDES;
            }

            @Override
            public ActionResult execute(ActionAttempt attempt) {
                return execute.apply(attempt);
            }
        };
    }

    /** One adapter for every kind, as the server has. */
    public static List<ActionAdapter> adapters(Function<ActionAttempt, ActionResult> execute) {
        return KINDS.stream().map(kind -> adapter(kind, execute)).toList();
    }

    /** Ends one action that can no longer run, as the executor's reaper would; its kind's adapters learn of the end. */
    public static void endStale(ApplicationContext context, UUID id) {
        context.getBean(ActionStore.class).endStale(id, owners(context));
    }

    /** The domain rows of the context's adapters, as the executor asks for them. */
    static ActionOwners owners(ApplicationContext context) {
        var adapters = new HashMap<ActionKind, ActionAdapter>();
        context.getBean(ActionKinds.class).adapters().forEach(adapter -> adapters.put(adapter.kind(), adapter));
        return new AdapterOwners(adapters);
    }

    /** Ends the lease of a lane's running attempt, as if its process stopped. */
    public static void expireLease(JdbcTemplate jdbc, String laneKey) {
        jdbc.update(
                "UPDATE agent_action SET leased_until = now() - interval '1 second'"
                        + " WHERE lane_key = ? AND state = 'EXECUTING'",
                laneKey);
    }

    static Optional<ActionStore.Claim> claim(JdbcTemplate jdbc, String laneKey) {
        return claim(jdbc, laneKey, ActionTestSupport::kind);
    }

    private static Optional<ActionStore.Claim> claim(
            JdbcTemplate jdbc, String laneKey, Function<String, ActionKind> kinds) {
        var claims = jdbc.query(
                """
                UPDATE agent_action c
                   SET state = 'EXECUTING', lease_epoch = c.lease_epoch + 1, attempts = c.attempts + 1,
                       leased_until = clock_timestamp() + interval '2 minutes', updated_at = clock_timestamp(),
                       next_attempt_at = LEAST(c.next_attempt_at, now())
                 WHERE c.id = (
                   SELECT candidate.id FROM agent_action candidate
                    WHERE candidate.lane_key = ?
                      AND ((candidate.state = 'ADMITTED' AND candidate.next_attempt_at <= clock_timestamp())
                        OR (candidate.state = 'EXECUTING' AND candidate.leased_until <= clock_timestamp()
                            AND candidate.attempts < candidate.max_attempts))
                      AND\s""" + AgentActionRepository.LANE_AVAILABLE + """
                    ORDER BY candidate.id LIMIT 1)
                RETURNING c.id, c.workspace_id, c.kind, c.idempotency_key, c.delivery_key, c.payload::text AS payload, c.attempts,
                          c.lease_epoch, c.write_started_at IS NOT NULL AS write_started, c.seen, c.readback_ref, c.native_recipient::text AS native_recipient
                """,
                (rs, row) -> new ActionStore.Claim(
                        rs.getObject("id", UUID.class),
                        rs.getObject("workspace_id", Long.class),
                        kinds.apply(rs.getString("kind")),
                        rs.getString("idempotency_key"),
                        rs.getString("delivery_key"),
                        rs.getString("payload"),
                        rs.getInt("attempts"),
                        rs.getLong("lease_epoch"),
                        rs.getBoolean("write_started"),
                        Seen.valueOf(rs.getString("seen")),
                        rs.getString("readback_ref"),
                        rs.getString("native_recipient")),
                laneKey);
        return claims.stream().findFirst();
    }
}
