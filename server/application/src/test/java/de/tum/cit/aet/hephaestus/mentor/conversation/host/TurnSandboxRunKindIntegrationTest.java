package de.tum.cit.aet.hephaestus.mentor.conversation.host;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptKeyFixtures;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenVerifier;
import de.tum.cit.aet.hephaestus.agentruns.attempt.SandboxJwt;
import de.tum.cit.aet.hephaestus.agentruns.gateway.AgentNextController;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxGatewayConnector;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunKind;
import de.tum.cit.aet.hephaestus.agentruns.gateway.testing.AgentNextWaitsFixtures;
import de.tum.cit.aet.hephaestus.agentruns.gateway.testing.AgentReviewDrainFixtures;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunState;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunsFixtures;
import de.tum.cit.aet.hephaestus.agentruns.run.RunLockProbe;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.ConversationSandboxRevocations;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.ConversationSandboxRevocations.ModelCallAdmission;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SandboxOwnerFixtures;
import de.tum.cit.aet.hephaestus.aimodels.proxy.SandboxGatewayFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLeaseLostException;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerEvents;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationPartialUpdates;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationReplica;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRetentionSweeper;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSearch;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnProgress;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationAccess;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationSandboxRevoker;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnStarter;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnStarts;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.TurnRunsAdapter;
import de.tum.cit.aet.hephaestus.mentor.conversation.web.ConversationReplicaStreams;
import de.tum.cit.aet.hephaestus.platform.errors.GlobalControllerAdvice;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.event.AgentContextChangedEvent;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.Serial;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** A conversation sandbox claims only its subject's turn, and the server fences every proposal on that claim. */
@ResourceLock("the retention of conversations")
class TurnSandboxRunKindIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private AgentRuns runs;

    @Autowired
    private ConversationTurnRepository turnRows;

    @Autowired
    private ConversationTurnAccess turnAccess;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MeterRegistry meters;

    private AgentSandboxes sandboxes;
    private ConversationTurns held;
    private TurnSandboxRunKind kind;
    private Workspace workspace;
    private Conversation conversation;
    private long developerAccountId;

    @BeforeEach
    void prepareConversation() {
        String suffix = UUID.randomUUID().toString();
        var developer = persistUser("sandbox-turn-" + suffix);
        developerAccountId = accountId(developer);
        workspace = createWorkspace("sandbox-turn-" + suffix, "Turn", "turn-org", AccountType.ORG, developer);
        conversation = conversations.findOrCreateMain(workspace.getId(), accountId(developer));
        sandboxes = SandboxOwnerFixtures.owner(
                beans, new AttemptTokenIssuer(AttemptKeyFixtures.keyring()), AgentRunsFixtures.withoutTurnCap(beans));
        held = ConversationTurnFixtures.turns(beans, sandboxes);
        kind = new TurnSandboxRunKind(
                ConversationTurnStarts.admitting(beans, meters),
                beans.getBean(TurnRunsAdapter.class),
                runs,
                held,
                ConversationTurnFixtures.contexts(beans),
                turnAccess,
                turns,
                beans.getBean(ConversationTurnCompletion.class),
                beans.getBean(ObjectMapper.class),
                meters);
    }

    private ConversationTurn ask(String question) {
        return ask(conversation, question).turn();
    }

    private ConversationTurnService.Submission ask(Conversation in, String question) {
        return turns.submit(
                workspace.getId(),
                in.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        question,
                        UUID.randomUUID().toString(),
                        null,
                        null));
    }

    /** Sends a partial answer of the run's turn. It waits for an erasure of another test, which drops the frame. */
    private void updatePartial(SandboxRun run, UUID turnId, ConversationTurnProgress.Update update) {
        try (var _ = beans.getBean(PersonDataCopyFence.class).capture()) {
            turns.updatePartial(
                    workspace.getId(), turnId, run.fence().epoch(), run.fence().runId(), update);
        }
    }

    private AgentSandboxes.LiveSandbox sandbox(Conversation in) {
        var sandbox =
                sandboxes.ensure(workspace.getId(), TurnRunsAdapter.subject(in.getId()), AgentSandboxKind.CONVERSATION);
        return sandboxes
                .authenticate(
                        new SandboxJwt(
                                sandbox.id(),
                                workspace.getId(),
                                sandbox.subjectKey(),
                                "test",
                                Instant.now().plusSeconds(300)),
                        "127.0.0.1")
                .sandbox()
                .orElseThrow();
    }

    private AgentSandboxes.LiveSandbox sandbox() {
        return sandbox(conversation);
    }

    private SandboxRun claim() {
        return claim(conversation, () -> {});
    }

    private SandboxRun claim(Conversation in) {
        return claim(in, () -> {});
    }

    private SandboxRun claim(Runnable beforeLease) {
        return claim(conversation, beforeLease);
    }

    private SandboxRun claim(Conversation in, Runnable beforeLease) {
        var sandbox = sandbox(in);
        var lease = sandboxes
                .lease(
                        sandbox,
                        Set.of(AgentRunKind.TURN),
                        () -> {
                            kind.beforeWrite(sandbox);
                            beforeLease.run();
                        },
                        claimed -> kind.claimed(sandbox, claimed))
                .orElseThrow();
        return new SandboxRun(sandbox, lease.fence(), lease.kind(), lease.attempt());
    }

    @Test
    void shouldStartOnlyTheSubjectsNextQuestionAndBoundItsWork() {
        ConversationTurn first = ask("First");
        ConversationTurn second = ask("Second");
        SandboxRun run = claim(() -> jdbc.execute("SELECT pg_sleep(0.2)"));
        assertThat(run.fence().runId()).isEqualTo(first.getRunId());
        assertThat(held.held(run, false).turnId()).isEqualTo(first.getId());
        assertThat(turnRows.findById(second.getId()).orElseThrow().getStatus())
                .isEqualTo(ConversationTurn.Status.QUEUED);
        Instant startedAt = Objects.requireNonNull(
                turnRows.findById(first.getId()).orElseThrow().getStartedAt());
        var leased = runs.find(run.fence().run()).orElseThrow();
        Instant leasedAt = Objects.requireNonNull(leased.getStartedAt());
        assertThat(leasedAt).isAfterOrEqualTo(startedAt.plusMillis(200));
        assertThat(held.workDeadline(run))
                .as("the wait before leasing leaves the full model timeout")
                .isEqualTo(leasedAt.plusSeconds(
                        LlmCatalogTestFixtures.admittedConversationConfig().timeoutSeconds()))
                .isAfter(runs.conversationDeadlineClock());
        assertThat(leased.getDeadline()).isEqualTo(held.workDeadline(run).plus(TurnRunsAdapter.GRACE));
        assertThat(sandboxes.lease(
                        run.sandbox(),
                        Set.of(AgentRunKind.TURN),
                        () -> kind.beforeWrite(run.sandbox()),
                        ignored -> true))
                .isEmpty();
    }

    /** An exception of this class only: the captured output also holds the lines of other tests. */
    private static final class StartFailed extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;
    }

    @Test
    @ResourceLock(Resources.SYSTEM_OUT)
    @ExtendWith(OutputCaptureExtension.class)
    void shouldCountAStartFailureAndLetOnlyCommonAdviceLogIt(CapturedOutput output) throws Exception {
        ConversationTurn turn = ask("Question");
        var sandbox = sandbox();
        var starter = mock(ConversationTurnStarter.class);
        when(starter.startClaimed(any())).thenThrow(new StartFailed());
        var failures = new SimpleMeterRegistry();
        var failingKind = new TurnSandboxRunKind(
                starter,
                beans.getBean(TurnRunsAdapter.class),
                runs,
                held,
                ConversationTurnFixtures.contexts(beans),
                turnAccess,
                turns,
                beans.getBean(ConversationTurnCompletion.class),
                beans.getBean(ObjectMapper.class),
                failures);
        var controller = new AgentNextController(
                sandboxes,
                List.of(failingKind),
                AgentReviewDrainFixtures.started(beans),
                AgentNextWaitsFixtures.immediate(beans));
        var keys = AttemptKeyFixtures.keyring();
        var issuer = new AttemptTokenIssuer(keys);
        var verifier = new AttemptTokenVerifier(keys, failures);
        var gateway = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalControllerAdvice())
                .addFilters(SandboxGatewayFixtures.sandboxCredentialFilter(verifier, sandboxes))
                .build();
        var token = issuer.issueForSandbox(
                sandbox.id(),
                sandbox.workspaceId(),
                sandbox.subjectKey(),
                Instant.now().plusSeconds(300));

        gateway.perform(post("/internal/agent/next")
                        .requestAttr(SandboxGatewayConnector.PEER_ATTRIBUTE, "127.0.0.1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isInternalServerError());

        assertThat(failures.get(AgentMetrics.CONVERSATION_TURN_CLAIM_FAILURE)
                        .counter()
                        .count())
                .isEqualTo(1);
        assertThat(output.getAll())
                .containsOnlyOnce("Caught unhandled exception: exceptionType=StartFailed")
                .doesNotContain("Could not claim a conversation turn");
        assertThat(turnRows.findById(turn.getId()).orElseThrow().getStatus()).isEqualTo(ConversationTurn.Status.QUEUED);
        assertThat(runs.find(new AgentRunRef(turn.getRunId(), workspace.getId()))
                        .orElseThrow()
                        .getState())
                .isEqualTo(AgentRunState.QUEUED);
    }

    @Test
    void shouldMeasureTheFirstTurnColdAndASecondTurnInTheSameSandboxWarm() {
        ConversationTurn first = ask("First");
        SandboxRun cold = claim();
        assertThat(held.start(cold).cold()).isTrue();
        assertThat(held.start(cold).startedAt())
                .isEqualTo(runs.find(cold.fence().run()).orElseThrow().getStartedAt());
        transactions.executeWithoutResult(status -> kind.end(cold, SandboxRunKind.Outcome.COMPLETED));
        ConversationTurn second = ask("Second");
        SandboxRun warm = claim();
        assertThat(warm.sandbox().id()).isEqualTo(cold.sandbox().id());
        assertThat(warm.fence().runId()).isEqualTo(second.getRunId());
        assertThat(held.start(warm).cold()).isFalse();
        assertThat(turnRows.findById(first.getId()).orElseThrow().getStatus())
                .isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(turnRows.findById(second.getId()).orElseThrow().getStatus())
                .isEqualTo(ConversationTurn.Status.RUNNING);
    }

    @Test
    void shouldMeasureARetryWarmOnlyWhileTheSamePhysicalSandboxSurvives() {
        ConversationTurn first = ask("First");
        SandboxRun cold = claim();
        transactions.executeWithoutResult(status -> kind.end(cold, SandboxRunKind.Outcome.HANDED_ON));
        SandboxRun warmRetry = claim();
        assertThat(warmRetry.fence().runId()).isEqualTo(first.getRunId());
        assertThat(warmRetry.fence().epoch()).isGreaterThan(cold.fence().epoch());
        assertThat(held.start(warmRetry).cold()).isFalse();
        transactions.executeWithoutResult(status -> kind.end(warmRetry, SandboxRunKind.Outcome.COMPLETED));
        sandboxes.release(workspace.getId(), cold.sandbox().subjectKey());
        ConversationTurn second = ask("Second");
        SandboxRun replacement = claim();
        assertThat(replacement.sandbox().id()).isNotEqualTo(cold.sandbox().id());
        assertThat(replacement.fence().runId()).isEqualTo(second.getRunId());
        assertThat(held.start(replacement).cold()).isTrue();
        assertThat(turnRows.findById(second.getId()).orElseThrow().getStatus())
                .isEqualTo(ConversationTurn.Status.RUNNING);
    }

    /**
     * The turn's context build can take longer than the run's lease on a real workspace. The lease renewal and the
     * reaper lock the run's row, so the context read must hold no sandbox, turn or run row while it builds.
     */
    @Test
    void shouldRenewTheLeaseWhileTheTurnsContextIsBuilt() throws Exception {
        ConversationTurn turn = ask("Question");
        SandboxRun run = claim();
        var probe = RunLockProbe.of(runs, transactions, jdbc, run.fence())
                .alsoLocks("conversation_turn", "run_id = ?", run.fence().runId())
                .alsoLocks("agent_sandbox", "id = ?", run.sandbox().id());
        var contexts = spy(ConversationTurnFixtures.contexts(beans));
        doAnswer(call -> {
                    probe.hold();
                    return call.callRealMethod();
                })
                .when(contexts)
                .context(any());
        var slowKind = new TurnSandboxRunKind(
                ConversationTurnStarts.admitting(beans, meters),
                beans.getBean(TurnRunsAdapter.class),
                runs,
                held,
                contexts,
                turnAccess,
                turns,
                beans.getBean(ConversationTurnCompletion.class),
                beans.getBean(ObjectMapper.class),
                meters);
        assertThat(probe.during(() -> slowKind.context(run)).isObject()).isTrue();
        assertThat(turnRows.findById(turn.getId()).orElseThrow().getStatus())
                .isEqualTo(ConversationTurn.Status.RUNNING);
    }

    /** An erasure of what the workspace's turns read commits while the context is built: no answer leaves. */
    @Test
    void shouldAnswerNoContextThatAContextChangeOvertook() {
        ask("Question");
        SandboxRun run = claim();

        assertThatThrownBy(() -> held.read(run, turn -> {
                    transactions.executeWithoutResult(
                            status -> beans.publishEvent(new AgentContextChangedEvent(workspace.getId())));
                    return turn.turnId();
                }))
                .isInstanceOf(StaleRunException.class);
    }

    /**
     * While an erasure holds the workspace's context fence, a write of a turn there waits for nothing and asks the host
     * to try again; a turn of another workspace writes. After the erasure ends, the write passes.
     */
    @Test
    void shouldAnswerBusyWhileAnErasureHoldsTheWorkspacesContextFence() throws Exception {
        ConversationTurn asked = ask("Question");
        SandboxRun run = claim();
        var fence = beans.getBean(ConversationContextFence.class);
        var holding = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var eraser = Executors.newSingleThreadExecutor()) {
            var erasure = eraser.submit(() -> transactions.executeWithoutResult(status -> {
                fence.exclude(List.of(workspace.getId()));
                holding.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertThat(holding.await(30, TimeUnit.SECONDS)).isTrue();
            try {
                assertThatThrownBy(() -> held.write(run, false, turn -> turn.turnId()))
                        .isInstanceOfSatisfying(ErrorResponseException.class, busy -> {
                            assertThat(busy.getStatusCode().value()).isEqualTo(503);
                            assertThat(busy.getHeaders().getFirst(HttpHeaders.RETRY_AFTER))
                                    .isEqualTo("1");
                        });
                Boolean otherFree = transactions.execute(status -> fence.tryShare(workspace.getId() + 1_000_000));
                assertThat(otherFree).as("another workspace's fence is free").isTrue();
            } finally {
                release.countDown();
            }
            erasure.get(30, TimeUnit.SECONDS);
        }

        UUID written = held.write(run, false, turn -> turn.turnId());
        assertThat(written).isEqualTo(asked.getId());
    }

    /** A model call of the attempt is refused once the change revoked its sandbox, though its lease still runs. */
    @Test
    void shouldAdmitNoModelCallAfterAContextChangeRevokedTheSandbox() {
        ConversationTurn turn = ask("Question");
        SandboxRun run = claim();
        UUID runId = run.fence().runId();
        int epoch = run.fence().epoch();
        var before = transactions.execute(
                status -> beans.getBean(ConversationSandboxRevocations.class).admitModelCall(workspace.getId(), runId));
        assertThat(before).isEqualTo(ModelCallAdmission.ADMITTED);

        transactions.executeWithoutResult(
                status -> beans.publishEvent(new AgentContextChangedEvent(workspace.getId())));

        assertThat(turnAccess.hasLiveLease(workspace.getId(), turn.getId(), epoch, runId))
                .as("the lease runs until it expires")
                .isTrue();
        var after = transactions.execute(
                status -> beans.getBean(ConversationSandboxRevocations.class).admitModelCall(workspace.getId(), runId));
        assertThat(after).isEqualTo(ModelCallAdmission.ENDED);
    }

    /**
     * While an erasure holds the workspace's context fence, a model call of a live attempt is busy, not ended: it may
     * ask again. Once the erasure ends without a change, the call is admitted.
     */
    @Test
    void shouldAnswerBusyNotEndedWhileAnErasureHoldsTheContextFence() throws Exception {
        ask("Question");
        SandboxRun run = claim();
        UUID runId = run.fence().runId();
        var revocations = beans.getBean(ConversationSandboxRevocations.class);
        var fence = beans.getBean(ConversationContextFence.class);
        var holding = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var eraser = Executors.newSingleThreadExecutor()) {
            var erasure = eraser.submit(() -> transactions.executeWithoutResult(status -> {
                fence.exclude(List.of(workspace.getId()));
                holding.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertThat(holding.await(30, TimeUnit.SECONDS)).isTrue();
            try {
                var busy = transactions.execute(status -> revocations.admitModelCall(workspace.getId(), runId));
                assertThat(busy).isEqualTo(ModelCallAdmission.BUSY);
            } finally {
                release.countDown();
            }
            erasure.get(30, TimeUnit.SECONDS);
        }

        var admitted = transactions.execute(status -> revocations.admitModelCall(workspace.getId(), runId));
        assertThat(admitted).isEqualTo(ModelCallAdmission.ADMITTED);
    }

    @Test
    void shouldRefuseEveryWriteOfAnEarlierEpoch() {
        ask("Question");
        SandboxRun run = claim();
        var stale = new SandboxRun(
                run.sandbox(),
                new AgentRunFence(
                        run.fence().runId(), workspace.getId(), run.fence().epoch() + 1),
                run.kind(),
                run.attempt());
        assertThatThrownBy(() -> held.write(stale, false, turn -> turn.turnId()))
                .isInstanceOf(StaleRunException.class);
        assertThat(runs.find(run.fence().run()).orElseThrow().getState()).isEqualTo(AgentRunState.LEASED);
    }

    @Test
    void shouldAllowOnlyTheEndAfterTheWorkDeadline() {
        ask("Question");
        SandboxRun run = claim();
        transactions.executeWithoutResult(status -> assertThat(runs.limit(
                        run.fence(),
                        runs.conversationDeadlineClock()
                                .plus(TurnRunsAdapter.GRACE)
                                .minusSeconds(1)))
                .isTrue());
        assertThatThrownBy(() -> held.held(run, false)).isInstanceOf(ConversationTurns.StopException.class);
        assertThat(held.held(run, true).runId()).isEqualTo(run.fence().runId());
    }

    @Test
    void shouldFailTheTurnWhenItsSandboxEndsOnlyTheRun() {
        ConversationTurn turn = ask("Question");
        SandboxRun run = claim();
        assertThat(Boolean.TRUE.equals(transactions.execute(status -> kind.end(run, SandboxRunKind.Outcome.COMPLETED))))
                .isTrue();
        assertThat(turnRows.findById(turn.getId()).orElseThrow().getStatus()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(runs.find(run.fence().run()).orElseThrow().getState()).isEqualTo(AgentRunState.ENDED);
    }

    @Test
    void shouldRequeueTheTurnWhenItsSandboxHandsTheRunOn() {
        ConversationTurn turn = ask("Question");
        SandboxRun run = claim();
        transactions.executeWithoutResult(status -> {
            // The work window has closed. A handoff can still settle during the run's closing grace.
            assertThat(runs.limit(run.fence(), runs.conversationDeadlineClock().plusSeconds(10)))
                    .isTrue();
            assertThat(kind.end(run, SandboxRunKind.Outcome.HANDED_ON)).isTrue();
        });
        assertThat(turnRows.findById(turn.getId()).orElseThrow().getStatus()).isEqualTo(ConversationTurn.Status.QUEUED);
        var queued = runs.find(run.fence().run()).orElseThrow();
        assertThat(queued.getState()).isEqualTo(AgentRunState.QUEUED);
        assertThat(queued.getDeadline()).isNull();
        assertThat(queued.getAttempt()).isOne();
    }

    @Test
    void shouldLeaveTheRunningTurnForTheReaperWhenItsSandboxHandsItOnAfterTheDeadline() {
        var turn = ask("Question");
        var run = claim();
        var fence = run.fence();
        transactions.executeWithoutResult(status -> {
            var elapsed = runs.conversationDeadlineClock().minusSeconds(1);
            assertThat(runs.limit(fence, elapsed)).isTrue();
            var live = runs.find(fence.run()).orElseThrow();
            assertThat(runs.isCurrent(fence.run(), fence.epoch())).isTrue();

            assertThat(kind.end(run, SandboxRunKind.Outcome.HANDED_ON)).isFalse();

            assertThat(turnRows.findById(turn.getId()).orElseThrow().getStatus())
                    .isEqualTo(ConversationTurn.Status.RUNNING);
            var untouched = runs.find(fence.run()).orElseThrow();
            assertThat(untouched.getState()).isEqualTo(AgentRunState.LEASED);
            assertThat(untouched.getDeadline()).isEqualTo(elapsed);
            assertThat(untouched.getLeasedUntil()).isEqualTo(live.getLeasedUntil());
            assertThat(untouched.getAttempt()).isEqualTo(live.getAttempt());
        });

        AgentRunsFixtures.reaperOf(beans, fence.runId()).reap();

        assertThat(runs.find(fence.run()).orElseThrow().getStopReason()).isEqualTo(AgentRunStopReason.DEADLINE);
        var ended = turnRows.findById(turn.getId()).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(ended.getFailureCause())
                .isEqualTo("its holder did not end it within " + TurnRunsAdapter.GRACE + " after its deadline");
    }

    @Test
    void shouldAcceptTheHandoffOfALiveLegacyTurnWithoutADeadline() {
        var turn = ask("Question");
        var sandbox = sandbox();
        transactions.executeWithoutResult(status -> {
            kind.beforeWrite(sandbox);
            var lease = AgentRunsFixtures.withoutTurnCap(beans)
                    .claimSubject(workspace.getId(), sandbox.subjectKey(), Set.of(AgentRunKind.TURN))
                    .orElseThrow();
            assertThat(turns.start(workspace.getId(), lease.runId(), lease.epoch()))
                    .isPresent();
            assertThat(runs.find(lease.fence().run()).orElseThrow().getDeadline())
                    .isNull();

            assertThat(kind.end(
                            new SandboxRun(sandbox, lease.fence(), lease.kind(), lease.attempt()),
                            SandboxRunKind.Outcome.HANDED_ON))
                    .isTrue();
        });
        assertThat(turnRows.findById(turn.getId()).orElseThrow().getStatus()).isEqualTo(ConversationTurn.Status.QUEUED);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldFenceBothReplicasWhenConversationHistoryIsRemoved(boolean retention) throws Exception {
        String secret = "words held by the sibling search";
        var entries = beans.getBean(ConversationEntryService.class);
        long workspaceId = workspace.getId();
        var parent =
                entries.append(workspaceId, conversation.getId(), ConversationLedgerFixtures.hephaestus("First fork"));
        var sibling =
                entries.append(workspaceId, conversation.getId(), ConversationLedgerFixtures.hephaestus("Second fork"));
        var source = conversations.openThread(workspaceId, parent.getId());
        var consumer = conversations.openThread(workspaceId, sibling.getId());
        var removed = ask(source, secret).question();

        var colleague = persistUser("unrelated-" + UUID.randomUUID());
        ensureMembership(workspace, colleague, Membership.WorkspaceRole.MEMBER);
        var other = conversations.findOrCreateMain(workspaceId, accountId(colleague));
        var otherTurn = ask(other, "Unrelated question").turn();
        var otherRun = claim(other);
        var active = ask(consumer, "Search the other fork").turn();
        var activeRun = claim(consumer);
        var idleSourceCopy = sandbox(source);
        var query = new ConversationSearch.SearchQuery(null, ConversationSearch.SearchScope.ALL, null, null, 20);
        var searches = beans.getBean(ConversationSearch.class);
        var hits = held.read(
                activeRun,
                turn -> searches.search(
                        workspaceId, turn.conversationId(), query, Set.of(ConversationEntry.Surface.values())));
        assertThat(hits).anyMatch(hit -> hit.entryId().equals(removed.getId()));

        var mapper = beans.getBean(ObjectMapper.class);
        var update = ConversationPartialUpdates.whole(partialAnswer(mapper, secret));
        var control = ConversationPartialUpdates.whole(partialAnswer(mapper, "unrelated partial"));
        var published = beans.getBean(SharedEventRecorder.class);
        var replicas = List.of(new ConversationReplica(beans), new ConversationReplica(beans));
        for (var reply : List.of(activeRun, otherRun)) {
            var id = reply.equals(activeRun) ? active.getId() : otherTurn.getId();
            updatePartial(reply, id, reply.equals(activeRun) ? update : control);
            var frames = published.of(
                    ConversationLedgerEvents.ProgressChanged.class,
                    ConversationLedgerEvents.ProgressChanged::turnId,
                    id);
            assertThat(frames).isNotEmpty();
            replicas.forEach(replica -> frames.forEach(replica::deliver));
        }
        var delayed = published.of(
                ConversationLedgerEvents.ProgressChanged.class,
                ConversationLedgerEvents.ProgressChanged::turnId,
                active.getId());
        // Both readers with a live stream signed in: fixture accounts start unclaimed, and the stream admits only an
        // active account (MentorAuthorization.captureApp), as tokens issue only to one.
        jdbc.update(
                "UPDATE account SET status = 'ACTIVE' WHERE id IN (?, ?)", developerAccountId, other.getAccountId());
        for (var replica : replicas) {
            assertThat(ConversationReplicaStreams.reconnect(beans, replica, workspaceId, developerAccountId))
                    .contains(secret);
        }

        ConversationReplicaStreams.removeWhileSending(
                beans, replicas.getFirst(), workspaceId, developerAccountId, () -> {
                    if (retention) {
                        jdbc.update(
                                "UPDATE conversation_entry SET created_at = '2001-01-01' WHERE id = ?",
                                removed.getId());
                        beans.getBean(ConversationRetentionSweeper.class).sweepNow();
                    } else {
                        entries.deleteMessage(workspaceId, removed.getId());
                    }
                });

        assertThat(sandboxes.hasLive(workspaceId, activeRun.sandbox().subjectKey()))
                .isFalse();
        assertThat(sandboxes.hasLive(workspaceId, idleSourceCopy.subjectKey())).isFalse();
        assertThat(sandboxes.hasLive(workspaceId, otherRun.sandbox().subjectKey()))
                .isTrue();
        assertThat(turnAccess.hasLiveLease(
                        workspaceId,
                        active.getId(),
                        activeRun.fence().epoch(),
                        activeRun.fence().runId()))
                .isFalse();
        assertThatThrownBy(() -> kind.context(activeRun)).isInstanceOf(StaleRunException.class);
        assertThatThrownBy(() -> updatePartial(activeRun, active.getId(), update))
                .isInstanceOf(ConversationLeaseLostException.class);
        assertThat(published.of(
                        ConversationLedgerEvents.ProgressChanged.class,
                        ConversationLedgerEvents.ProgressChanged::turnId,
                        active.getId()))
                .isEqualTo(delayed);

        for (var replica : replicas) {
            // Neither replica has heard the removal. Both the replay and the reconnect use the database fence.
            delayed.forEach(replica::deliver);
            assertThat(ConversationReplicaStreams.reconnect(beans, replica, workspaceId, developerAccountId))
                    .contains("\"scopeEpoch\":1")
                    .doesNotContain(secret, active.getId().toString());
            assertThat(ConversationReplicaStreams.reconnect(beans, replica, workspaceId, other.getAccountId()))
                    .contains("unrelated partial");
        }
        var ending = new ConversationTurnService.Ending(
                ConversationTurn.Status.DONE,
                List.of(ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), secret)),
                partialAnswer(mapper, secret),
                null);
        assertThatThrownBy(() -> turns.end(
                        workspaceId,
                        active.getId(),
                        activeRun.fence().epoch(),
                        activeRun.fence().runId(),
                        ending))
                .isInstanceOf(ConversationLeaseLostException.class);
        assertThat(beans.getBean(ConversationAccess.class).answered(workspaceId, active.getId()))
                .isFalse();

        // A current lease cannot make an old-epoch frame current. It must leave the fresh partial intact.
        var fresh = ask(consumer, "A new reply").turn();
        var freshRun = claim(consumer);
        updatePartial(freshRun, fresh.getId(), ConversationPartialUpdates.whole(partialAnswer(mapper, "new partial")));
        var freshFrames = published.of(
                ConversationLedgerEvents.ProgressChanged.class,
                ConversationLedgerEvents.ProgressChanged::turnId,
                fresh.getId());
        for (var replica : replicas) {
            freshFrames.forEach(replica::deliver);
            for (var frame : delayed) {
                replica.deliver(new ConversationLedgerEvents.ProgressChanged(
                        frame.workspaceId(),
                        frame.conversationId(),
                        frame.accountId(),
                        fresh.getId(),
                        frame.surface(),
                        freshRun.fence().epoch(),
                        frame.scopeEpoch(),
                        frame.sequence(),
                        frame.index(),
                        frame.count(),
                        frame.data()));
            }
            assertThat(ConversationReplicaStreams.reconnect(beans, replica, workspaceId, developerAccountId))
                    .contains("new partial")
                    .doesNotContain(secret);
        }
    }

    private static ObjectNode partialAnswer(ObjectMapper mapper, String text) {
        var answer = mapper.createObjectNode().put("activity", "writing");
        answer.putArray("messages")
                .addObject()
                .putArray("content")
                .addObject()
                .put("type", "text")
                .put("text", text);
        return answer;
    }

    /**
     * An access change that a cause announces reaches the sandbox through the application's own listeners: the
     * revocation commits with it, and the running attempt's next write is refused.
     */
    @Test
    void shouldRevokeTheSandboxAndRefuseTheRunningAttemptWhenAnAccessChangeIsAnnounced() {
        ask("Question");
        SandboxRun run = claim();

        transactions.executeWithoutResult(
                status -> beans.publishEvent(new AgentContextChangedEvent(workspace.getId())));

        assertThat(sandboxes.hasLive(workspace.getId(), run.sandbox().subjectKey()))
                .isFalse();
        assertThatThrownBy(() -> held.write(run, true, turn -> turn.turnId())).isInstanceOf(StaleRunException.class);
    }

    /** A change that nobody wrapped in a transaction still revokes: the listener has a fallback. */
    @Test
    void shouldRevokeTheSandboxWhenAnAccessChangeIsAnnouncedWithoutATransaction() {
        ask("Question");
        SandboxRun run = claim();

        beans.publishEvent(new ConversationLedgerEvents.ContextChanged(workspace.getId()));

        assertThat(sandboxes.hasLive(workspace.getId(), run.sandbox().subjectKey()))
                .isFalse();
    }

    /**
     * The credentials end with the change, not after it. A revocation after the commit would leave a moment in which the
     * change is visible and the sandbox still reads.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRevokeTheSandboxInTheTransactionBeforeTheChangeCommits(boolean historyRemoved) {
        ask("Question");
        SandboxRun run = claim();
        var liveAtTheCommit = new AtomicBoolean(true);

        transactions.executeWithoutResult(status -> {
            beans.publishEvent(
                    historyRemoved
                            ? new ConversationLedgerEvents.ScopeChanged(workspace.getId(), developerAccountId)
                            : new ConversationLedgerEvents.ContextChanged(workspace.getId()));
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCompletion() {
                    liveAtTheCommit.set(
                            sandboxes.hasLive(workspace.getId(), run.sandbox().subjectKey()));
                }
            });
        });

        assertThat(liveAtTheCommit).isFalse();
    }

    @Test
    void shouldKeepTheSandboxWhenTheAccessChangeRollsBack() {
        ask("Question");
        SandboxRun run = claim();

        transactions.executeWithoutResult(status -> {
            beans.publishEvent(new ConversationLedgerEvents.ContextChanged(workspace.getId()));
            beans.publishEvent(new ConversationLedgerEvents.ScopeChanged(workspace.getId(), developerAccountId));
            status.setRollbackOnly();
        });

        assertThat(sandboxes.hasLive(workspace.getId(), run.sandbox().subjectKey()))
                .isTrue();
    }

    /** Only the sandboxes of the developer whose history went away lose their credentials. */
    @Test
    void shouldRevokeTheSandboxOfTheDeveloperWhoseHistoryIsRemoved() {
        ask("Question");
        SandboxRun run = claim();

        transactions.executeWithoutResult(status -> beans.publishEvent(
                new ConversationLedgerEvents.ScopeChanged(workspace.getId(), developerAccountId + 1_000_000)));
        assertThat(sandboxes.hasLive(workspace.getId(), run.sandbox().subjectKey()))
                .isTrue();

        transactions.executeWithoutResult(status ->
                beans.publishEvent(new ConversationLedgerEvents.ScopeChanged(workspace.getId(), developerAccountId)));
        assertThat(sandboxes.hasLive(workspace.getId(), run.sandbox().subjectKey()))
                .isFalse();
    }

    /** A workspace can lose a repository's kept work without a monitor, so no monitoring change announces it. */
    @Test
    void shouldRevokeTheSandboxAndRefuseTheRunningAttemptWhenARepositoryIsWithdrawn() {
        ask("Question");
        SandboxRun run = claim();

        var withdrawn = new RepositoryWithdrawnFromWorkspaceEvent(workspace.getId(), List.of(5L));
        transactions.executeWithoutResult(status -> beans.publishEvent(withdrawn));

        assertThat(sandboxes.hasLive(workspace.getId(), run.sandbox().subjectKey()))
                .isFalse();
        assertThatThrownBy(() -> held.write(run, true, turn -> turn.turnId())).isInstanceOf(StaleRunException.class);
    }

    /**
     * A developer's AI-choice change reaches the sandboxes of their workspaces through the application's own listeners,
     * entered through the account directory.
     */
    @Test
    void shouldRevokeTheSandboxAndRefuseTheRunningAttemptWhenTheDeveloperChangesTheirAiChoice() {
        ask("Question");
        SandboxRun run = claim();

        // Only a developer who signed in can choose: the fixture's account starts unclaimed.
        jdbc.update("UPDATE account SET status = 'ACTIVE' WHERE id = ?", developerAccountId);
        beans.getBean(AccountDirectory.class).setAiChoice(developerAccountId, AiChoice.NO_AI, "2026-12-23");

        assertThat(sandboxes.hasLive(workspace.getId(), run.sandbox().subjectKey()))
                .isFalse();
        assertThatThrownBy(() -> held.write(run, true, turn -> turn.turnId())).isInstanceOf(StaleRunException.class);
    }

    @Test
    void shouldRevokeTheWorkspacesConversationSandboxInTheAccessChangeTransaction() {
        ask("Question");
        SandboxRun run = claim();
        var review = sandboxes.ensure(workspace.getId(), "review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        var revoker = beans.getBean(ConversationSandboxRevoker.class);
        transactions.executeWithoutResult(
                status -> revoker.contextChanged(new ConversationLedgerEvents.ContextChanged(workspace.getId())));
        assertThat(sandboxes.hasLive(workspace.getId(), run.sandbox().subjectKey()))
                .isFalse();
        assertThat(sandboxes.hasLive(workspace.getId(), review.subjectKey())).isTrue();
        assertThatThrownBy(() -> held.write(run, false, turn -> turn.turnId())).isInstanceOf(StaleRunException.class);
        assertThat(Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT state FROM agent_sandbox WHERE id = ?",
                        String.class,
                        run.sandbox().id())))
                .isEqualTo("DELETING");
    }

    @Test
    void shouldRefuseContextCaptureBeforePersonAndRowLocksWhileErasureOwnsTheCopyFence() {
        ConversationTurn turn = ask("Question");
        SandboxRun run = claim();
        var removals = mock(Removals.class);
        var copyFence = beans.getBean(PersonDataCopyFence.class);
        var observed = new ConversationTurns(
                turnAccess,
                beans.getBean(ConversationAccess.class),
                removals,
                copyFence,
                runs,
                turns,
                sandboxes,
                transactions);
        var captured = new AtomicBoolean();
        try (var erasure = copyFence.erase()) {
            assertThat(erasure).isNotNull();
            assertThatThrownBy(() -> observed.write(run, false, held -> {
                        captured.set(true);
                        return held.turnId();
                    }))
                    .isInstanceOfSatisfying(
                            ErrorResponseException.class,
                            failure ->
                                    assertThat(failure.getStatusCode().value()).isEqualTo(503));
        }
        verifyNoInteractions(removals);
        assertThat(captured).isFalse();
        assertThat(turnRows.findById(turn.getId()).orElseThrow().getStatus())
                .isEqualTo(ConversationTurn.Status.RUNNING);
        assertThat(runs.find(run.fence().run()).orElseThrow().getState()).isEqualTo(AgentRunState.LEASED);
        assertThat(sandboxes.hasLive(workspace.getId(), run.sandbox().subjectKey()))
                .isTrue();
    }

    @Test
    void shouldLetAccessRevocationCommitWhileAClaimWaitsForThePersonDataFence() throws Exception {
        ConversationTurn turn = ask("Question");
        var sandbox = sandbox();
        var removals = beans.getBean(PersonRemovals.class);
        var identities = jdbc.query(
                "SELECT provider_id,provider_user_key,NULLIF(provider_team_id,'') FROM identity WHERE account_id=?",
                (row, index) ->
                        new PersonIdentity(row.getLong(1), Objects.requireNonNull(row.getString(2)), row.getString(3)),
                conversation.getAccountId());
        assertThat(identities).isNotEmpty();
        var entered = new CountDownLatch(1);
        var observedRemovals = mock(Removals.class);
        Mockito.doAnswer(call -> {
                    entered.countDown();
                    return removals.holdForAccount(call.getArgument(0), Removals.AccountWrite.CONTENT);
                })
                .when(observedRemovals)
                .holdForAccount(conversation.getAccountId(), Removals.AccountWrite.CONTENT);
        var observed = new ConversationTurns(
                turnAccess,
                beans.getBean(ConversationAccess.class),
                observedRemovals,
                ConversationTurnFixtures.waitingCopies(beans),
                runs,
                turns,
                sandboxes,
                transactions);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var claimed = Objects.requireNonNull(transactions.execute(status -> {
                removals.holdForErasure(identities);
                var future = executor.submit(() -> sandboxes.lease(
                        sandbox,
                        Set.of(AgentRunKind.TURN),
                        () -> observed.beforeWrite(sandbox),
                        lease -> kind.claimed(sandbox, lease)));
                try {
                    assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
                beans.getBean(ConversationSandboxRevoker.class)
                        .contextChanged(new ConversationLedgerEvents.ContextChanged(workspace.getId()));
                return future;
            }));
            assertThat(claimed.get(5, TimeUnit.SECONDS)).isEmpty();
        }
        assertThat(sandboxes.hasLive(workspace.getId(), sandbox.subjectKey())).isFalse();
        assertThat(turnRows.findById(turn.getId()).orElseThrow().getStatus()).isEqualTo(ConversationTurn.Status.QUEUED);
    }
}
