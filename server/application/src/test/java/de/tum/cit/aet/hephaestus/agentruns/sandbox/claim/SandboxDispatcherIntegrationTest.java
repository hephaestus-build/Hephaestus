package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptKeyFixtures;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.gateway.RunAdmission;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxDispatcher;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunKind;
import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLease;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunsFixtures;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

@DisplayName("Sandbox dispatch over PostgreSQL Integration")
class SandboxDispatcherIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private AgentSandboxRepository repository;

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private AgentRuns runs;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private final FakeSandboxClaims claims = new FakeSandboxClaims();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private AgentSandboxes sandboxes;
    private long workspace;

    @BeforeEach
    void setUp() {
        workspace = workspaces
                .save(TestEntities.activeWorkspace("dispatch-" + UUID.randomUUID()))
                .getId();
        sandboxes = new AgentSandboxes(
                SandboxOwnerFixtures.rowsOf(beans, workspace),
                workspaceLocks,
                AgentRunsFixtures.withoutTurnCap(beans),
                claims,
                new AttemptTokenIssuer(AttemptKeyFixtures.keyring()),
                transactions,
                "http://hephaestus-sandbox-gateway.hephaestus.svc:8081",
                host -> "10.43.0.12",
                meters);
    }

    /** The agent runs, whose due ones are only those of these workspaces: earlier tests left due runs of their own. */
    static AgentRuns dueRunsOf(AgentRuns runs, Long... workspaceIds) {
        var own = mock(AgentRuns.class, delegatesTo(runs));
        doAnswer(call -> {
                    int offset = call.getArgument(1);
                    int limit = call.getArgument(2);
                    return runs.due(call.getArgument(0), 0, Integer.MAX_VALUE).stream()
                            .filter(due ->
                                    List.of(workspaceIds).contains(due.run().workspaceId()))
                            .skip(offset)
                            .limit(limit)
                            .toList();
                })
                .when(own)
                .due(anySet(), anyInt(), anyInt());
        return own;
    }

    private SandboxDispatcher dispatcher(int reviewSandboxes) {
        return dispatcher(reviewSandboxes, RunAdmission.ALL);
    }

    private SandboxDispatcher dispatcher(int reviewSandboxes, RunAdmission admission) {
        return dispatcher(reviewSandboxes, admission, workspace);
    }

    private SandboxDispatcher dispatcher(int reviewSandboxes, RunAdmission admission, Long... workspaceIds) {
        return new SandboxDispatcher(
                sandboxes,
                dueRunsOf(runs, workspaceIds),
                List.of(new Driven(AgentRunKind.REVIEW, AgentSandboxKind.REVIEW)),
                Map.of(AgentSandboxKind.REVIEW, reviewSandboxes),
                new ReviewAttemptCustody(runs)::releaseEnded,
                admission,
                meters);
    }

    private String queue(long inWorkspace) {
        String subject = "review:" + UUID.randomUUID();
        transactions.executeWithoutResult(
                status -> runs.enqueue(inWorkspace, AgentRunKind.REVIEW, AgentRunBand.BATCH, subject, null));
        return subject;
    }

    @Test
    void shouldGiveAModelPoolsOnePlaceToTheWorkspaceWithTheFewestLeasedRunsAndHoldTheRestWithoutASandbox() {
        long busy = workspace;
        long quiet = workspaces
                .save(TestEntities.activeWorkspace("dispatch-" + UUID.randomUUID()))
                .getId();
        String first = queue(busy);
        var running = Objects.requireNonNull(
                        transactions.execute(status -> runs.claimSubject(busy, first, Set.of(AgentRunKind.REVIEW))))
                .orElseThrow();
        assertThat(running.workspaceId())
                .as("the busy workspace already runs a review")
                .isEqualTo(busy);
        String busyFirst = queue(busy);
        String busySecond = queue(busy);
        String quietOnly = queue(quiet);
        // One pool with room for one more review: a pass admits one review of the pool, the first in claim order.
        RunAdmission onePlace = kinds -> new RunAdmission.Pass() {
            private boolean taken;

            @Override
            public boolean admits(AgentRuns.DueRun due) {
                if (taken) return false;
                taken = true;
                return true;
            }
        };

        dispatcher(5, onePlace, busy, quiet).dispatch();

        assertThat(sandboxesOf(quietOnly))
                .as("the workspace with no leased run goes first")
                .isOne();
        assertThat(sandboxesOf(busyFirst)).as("a held review gets no sandbox").isZero();
        assertThat(sandboxesOf(busySecond)).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_run WHERE state = 'QUEUED' AND workspace_id = ?",
                        Integer.class,
                        busy))
                .as("the held reviews keep their place in the queue")
                .isEqualTo(2);
    }

    @Test
    void shouldReadPastTheRunsThatAPoolHoldsToARunThatMayStart() {
        // More held runs than the kind's limit and a page of the due runs together.
        var heldPool = new HashSet<String>();
        for (int i = 0; i < 70; i++) heldPool.add(queue());
        String otherPool = queue();
        RunAdmission onePoolFull = kinds -> due -> !heldPool.contains(due.concurrencyKey());

        dispatcher(2, onePoolFull).dispatch();

        assertThat(heldPool)
                .allSatisfy(subject -> assertThat(sandboxesOf(subject)).isZero());
        assertThat(sandboxesOf(otherPool))
                .as("runs held for a full pool do not use up the pass")
                .isOne();
    }

    @Test
    void shouldStartSandboxesForAKindWithNoLimit() {
        String subject = queue();

        dispatcher(Integer.MAX_VALUE).dispatch();

        assertThat(sandboxesOf(subject)).isOne();
    }

    private String queue() {
        String subject = "review:" + UUID.randomUUID();
        transactions.executeWithoutResult(
                status -> runs.enqueue(workspace, AgentRunKind.REVIEW, AgentRunBand.BATCH, subject, null));
        return subject;
    }

    private int sandboxesOf(String subject) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM agent_sandbox WHERE subject_key = ? AND state IN ('REQUESTED', 'READY')",
                Integer.class,
                subject));
    }

    @Test
    void shouldRequestTheSandboxesOfDueRunsInClaimOrderWithinTheKindsLimit() {
        String first = queue();
        String second = queue();
        String third = queue();

        dispatcher(2).dispatch();

        assertThat(sandboxesOf(first)).isOne();
        assertThat(sandboxesOf(second)).isOne();
        assertThat(sandboxesOf(third)).as("past the limit").isZero();
        assertThat(claims.creates).hasSize(2);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_run WHERE state = 'LEASED' AND workspace_id = ?",
                        Integer.class,
                        workspace))
                .as("the dispatch leases nothing")
                .isZero();
    }

    @Test
    void shouldLeaveASubjectThatHasItsSandboxToThatSandbox() {
        String subject = queue();
        sandboxes.ensure(workspace, subject, AgentSandboxKind.REVIEW);

        dispatcher(5).dispatch();

        assertThat(sandboxesOf(subject)).isOne();
        assertThat(claims.creates).hasSize(1);
    }

    @Test
    void shouldGiveOneRunOneSandboxWhenTwoDispatchersReadItAtOnce() throws Exception {
        String subject = queue();
        var start = new CountDownLatch(1);
        try (var replicas = Executors.newFixedThreadPool(2)) {
            var passes = List.of(dispatcher(5), dispatcher(5)).stream()
                    .map(replica -> replicas.submit(() -> {
                        start.await();
                        replica.dispatch();
                        return null;
                    }))
                    .toList();
            start.countDown();
            for (var pass : passes) pass.get();
        }

        assertThat(sandboxesOf(subject)).isOne();
        assertThat(claims.creates).hasSize(1);
    }

    /**
     * A workspace suspended after the pass read its runs, as an erasure suspends a personal space, gets no sandbox. The
     * pass skips its run and goes on to the next workspace's, and counts no failure.
     */
    @Test
    void shouldSkipARunWhoseWorkspaceWasSuspendedAfterThePassReadItAndServeTheNext() {
        long suspended = workspace;
        long active = workspaces
                .save(TestEntities.activeWorkspace("dispatch-" + UUID.randomUUID()))
                .getId();
        String skipped = queue(suspended);
        String served = queue(active);
        // The pass asks for admission after it read the page and right before it requests the sandbox.
        RunAdmission suspendOnRead = kinds -> due -> {
            if (due.run().workspaceId() == suspended)
                jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", suspended);
            return true;
        };

        dispatcher(5, suspendOnRead, suspended, active).dispatch();

        assertThat(sandboxesOf(skipped)).isZero();
        assertThat(sandboxesOf(served)).isOne();
        assertThat(meters.counter("agent.sandbox.dispatch.failure").count()).isZero();
    }

    @Test
    void shouldCountAFailedPassAndRequestTheSandboxAtTheNextOne() {
        String subject = queue();
        claims.failCreates = true;
        var dispatcher = dispatcher(5);

        dispatcher.dispatch();

        assertThat(meters.counter("agent.sandbox.dispatch.failure").count()).isEqualTo(1.0);
        claims.failCreates = false;
        dispatcher.dispatch();
        assertThat(sandboxesOf(subject)).isOne();
    }

    @Test
    void shouldRequestNoConversationSandboxWhenTheTurnCapacityIsZero() {
        String subject = queueTurn();
        turnDispatcher(0).dispatch();
        assertThat(sandboxesOf(subject)).isZero();
        assertThat(claims.creates).isEmpty();
    }

    private SandboxDispatcher turnDispatcher(int limit) {
        return new SandboxDispatcher(
                sandboxes,
                dueRunsOf(runs, workspace),
                List.of(new Driven(AgentRunKind.TURN, AgentSandboxKind.CONVERSATION)),
                Map.of(AgentSandboxKind.CONVERSATION, limit),
                new ReviewAttemptCustody(runs)::releaseEnded,
                RunAdmission.ALL,
                meters);
    }

    /** A conversation's warm sandbox that is idle; each later one is idle for less. */
    private AgentSandboxes.LiveSandbox warm(String subject) {
        var sandbox = sandboxes.ensure(workspace, subject, AgentSandboxKind.CONVERSATION);
        jdbc.update(
                "UPDATE agent_sandbox SET state = 'READY', address = '10.42.0.7', last_used_at = clock_timestamp() WHERE id = ?",
                sandbox.id());
        return sandbox;
    }

    private String queueTurn() {
        String subject = "conversation:" + UUID.randomUUID();
        transactions.executeWithoutResult(
                status -> runs.enqueue(workspace, AgentRunKind.TURN, AgentRunBand.INTERACTIVE, subject, null));
        return subject;
    }

    @Test
    void shouldReplaceTheOldestIdleWarmSandboxAndStartANewConversationAtThePhysicalCap() {
        var oldest = warm("conversation:" + UUID.randomUUID());
        var newer = warm("conversation:" + UUID.randomUUID());
        String subject = queueTurn();

        turnDispatcher(2).dispatch();

        assertThat(repository.existsById(oldest.id())).isFalse();
        assertThat(claims.created).doesNotContainKey(oldest.claimName());
        assertThat(repository.existsById(newer.id())).isTrue();
        assertThat(sandboxes.live(AgentSandboxKind.CONVERSATION)).isEqualTo(2);
        assertThat(sandboxes.lease(
                        sandboxes.ensure(workspace, subject, AgentSandboxKind.CONVERSATION),
                        Set.of(AgentRunKind.TURN),
                        ignored -> true))
                .isPresent();
    }

    @Test
    void shouldKeepARunningConversationAndWaitForPhysicalDeletionBeforeReplacingAnIdleOne() {
        String running = queueTurn();
        var active = warm(running);
        assertThat(sandboxes.lease(active, Set.of(AgentRunKind.TURN), ignored -> true))
                .isPresent();
        var idle = warm("conversation:" + UUID.randomUUID());
        String next = queueTurn();
        claims.failDeletes = true;

        turnDispatcher(2).dispatch();

        assertThat(repository.existsById(active.id())).isTrue();
        assertThat(claims.created).containsKey(active.claimName());
        assertThat(claims.created).containsKey(idle.claimName());
        assertThat(sandboxesOf(next)).isZero();
        turnDispatcher(2).dispatch();
        assertThat(sandboxesOf(next))
                .as("a deletion that failed still occupies its physical slot")
                .isZero();
    }

    /** A run kind that review sandboxes drive; the dispatch reads only its kind and its sandbox. */
    record Driven(AgentRunKind kind, AgentSandboxKind sandbox) implements SandboxRunKind {
        @Override
        public boolean claimed(AgentSandboxes.LiveSandbox sandbox, AgentRunLease lease) {
            return true;
        }

        @Override
        public Optional<ProxyAttempt> attempt(SandboxRun run) {
            return Optional.empty();
        }

        @Override
        public JsonNode context(SandboxRun run) {
            return JsonNodeFactory.instance.objectNode();
        }

        @Override
        public boolean end(SandboxRun run, Outcome outcome) {
            return true;
        }
    }
}
