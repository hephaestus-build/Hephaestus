package de.tum.cit.aet.hephaestus.agentruns.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Checks the dispatch, wake, lease and reap decisions for the same rows on PostgreSQL. */
@Isolated("a migration stops the claims of the whole instance")
class AgentRunStartWindowIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String ELAPSE_WINDOW = """
            UPDATE agent_run SET available_at =
                clock_timestamp() - make_interval(secs => start_within_seconds + 1)
            WHERE id = ?
            """;

    private enum QueueState {
        DUE,
        DEFERRED,
        BEHIND_PREDECESSOR,
        PAST_START_WINDOW,
        PAST_DEADLINE
    }

    /** A server run never carries a start window: only its deadline and a deferral hold it back. */
    private enum ServerQueueState {
        DUE,
        DEFERRED,
        PAST_DEADLINE
    }

    @Autowired
    private AgentRuns runs;

    @Autowired
    private AgentRunRepository runRows;

    @Autowired
    private AgentRunTiming timing;

    @Autowired
    private AuthorityGenerations generations;

    @Autowired
    private Members members;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnRepository turnRows;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ApplicationContext beans;

    private long workspace;
    private Conversation conversation;
    private AgentRunRepository ownRuns;
    private AgentRuns uncapped;
    private AgentRunReaper reaper;

    @BeforeEach
    void openConversation() {
        var developer = persistUser("start-window");
        workspace = createWorkspace("start-window", "Start window", "start-window-org", AccountType.ORG, developer)
                .getId();
        conversation = conversations.findOrCreateMain(workspace, accountId(developer));
        ownRuns = AgentRunsFixtures.rowsOf(runRows, jdbc, run -> run.workspaceId() == workspace);
        reaper = AgentRunsFixtures.reaperOf(beans, workspace);
        // Turns that other tests left leased fill the cap of the test profile, and a full cap refuses every subject
        // claim.
        uncapped = AgentRunsFixtures.withoutTurnCap(beans);
    }

    @ParameterizedTest
    @EnumSource(QueueState.class)
    void shouldAgreeOnWhichQueuedTurnsCanStart(QueueState queueState) throws SQLException {
        var predecessors = queueState == QueueState.BEHIND_PREDECESSOR
                ? List.of(ask(conversation).turn())
                : List.<ConversationTurn>of();
        var excluded =
                predecessors.stream().map(this::runOf).map(AgentRunRef::id).toList();
        var turn = ask(conversation).turn();
        var run = runOf(turn);
        try (var _ = lockTurnForReaper(turn)) {
            switch (queueState) {
                case BEHIND_PREDECESSOR, PAST_START_WINDOW -> jdbc.update(ELAPSE_WINDOW, run.id());
                case DEFERRED ->
                    jdbc.update(
                            "UPDATE agent_run SET deferred_until = clock_timestamp() + interval '1 hour' WHERE id = ?",
                            run.id());
                case PAST_DEADLINE ->
                    jdbc.update(
                            "UPDATE agent_run SET deadline = clock_timestamp() - interval '1 minute' WHERE id = ?",
                            run.id());
                case DUE -> {}
            }

            assertStartPaths(turn, AgentRunKind.TURN, queueState == QueueState.DUE, excluded);
            var overdue = ownRuns.findOverdueQueued(AgentRunKind.TURN.name(), List.of(), timing.read());
            if (queueState == QueueState.PAST_START_WINDOW || queueState == QueueState.PAST_DEADLINE) {
                assertThat(overdue).hasValueSatisfying(row -> {
                    assertThat(row.getId()).isEqualTo(run.id());
                    assertThat(row.getPastDeadline()).isEqualTo(queueState == QueueState.PAST_DEADLINE);
                });
            } else {
                assertThat(overdue).isEmpty();
            }
        }

        if (queueState == QueueState.PAST_START_WINDOW) assertEndsWithoutStarting(turn);
        if (queueState == QueueState.PAST_DEADLINE) assertEndsWithoutStarting(turn, AgentRunStopReason.DEADLINE);
        if (queueState == QueueState.BEHIND_PREDECESSOR) {
            reaper.reap();
            assertQueuedWithoutLease(turn);
            try (var _ = lockTurnForReaper(turn)) {
                turns.stop(workspace, predecessors.getFirst().getId());
                assertStartPaths(turn, AgentRunKind.TURN, false, List.of());
            }
            assertEndsWithoutStarting(turn);
        }
    }

    /** A server run has its own start limits; the claim and the reaper's overdue read must agree on them too. */
    @ParameterizedTest
    @EnumSource(ServerQueueState.class)
    void shouldAgreeOnWhichQueuedServerRunsCanStart(ServerQueueState queueState) {
        jdbc.update("UPDATE workspace SET practices_enabled = true WHERE id = ?", workspace);
        AgentRunRef run = Objects.requireNonNull(transactions.execute(status -> runs.enqueueServer(
                new RunScope.Workspace(workspace),
                AgentRunKind.FEEDBACK,
                AgentRunBand.INTERACTIVE,
                "feedback:start-window",
                Instant.now().plus(Duration.ofMinutes(10)))));
        switch (queueState) {
            case DEFERRED ->
                jdbc.update(
                        "UPDATE agent_run SET deferred_until = clock_timestamp() + interval '1 hour' WHERE id = ?",
                        run.id());
            case PAST_DEADLINE ->
                jdbc.update(
                        "UPDATE agent_run SET deadline = clock_timestamp() - interval '1 minute' WHERE id = ?",
                        run.id());
            case DUE -> {}
        }

        assertThat(probeLease(() -> ownerOf(run).claimServer(run), run))
                .as("server claim")
                .isEqualTo(queueState == ServerQueueState.DUE);
        var queued = runRows.findByRef(run.id(), workspace).orElseThrow();
        assertThat(queued.getState()).isEqualTo(AgentRunState.QUEUED);
        assertThat(queued.getLeaseEpoch()).isZero();
        var overdue = ownRuns.findOverdueQueued(AgentRunKind.FEEDBACK.name(), List.of(), timing.read());
        if (queueState == ServerQueueState.PAST_DEADLINE) {
            assertThat(overdue).hasValueSatisfying(row -> {
                assertThat(row.getId()).isEqualTo(run.id());
                assertThat(row.getPastDeadline()).isTrue();
            });
        } else {
            assertThat(overdue).isEmpty();
        }
    }

    @Test
    void shouldRefuseAnExpiredTurnBeforeReapingWhenTheMigrationBarrierLifts() throws Exception {
        var submitted = ask(conversation);
        var expiring = submitted.turn();
        var control = ask(conversations.openThread(
                        workspace, submitted.question().getId()))
                .turn();
        var expiredRun = runOf(expiring);
        var controlRun = runOf(control);

        try (var _ = lockTurnForReaper(expiring)) {
            try (var migration = RunningMigration.start(dataSource)) {
                assertStartPaths(expiring, AgentRunKind.TURN, false, List.of(controlRun.id()));
                assertStartPaths(control, AgentRunKind.TURN, false, List.of(expiredRun.id()));
                assertThat(ownRuns.findOverdueQueued(AgentRunKind.TURN.name(), List.of(), timing.read()))
                        .isEmpty();
                // Move the due time on the migration session so the window elapses while the barrier is up.
                migration.update(ELAPSE_WINDOW, expiredRun.id());
                assertThat(ownRuns.findOverdueQueued(AgentRunKind.TURN.name(), List.of(), timing.read()))
                        .map(AgentRunRepository.ExpiredRow::getId)
                        .contains(expiredRun.id());
            }

            assertStartPaths(expiring, AgentRunKind.TURN, false, List.of(controlRun.id()));
            assertStartPaths(control, AgentRunKind.TURN, true, List.of());
            transactions.executeWithoutResult(status -> {
                var lease = runs.claim(Set.of(AgentRunKind.TURN), withRunsOfOthers(List.of()))
                        .orElseThrow();
                assertThat(lease.runId()).isEqualTo(controlRun.id());
                assertThat(turns.start(workspace, lease.runId(), lease.epoch())).isPresent();
            });
        }
        assertThat(turnRows.findById(control.getId()).orElseThrow().getAttempt())
                .isOne();
        assertEndsWithoutStarting(expiring);
    }

    /** The scheduled reaper must take this lock before it ends the turn. The run's claim stays free to proceed. */
    private Connection lockTurnForReaper(ConversationTurn turn) throws SQLException {
        var session = dataSource.getConnection();
        try {
            session.setAutoCommit(false);
            try (var lock = session.prepareStatement(
                    "SELECT id FROM conversation_turn WHERE id = ? AND workspace_id = ? FOR UPDATE")) {
                lock.setObject(1, turn.getId());
                lock.setLong(2, workspace);
                try (var row = lock.executeQuery()) {
                    if (!row.next()) throw new IllegalStateException("The fixture turn is missing");
                }
            }
            return session;
        } catch (SQLException | RuntimeException failure) {
            session.close();
            throw failure;
        }
    }

    private void assertStartPaths(ConversationTurn turn, AgentRunKind kind, boolean offered, List<UUID> excluded) {
        var run = runOf(turn);
        var kinds = Set.of(kind);
        String subject = "conversation:" + turn.getConversationId();
        assertSoftly(softly -> {
            softly.assertThat(probeLease(() -> runs.claim(kinds, withRunsOfOthers(excluded)), run))
                    .as("fleet claim")
                    .isEqualTo(offered);
            softly.assertThat(probeLease(() -> uncapped.claimSubject(workspace, subject, kinds), run))
                    .as("subject claim")
                    .isEqualTo(offered);
            softly.assertThat(runs.due(kinds, 0, Integer.MAX_VALUE).stream()
                            .anyMatch(row -> row.run().equals(run)))
                    .as("dispatch")
                    .isEqualTo(offered);
            softly.assertThat(runs.dueOf(kinds, List.of(workspace), List.of(subject)).stream()
                            .anyMatch(row -> row.run().equals(run)))
                    .as("gateway wake")
                    .isEqualTo(offered);
        });
        assertQueuedWithoutLease(turn);
    }

    /** The runs that a claim passes over: these, and the ones that earlier tests left. */
    private List<UUID> withRunsOfOthers(List<UUID> excluded) {
        var skipped = new ArrayList<>(excluded);
        skipped.addAll(jdbc.queryForList(
                "SELECT id FROM agent_run WHERE state <> 'ENDED' AND workspace_id IS DISTINCT FROM ?",
                UUID.class,
                workspace));
        return skipped;
    }

    /** The product has no owner of feedback runs yet. This one serves nobody, so only the start limits decide. */
    private AgentRuns ownerOf(AgentRunRef run) {
        WorkspaceRunHandler owner = mock();
        when(owner.kind()).thenReturn(AgentRunKind.FEEDBACK);
        when(owner.work(run))
                .thenReturn(Optional.of(new Members.Work(
                        run.workspaceId(), new Members.Nobody(), ServingUse.STARTED_REVIEW, Instant.now())));
        return new AgentRuns(
                runRows, runs.capacity(), new SimpleMeterRegistry(), generations, members, timing, List.of(owner));
    }

    /** Rolls each probe back so both claims and both reads see the same queued row. */
    private boolean probeLease(Supplier<Optional<AgentRunLease>> claim, AgentRunRef run) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            status.setRollbackOnly();
            var lease = claim.get().filter(claimed -> claimed.runId().equals(run.id()));
            if (lease.isEmpty()) return false;
            assertThat(lease.get().fence()).isEqualTo(new AgentRunFence(run.id(), workspace, 1));
            assertThat(runRows.findByRef(run.id(), workspace).orElseThrow().getState())
                    .isEqualTo(AgentRunState.LEASED);
            return true;
        }));
    }

    private void assertQueuedWithoutLease(ConversationTurn turn) {
        var run = runRows.findByRef(runOf(turn).id(), workspace).orElseThrow();
        assertThat(run.getState()).isEqualTo(AgentRunState.QUEUED);
        assertThat(run.getLeaseEpoch()).isZero();
        assertThat(run.getLeasedUntil()).isNull();
        var queued = turnRows.findById(turn.getId()).orElseThrow();
        assertThat(queued.getStatus()).isEqualTo(ConversationTurn.Status.QUEUED);
        assertThat(queued.getAttempt()).isZero();
    }

    private void assertEndsWithoutStarting(ConversationTurn turn) {
        assertEndsWithoutStarting(turn, AgentRunStopReason.NOT_STARTED);
    }

    private void assertEndsWithoutStarting(ConversationTurn turn, AgentRunStopReason reason) {
        reaper.reap();

        var run = runRows.findByRef(runOf(turn).id(), workspace).orElseThrow();
        assertThat(run.getState()).isEqualTo(AgentRunState.ENDED);
        assertThat(run.getStopReason()).isEqualTo(reason);
        assertThat(run.getLeaseEpoch()).isZero();
        var ended = turnRows.findById(turn.getId()).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(ended.getAttempt()).isZero();
        assertThat(ended.getFailureCause()).isEqualTo("start_wait_expired");
    }

    private ConversationTurnService.Submission ask(Conversation target) {
        return turns.submit(
                workspace,
                target.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        "Question",
                        UUID.randomUUID().toString(),
                        null,
                        null));
    }

    private AgentRunRef runOf(ConversationTurn turn) {
        return new AgentRunRef(Objects.requireNonNull(turn.getRunId()), workspace);
    }
}
