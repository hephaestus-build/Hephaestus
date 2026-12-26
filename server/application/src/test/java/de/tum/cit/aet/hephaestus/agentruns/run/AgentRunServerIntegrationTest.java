package de.tum.cit.aet.hephaestus.agentruns.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ServerAnswerFixture;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusal;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@DisplayName("Agent runs that the server holds Integration")
class AgentRunServerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private AgentRuns contextRuns;

    @Autowired
    private AgentRunRepository repository;

    @Autowired
    private AuthorityGenerations generations;

    @Autowired
    private Members members;

    @Autowired
    private AccountGenerations accountGenerations;

    @Autowired
    private Removals removals;

    @Autowired
    private AgentRunTiming timing;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private AnswerHandler handler;
    private AgentRuns runs;
    private long workspace;
    private long asker;

    @BeforeEach
    void setUp() {
        // The sandbox claims below offer the next run of every workspace, so no run of another test may wait.
        databaseTestUtils.cleanDatabase();
        workspace = workspaces
                .save(TestEntities.activeWorkspace("server-runs-" + UUID.randomUUID()))
                .getId();
        asker = member();
        handler = new AnswerHandler();
        runs = new AgentRuns(
                repository,
                contextRuns.capacity(),
                new SimpleMeterRegistry(),
                generations,
                members,
                timing,
                List.of(handler));
        runs.readAccountGenerations(accountGenerations, removals);
    }

    @Test
    void shouldQueueAWorkspaceRunThatTheServerHoldsWithTheWorkspaceStamp() {
        Instant deadline = Instant.now().plus(Duration.ofMinutes(10));
        AgentRunRef run = enqueue(new RunScope.Workspace(workspace), AgentRunKind.FEEDBACK, "feedback:a", deadline);

        assertThat(run.workspaceId()).isEqualTo(workspace);
        assertThat(column(run.id(), "holder")).isEqualTo("SERVER");
        assertThat(column(run.id(), "state")).isEqualTo("QUEUED");
        assertThat(jdbc.queryForObject("SELECT workspace_id FROM agent_run WHERE id = ?", Long.class, run.id()))
                .isEqualTo(workspace);
        assertThat(deadline(run.id())).isAfter(Instant.now());
        AgentRun stored = runs.find(run).orElseThrow();
        assertThat(stored.getAuthorizationStamp().account()).isNull();
    }

    @Test
    void shouldQueueAnAccountAnswerWithoutAWorkspaceAndRefuseAnyOtherAccountKind() {
        long account = account();
        long generation = accountGenerations.active(account).orElseThrow();

        AgentRunRef run = enqueue(
                new RunScope.Account(account, generation),
                AgentRunKind.ANSWER,
                "place:" + UUID.randomUUID(),
                Instant.now().plus(Duration.ofMinutes(10)));

        assertThat(run.workspaceId()).isEqualTo(AgentRunRef.INSTANCE_SCOPE);
        assertThat(jdbc.queryForObject("SELECT workspace_id FROM agent_run WHERE id = ?", Long.class, run.id()))
                .isNull();
        assertThat(column(run.id(), "holder")).isEqualTo("SERVER");
        assertThat(runs.find(run).orElseThrow().getAccountId()).isEqualTo(account);
        assertThat(runs.find(run).orElseThrow().getAuthorizationStamp().account())
                .isEqualTo(generation);
        assertThatThrownBy(() -> enqueue(
                        new RunScope.Account(account, generation),
                        AgentRunKind.FEEDBACK,
                        "feedback:" + account,
                        Instant.now().plus(Duration.ofMinutes(10))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldFenceAnAccountWriteUntilCommitAndRefuseAnAccountThatAlreadyLeft() {
        long account = account();
        var scope =
                new RunScope.Account(account, accountGenerations.active(account).orElseThrow());
        var other = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        Instant deadline = Instant.now().plus(Duration.ofMinutes(10));
        transactions.executeWithoutResult(tx -> {
            runs.enqueueServer(
                    scope, AgentRunKind.ANSWER, AgentRunBand.INTERACTIVE, "place:" + UUID.randomUUID(), deadline);
            assertThatThrownBy(() -> other.executeWithoutResult(nested -> jdbc.queryForObject(
                            "SELECT id FROM account WHERE id = ? FOR NO KEY UPDATE NOWAIT", Long.class, account)))
                    .rootCause()
                    .isInstanceOfSatisfying(
                            SQLException.class,
                            refused -> assertThat(refused.getSQLState()).isEqualTo("55P03"));
        });
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", account);
        assertThatThrownBy(() -> enqueue(scope, AgentRunKind.ANSWER, "place:" + UUID.randomUUID(), deadline))
                .isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_run WHERE account_id = ?", Long.class, account))
                .isOne();
    }

    @Test
    void shouldEndOnlyTheRemovedAccountsLeasedAnswersAndFenceLateWrites() {
        long account = account();
        long other = account();
        Instant deadline = Instant.now().plus(Duration.ofMinutes(10));
        AgentRunRef answer = enqueue(
                new RunScope.Account(account, accountGenerations.active(account).orElseThrow()),
                AgentRunKind.ANSWER,
                "place:" + UUID.randomUUID(),
                deadline);
        AgentRunRef retained = enqueue(
                new RunScope.Account(other, accountGenerations.active(other).orElseThrow()),
                AgentRunKind.ANSWER,
                "place:" + UUID.randomUUID(),
                deadline);
        var lease = claimServer(answer).orElseThrow();
        UUID cancelledCall = personalCall(account, lease.fence());
        UUID retainedCall =
                personalCall(other, claimServer(retained).orElseThrow().fence());
        transactions.executeWithoutResult(status -> runs.cancelPersonalAnswers(account));
        assertThat(column(answer.id(), "stop_reason")).isEqualTo("CANCELLED");
        assertThat(column(retained.id(), "state")).isEqualTo("LEASED");
        String state = "SELECT call_state FROM llm_usage_event WHERE id = ?";
        assertThat(jdbc.queryForObject(state, String.class, cancelledCall)).isEqualTo("SETTLED");
        assertThat(jdbc.queryForObject(
                        "SELECT cost_bound_usd FROM llm_usage_event WHERE id = ? AND pricing_state = 'UNPRICED' AND measurement_verification = 'UNVERIFIABLE'",
                        BigDecimal.class,
                        cancelledCall))
                .isEqualByComparingTo("1");
        assertThat(jdbc.queryForObject(state, String.class, retainedCall)).isEqualTo("OPEN");
        var renewed = transactions.execute(status -> runs.renew(lease.fence()));
        assertThat(renewed).isEmpty();
    }

    @Test
    void shouldLeaseOneServerRunOfASubjectAtATimeAtTheNextEpoch() {
        Instant deadline = Instant.now().plus(Duration.ofMinutes(10));
        AgentRunRef first = enqueue(new RunScope.Workspace(workspace), AgentRunKind.ANSWER, "answer:one", deadline);
        AgentRunRef second = enqueue(new RunScope.Workspace(workspace), AgentRunKind.ANSWER, "answer:one", deadline);
        int before = epoch(first.id());

        AgentRunLease lease = claimServer(first).orElseThrow();

        assertThat(lease.runId()).isEqualTo(first.id());
        assertThat(lease.kind()).isEqualTo(AgentRunKind.ANSWER);
        assertThat(lease.epoch()).isEqualTo(before + 1);
        assertThat(epoch(first.id())).isEqualTo(before + 1);
        assertThat(claimServer(second)).as("its subject is leased").isEmpty();
        assertThat(column(second.id(), "state")).isEqualTo("QUEUED");
        transactions.executeWithoutResult(status -> runs.requireCurrent(lease.fence()));

        handler.locked = true;
        transactions.executeWithoutResult(status -> assertThat(runs.end(lease.fence(), AgentRunStopReason.COMPLETED))
                .isEqualTo(AgentRuns.EndOutcome.ENDED));
        assertThat(claimServer(second)).as("the subject is free again").isPresent();
        assertThat(claimServer(second)).as("a leased run is not claimed twice").isEmpty();
    }

    @Test
    void shouldClaimTheRunOfTheAskerWhenAColleagueLeft() {
        long colleague = member();
        AgentRunRef run = enqueue(
                new RunScope.Workspace(workspace),
                AgentRunKind.ANSWER,
                "answer:colleague",
                Instant.now().plus(Duration.ofMinutes(10)));

        memberships.leave(workspace, colleague);

        assertThat(claimServer(run)).isPresent();
    }

    @Test
    void shouldNotClaimTheRunOfAnAskerWhoLeftAlsoAfterTheyJoinedAgain() {
        Instant deadline = Instant.now().plus(Duration.ofMinutes(10));
        AgentRunRef run = enqueue(new RunScope.Workspace(workspace), AgentRunKind.ANSWER, "answer:left", deadline);

        memberships.leave(workspace, asker);
        assertThat(claimServer(run)).as("they left").isEmpty();
        jdbc.update("UPDATE membership SET left_at = NULL WHERE workspace_id = ? AND account_id = ?", workspace, asker);
        assertThat(claimServer(run)).as("they joined again").isEmpty();
        assertThat(column(run.id(), "state")).as("left to its owner").isEqualTo("QUEUED");
        assertThat(epoch(run.id())).isZero();

        handler.asked = Objects.requireNonNull(jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class))
                .toInstant();
        AgentRunRef next = enqueue(new RunScope.Workspace(workspace), AgentRunKind.ANSWER, "answer:next", deadline);
        assertThat(claimServer(next)).as("what they ask after it").isPresent();
    }

    @Test
    void shouldLeaveTheRunOfAPausedWorkspaceInTheQueueUntilItIsActiveAgain() {
        AgentRunRef run = enqueue(
                new RunScope.Workspace(workspace),
                AgentRunKind.ANSWER,
                "answer:paused",
                Instant.now().plus(Duration.ofMinutes(10)));

        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace);
        assertThat(claimServer(run)).isEmpty();
        assertThat(column(run.id(), "state")).isEqualTo("QUEUED");

        jdbc.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", workspace);
        assertThat(claimServer(run)).isPresent();
    }

    @Test
    void shouldNotClaimAnAccountRunWhenTheAccountGenerationRose() {
        Instant deadline = Instant.now().plus(Duration.ofMinutes(10));
        long account = account();
        AgentRunRef ofAccount = enqueue(
                new RunScope.Account(account, accountGenerations.active(account).orElseThrow()),
                AgentRunKind.ANSWER,
                "place:" + UUID.randomUUID(),
                deadline);

        jdbc.update("UPDATE account SET authority_generation = authority_generation + 1 WHERE id = ?", account);

        assertThat(claimServer(ofAccount)).isEmpty();
        assertThat(column(ofAccount.id(), "state")).as("left to its owner").isEqualTo("QUEUED");
        assertThat(epoch(ofAccount.id())).isZero();
    }

    @Test
    void shouldNeverOfferAServerRunToASandbox() {
        Instant deadline = Instant.now().plus(Duration.ofMinutes(10));
        AgentRunRef answer = enqueue(new RunScope.Workspace(workspace), AgentRunKind.ANSWER, "answer:hidden", deadline);
        AgentRunRef feedback =
                enqueue(new RunScope.Workspace(workspace), AgentRunKind.FEEDBACK, "feedback:hidden", deadline);
        Set<AgentRunKind> serverKinds = Set.of(AgentRunKind.ANSWER, AgentRunKind.FEEDBACK);

        transactions.executeWithoutResult(status -> {
            assertThat(runs.claim(serverKinds, List.of())).isEmpty();
            assertThat(runs.claimSubject(workspace, "answer:hidden", serverKinds))
                    .isEmpty();
            assertThat(runs.claimCapped(AgentRunKind.ANSWER, 10)).isEmpty();
        });
        assertThat(runs.due(serverKinds, 0, 100))
                .extracting(due -> due.run().id())
                .doesNotContain(answer.id(), feedback.id());
        assertThat(column(answer.id(), "state")).isEqualTo("QUEUED");
        assertThat(claimServer(answer)).as("only the owner claims it").isPresent();
    }

    @Test
    void shouldNeverLeaseOrRenewAServerRunPastItsDeadline() {
        // The lease of a claim lasts minutes; this deadline comes first.
        AgentRunRef run = enqueue(
                new RunScope.Workspace(workspace),
                AgentRunKind.ANSWER,
                "answer:short",
                Instant.now().plus(Duration.ofSeconds(30)));
        Instant deadline = deadline(run.id());

        AgentRunLease lease = claimServer(run).orElseThrow();
        assertThat(lease.leasedUntil()).isEqualTo(deadline);

        Optional<Instant> renewed = Objects.requireNonNull(transactions.execute(status -> runs.renew(lease.fence())));
        assertThat(renewed).contains(deadline);
        assertThat(leasedUntil(run.id())).isEqualTo(deadline);
    }

    @Test
    void shouldRefuseToEndCancelOrLimitAServerRunWithoutItsOwnerLock() {
        AgentRunRef run = enqueue(
                new RunScope.Workspace(workspace),
                AgentRunKind.ANSWER,
                "answer:locked",
                Instant.now().plus(Duration.ofMinutes(10)));
        AgentRunLease lease = claimServer(run).orElseThrow();
        handler.locked = false;

        assertThatThrownBy(() -> transactions.executeWithoutResult(
                        status -> runs.end(lease.fence(), AgentRunStopReason.COMPLETED)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> runs.cancel(run)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> transactions.executeWithoutResult(
                        status -> runs.endBy(run, Instant.now().plus(Duration.ofMinutes(1)))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(column(run.id(), "state")).isEqualTo("LEASED");

        handler.locked = true;
        Boolean deadlineMoved =
                transactions.execute(status -> runs.endBy(run, Instant.now().plus(Duration.ofMinutes(1))));
        assertThat(deadlineMoved).isTrue();
        Boolean cancelled = transactions.execute(status -> runs.cancel(run));
        assertThat(cancelled).isTrue();
        assertThat(column(run.id(), "state")).isEqualTo("ENDED");
        assertThat(column(run.id(), "stop_reason")).isEqualTo("CANCELLED");
    }

    @Test
    void shouldLeaveServerRunsToTheirOwnerWhenRunsAreCancelledOrDeletedByIdOrWorkspace() {
        AgentRunRef server = enqueue(
                new RunScope.Workspace(workspace),
                AgentRunKind.FEEDBACK,
                "feedback:kept",
                Instant.now().plus(Duration.ofMinutes(10)));
        AgentRunRef sandbox = Objects.requireNonNull(transactions.execute(
                status -> runs.enqueue(workspace, AgentRunKind.REVIEW, AgentRunBand.BATCH, "review:gone", null)));

        Integer cancelled = transactions.execute(status -> runs.cancelAll(List.of(server.id(), sandbox.id())));
        assertThat(cancelled).isEqualTo(1);
        assertThat(column(server.id(), "state")).isEqualTo("QUEUED");
        assertThat(column(sandbox.id(), "state")).isEqualTo("ENDED");

        transactions.executeWithoutResult(status -> runs.deleteWorkspace(workspace));
        assertThat(column(server.id(), "state")).isEqualTo("QUEUED");
        assertThat(column(sandbox.id(), "state")).isNull();
    }

    @Test
    void shouldEndAServerLeaseAtItsLimitUnderTheOwnerLockAndLeaveASandboxLeaseAlone() {
        AgentRunRef server = enqueue(
                new RunScope.Workspace(workspace),
                AgentRunKind.ANSWER,
                "answer:limited",
                Instant.now().plus(Duration.ofHours(1)));
        AgentRunLease serverLease = claimServer(server).orElseThrow();
        Instant serverUntil = leasedUntil(server.id());
        Instant serverBy = serverUntil.minusSeconds(10).truncatedTo(ChronoUnit.MICROS);

        handler.locked = false;
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> runs.limit(serverLease.fence(), serverBy)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(leasedUntil(server.id())).isEqualTo(serverUntil);

        handler.locked = true;
        Boolean serverLimited = transactions.execute(status -> runs.limit(serverLease.fence(), serverBy));
        assertThat(serverLimited).isTrue();
        assertThat(deadline(server.id())).isEqualTo(serverBy);
        assertThat(leasedUntil(server.id()))
                .as("a server lease never passes its deadline")
                .isEqualTo(serverBy);

        AgentRunRef sandbox = Objects.requireNonNull(transactions.execute(
                status -> runs.enqueue(workspace, AgentRunKind.REVIEW, AgentRunBand.BATCH, "review:limited", null)));
        AgentRunLease sandboxLease = Objects.requireNonNull(transactions.execute(
                        status -> runs.claimSubject(workspace, "review:limited", Set.of(AgentRunKind.REVIEW))))
                .orElseThrow();
        assertThat(sandboxLease.runId()).isEqualTo(sandbox.id());
        Instant sandboxUntil = leasedUntil(sandbox.id());
        Instant sandboxBy = sandboxUntil.minusSeconds(10).truncatedTo(ChronoUnit.MICROS);

        handler.locked = false;
        Boolean sandboxLimited = transactions.execute(status -> runs.limit(sandboxLease.fence(), sandboxBy));
        assertThat(sandboxLimited).isTrue();
        assertThat(deadline(sandbox.id())).isEqualTo(sandboxBy);
        assertThat(leasedUntil(sandbox.id()))
                .as("the reaper ends a sandbox run at its deadline")
                .isEqualTo(sandboxUntil);
    }

    @Test
    void shouldHoldAServerRunOnlyUnderItsOwnerLockAndASandboxRunWithoutOne() {
        AgentRunRef server = enqueue(
                new RunScope.Workspace(workspace),
                AgentRunKind.ANSWER,
                "answer:held",
                Instant.now().plus(Duration.ofHours(2)));
        AgentRunRef sandbox = Objects.requireNonNull(transactions.execute(
                status -> runs.enqueue(workspace, AgentRunKind.REVIEW, AgentRunBand.BATCH, "review:held", null)));
        Instant serverAvailable = availableAt(server.id());

        handler.locked = false;
        assertThatThrownBy(() -> transactions.executeWithoutResult(
                        status -> runs.hold(server, AgentRunHold.BUDGET, Duration.ofHours(1))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(column(server.id(), "hold_reason")).isNull();
        assertThat(availableAt(server.id())).isEqualTo(serverAvailable);

        Boolean sandboxHeld =
                transactions.execute(status -> runs.hold(sandbox, AgentRunHold.BUDGET, Duration.ofHours(1)));
        assertThat(sandboxHeld).as("a sandbox run needs no owner lock").isTrue();
        assertThat(column(sandbox.id(), "hold_reason")).isEqualTo("BUDGET");
        assertThat(availableAt(sandbox.id())).isAfter(Instant.now().plus(Duration.ofMinutes(50)));

        handler.locked = true;
        Boolean serverHeld =
                transactions.execute(status -> runs.hold(server, AgentRunHold.BUDGET, Duration.ofHours(1)));
        assertThat(serverHeld).isTrue();
        assertThat(column(server.id(), "hold_reason")).isEqualTo("BUDGET");
        assertThat(availableAt(server.id())).isAfter(Instant.now().plus(Duration.ofMinutes(50)));
    }

    @Test
    void shouldRetireOrForgetAServerRunOnlyUnderItsOwnerLock() {
        Instant deadline = Instant.now().plus(Duration.ofMinutes(10));
        AgentRunRef retired =
                enqueue(new RunScope.Workspace(workspace), AgentRunKind.ANSWER, "answer:retired", deadline);
        AgentRunRef forgotten =
                enqueue(new RunScope.Workspace(workspace), AgentRunKind.ANSWER, "answer:forgotten", deadline);
        AgentRunRef sandbox = Objects.requireNonNull(transactions.execute(
                status -> runs.enqueue(workspace, AgentRunKind.REVIEW, AgentRunBand.BATCH, "review:forgotten", null)));
        transactions.executeWithoutResult(status -> runs.cancel(retired));

        handler.locked = false;
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> runs.retire(retired)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> transactions.executeWithoutResult(
                        status -> runs.forget(workspace, List.of(sandbox.id(), forgotten.id()))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(column(retired.id(), "state")).isEqualTo("ENDED");
        assertThat(column(forgotten.id(), "state")).isEqualTo("QUEUED");
        assertThat(column(sandbox.id(), "state"))
                .as("the erasure rolled back whole")
                .isEqualTo("QUEUED");

        handler.locked = true;
        transactions.executeWithoutResult(status -> runs.retire(retired));
        Integer deleted = transactions.execute(status -> runs.forget(workspace, List.of(sandbox.id(), forgotten.id())));
        assertThat(deleted).isEqualTo(2);
        for (AgentRunRef run : List.of(retired, forgotten, sandbox))
            assertThat(column(run.id(), "state")).isNull();
    }

    @Test
    void shouldLeaveServerRunsOutOfRetentionSubjectMovesAndHoldReleases() {
        Instant deadline = Instant.now().plus(Duration.ofMinutes(10));
        AgentRunRef endedServer =
                enqueue(new RunScope.Workspace(workspace), AgentRunKind.ANSWER, "answer:ended", deadline);
        AgentRunRef endedSandbox = Objects.requireNonNull(transactions.execute(
                status -> runs.enqueue(workspace, AgentRunKind.REVIEW, AgentRunBand.BATCH, "review:ended", null)));
        transactions.executeWithoutResult(status -> {
            runs.cancel(endedServer);
            runs.cancel(endedSandbox);
        });

        Integer retired = transactions.execute(status -> runs.retireAll(List.of(endedServer.id(), endedSandbox.id())));
        assertThat(retired).isEqualTo(1);
        assertThat(column(endedServer.id(), "state")).isEqualTo("ENDED");
        assertThat(column(endedSandbox.id(), "state")).isNull();

        AgentRunRef server = enqueue(new RunScope.Workspace(workspace), AgentRunKind.ANSWER, "subject:from", deadline);
        AgentRunRef sandbox = Objects.requireNonNull(transactions.execute(
                status -> runs.enqueue(workspace, AgentRunKind.REVIEW, AgentRunBand.BATCH, "subject:from", null)));

        Integer movedServer = transactions.execute(
                status -> runs.moveQueued(workspace, AgentRunKind.ANSWER, "subject:from", "subject:to"));
        Integer movedSandbox = transactions.execute(
                status -> runs.moveQueued(workspace, AgentRunKind.REVIEW, "subject:from", "subject:to"));
        assertThat(movedServer).isZero();
        assertThat(movedSandbox).isEqualTo(1);
        assertThat(column(server.id(), "concurrency_key")).isEqualTo("subject:from");
        assertThat(column(sandbox.id(), "concurrency_key")).isEqualTo("subject:to");

        transactions.executeWithoutResult(status -> {
            runs.hold(server, AgentRunHold.BUDGET, Duration.ofHours(1));
            runs.hold(sandbox, AgentRunHold.BUDGET, Duration.ofHours(1));
        });
        Integer released = transactions.execute(status -> runs.releaseHolds(workspace, AgentRunHold.BUDGET));
        assertThat(released).isEqualTo(1);
        assertThat(column(server.id(), "hold_reason"))
                .as("only its owner offers it")
                .isEqualTo("BUDGET");
        assertThat(column(sandbox.id(), "hold_reason")).isNull();
    }

    @Test
    void shouldTakeTheOwnerLockBeforeTheReaperTakesBackAServerRunAndKeepItsDeadline() {
        AgentRunRef run = enqueue(
                new RunScope.Workspace(workspace),
                AgentRunKind.ANSWER,
                "answer:lost",
                Instant.now().plus(Duration.ofHours(1)));
        Instant deadline = deadline(run.id());
        assertThat(claimServer(run)).isPresent();
        jdbc.update("UPDATE agent_run SET leased_until = now() - interval '1 second' WHERE id = ?", run.id());
        handler.events.clear();

        new AgentRunReaper(repository, transactions, List.of(handler), new SimpleMeterRegistry(), timing).reap();

        assertThat(handler.events).containsExactly("lock:LEASED", "lost:LEASED");
        assertThat(column(run.id(), "state")).isEqualTo("QUEUED");
        assertThat(deadline(run.id())).as("a requeue keeps the deadline").isEqualTo(deadline);
    }

    @Test
    void shouldKeepTheAuthorityBypassForAReportDraftOnly() {
        AgentRunRef draft = Objects.requireNonNull(transactions.execute(
                status -> runs.enqueueReportDraft("draft:" + UUID.randomUUID() + ":1", Duration.ofMinutes(10))));

        authority().check(new AgentRunFence(draft.id(), AgentRunRef.INSTANCE_SCOPE, 1), AuthorityBoundary.SEND);
    }

    @Test
    void shouldEndAnAccountAnswerWhenTheAccountGenerationChanges() {
        long account = account();
        AgentRunRef run = enqueue(
                new RunScope.Account(account, accountGenerations.active(account).orElseThrow()),
                AgentRunKind.ANSWER,
                "place:" + UUID.randomUUID(),
                Instant.now().plus(Duration.ofMinutes(10)));
        AgentRunFence fence = claimServer(run).orElseThrow().fence();
        AgentRunAuthority authority = authority();

        authority.check(fence, AuthorityBoundary.MODEL_DISPATCH);
        authority.require(fence, AuthorityBoundary.MODEL_DISPATCH);

        jdbc.update("UPDATE account SET authority_generation = authority_generation + 1 WHERE id = ?", account);
        assertThatThrownBy(() -> authority.check(fence, AuthorityBoundary.MODEL_DISPATCH))
                .isInstanceOfSatisfying(
                        AuthorityRefusedException.class,
                        refused -> assertThat(refused.refusal().reason())
                                .isEqualTo(AuthorityRefusal.Reason.ACCOUNT_AUTHORITY_NARROWED));
        assertThat(column(run.id(), "state")).as("a check does not end the run").isEqualTo("LEASED");

        handler.locked = false;
        handler.events.clear();
        assertThatThrownBy(() -> authority.require(fence, AuthorityBoundary.MODEL_DISPATCH))
                .isInstanceOf(AuthorityRefusedException.class);
        assertThat(handler.events).containsExactly("lock:LEASED", "ended:AUTHORITY_CHANGED");
        assertThat(column(run.id(), "state")).isEqualTo("ENDED");
        assertThat(column(run.id(), "stop_reason")).isEqualTo("AUTHORITY_CHANGED");
    }

    private AgentRunAuthority authority() {
        return new AgentRunAuthority(
                runs, members, accountGenerations, transactions, new SimpleMeterRegistry(), List.of(handler));
    }

    private AgentRunRef enqueue(RunScope scope, AgentRunKind kind, String subject, Instant deadline) {
        return Objects.requireNonNull(transactions.execute(
                status -> runs.enqueueServer(scope, kind, AgentRunBand.INTERACTIVE, subject, deadline)));
    }

    private Optional<AgentRunLease> claimServer(AgentRunRef run) {
        return Objects.requireNonNull(transactions.execute(status -> runs.claimServer(run)));
    }

    private UUID personalCall(long account, AgentRunFence fence) {
        UUID attempt = ServerAnswerFixture.mentorAttempt(
                PostgreSQLTestContainer.ownerJdbc(), account, workspace, null, fence.runId());
        UUID call = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO llm_usage_event(id, job_type, source_type, source_id, source_attempt, run_id, lease_epoch,
                    model_kind, funding_source, payer_account_id, call_state, cost_bound_usd, settle_after, occurred_at, started_at)
                VALUES (?, 'PERSONAL_CONVERSATION', 'PERSONAL_CONVERSATION', ?, ?, ?, ?, 'CHAT', 'INSTANCE', ?,
                    'OPEN', 1, now() + interval '1 minute', now(), now())
                """, call, attempt, fence.epoch(), fence.runId(), fence.epoch(), account);
        return call;
    }

    private long member() {
        long account = account();
        jdbc.update(
                "UPDATE account SET status = 'ACTIVE', ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?",
                account);
        memberships.createMembership(workspaces.findById(workspace).orElseThrow(), account, WorkspaceRole.MEMBER);
        return account;
    }

    private long account() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO account (display_name) VALUES (?) RETURNING id", Long.class, "Server run person"));
    }

    private @Nullable String column(UUID runId, String column) {
        return jdbc
                .query("SELECT " + column + " FROM agent_run WHERE id = ?", (rs, row) -> rs.getString(1), runId)
                .stream()
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    private int epoch(UUID runId) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT lease_epoch FROM agent_run WHERE id = ?", Integer.class, runId));
    }

    private Instant deadline(UUID runId) {
        return Objects.requireNonNull(
                        jdbc.queryForObject("SELECT deadline FROM agent_run WHERE id = ?", Timestamp.class, runId))
                .toInstant();
    }

    private Instant availableAt(UUID runId) {
        return Objects.requireNonNull(
                        jdbc.queryForObject("SELECT available_at FROM agent_run WHERE id = ?", Timestamp.class, runId))
                .toInstant();
    }

    private Instant leasedUntil(UUID runId) {
        return Objects.requireNonNull(
                        jdbc.queryForObject("SELECT leased_until FROM agent_run WHERE id = ?", Timestamp.class, runId))
                .toInstant();
    }

    /** The owner of answer runs: it records its lock and the reaper's calls, and says whether its lock is held. */
    private final class AnswerHandler implements WorkspaceRunHandler {
        private final List<String> events = new ArrayList<>();
        private boolean locked = true;
        private Instant asked = Instant.now();

        @Override
        public AgentRunKind kind() {
            return AgentRunKind.ANSWER;
        }

        @Override
        public int retries() {
            return 3;
        }

        @Override
        public void lock(AgentRunRef run) {
            events.add("lock:" + column(run.id(), "state"));
            locked = true;
        }

        @Override
        public Optional<Members.Work> work(AgentRunRef run) {
            return Optional.of(new Members.Work(
                    run.workspaceId(), new Members.People(Set.of(asker)), ServingUse.PERSONAL_QUESTION, asked));
        }

        @Override
        public void requireLocked(AgentRunRef run) {
            if (!locked) throw new IllegalStateException("The test owner does not hold the lock of " + run.id());
        }

        @Override
        public LossOutcome lost(AgentRunFence fence) {
            events.add("lost:" + column(fence.runId(), "state"));
            return new Requeue();
        }

        @Override
        public void ended(AgentRunRef run, int lastEpoch, AgentRunStopReason reason) {
            events.add("ended:" + reason);
        }
    }
}
