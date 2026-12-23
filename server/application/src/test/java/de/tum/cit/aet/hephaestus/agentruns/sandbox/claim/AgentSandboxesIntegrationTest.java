package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptKeyFixtures;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptSigningKey;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenVerifier;
import de.tum.cit.aet.hephaestus.agentruns.attempt.SandboxJwt;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLease;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@DisplayName("Agent sandboxes over PostgreSQL Integration")
class AgentSandboxesIntegrationTest extends BaseIntegrationTest {

    private static final String ADDRESS = "10.42.0.7";

    @Autowired
    private AgentSandboxRepository repository;

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private AgentRuns runs;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private final FakeSandboxClaims claims = new FakeSandboxClaims();
    private final AttemptSigningKey key = AttemptSigningKey.generate();
    private final AttemptTokenVerifier verifier =
            new AttemptTokenVerifier(AttemptKeyFixtures.keyring(key), new SimpleMeterRegistry());
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private AgentSandboxes sandboxes;
    private long workspace;

    @BeforeEach
    void setUp() {
        sandboxes = new AgentSandboxes(
                repository,
                workspaceLocks,
                runs,
                claims,
                new AttemptTokenIssuer(AttemptKeyFixtures.keyring(key)),
                transactions,
                "http://hephaestus-sandbox-gateway.hephaestus.svc:8081",
                host -> "10.43.0.12",
                meters);
        workspace = workspaces
                .save(TestEntities.activeWorkspace("sandboxes-" + UUID.randomUUID()))
                .getId();
    }

    /** Each limit of the capacity home at its floor of one second, except the idle limit of a conversation. */
    private AgentSandboxReaper reaper(Duration conversationIdle) {
        return reaper(Duration.ofSeconds(1), conversationIdle);
    }

    private AgentSandboxReaper reaper(Duration start, Duration conversationIdle) {
        return new AgentSandboxReaper(
                repository,
                sandboxes,
                claims,
                new AgentCapacityProperties(
                        Duration.ofMinutes(5),
                        Duration.ofSeconds(60),
                        null,
                        Duration.ofSeconds(25),
                        5,
                        Duration.ofMinutes(10),
                        Duration.ofSeconds(30),
                        start,
                        Duration.ofSeconds(1),
                        conversationIdle,
                        Duration.ofHours(2)),
                transactions,
                meters);
    }

    private AgentSandboxes.LiveSandbox ensure(String subject, AgentSandboxKind kind) {
        return sandboxes.ensure(workspace, subject, kind, Instant.now().plus(Duration.ofHours(1)));
    }

    private SandboxJwt token(AgentSandboxes.LiveSandbox sandbox) {
        String token = Objects.requireNonNull(claims.created.get(claimName(sandbox)))
                .env()
                .get(AgentSandboxes.TOKEN_ENV);
        return verifier.verifySandbox(Objects.requireNonNull(token));
    }

    private String claimName(AgentSandboxes.LiveSandbox sandbox) {
        return AgentSandboxes.claimName(sandbox.id());
    }

    private void queueRun(String subject) {
        transactions.executeWithoutResult(
                status -> runs.enqueue(workspace, AgentRunKind.REVIEW, AgentRunBand.BATCH, subject, null));
    }

    private static void waitPast(Duration limit) {
        try {
            Thread.sleep(limit.plusMillis(200).toMillis()); // NOPMD - outlives the limit on purpose
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    void shouldRequestOneSandboxWithItsClaimForASubjectAndAnswerItAgainUntilItIsTakenBack() {
        var first = ensure("review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        var again = sandboxes.ensure(
                workspace,
                first.subjectKey(),
                AgentSandboxKind.REVIEW,
                Instant.now().plus(Duration.ofHours(2)));

        assertThat(again).isEqualTo(first);
        assertThat(claims.creates).containsExactly(claimName(first));
        var claim = Objects.requireNonNull(claims.created.get(claimName(first)));
        assertThat(claim.kind()).isEqualTo(AgentSandboxKind.REVIEW);
        assertThat(claim.sandboxId()).isEqualTo(first.id());
        assertThat(claim.env())
                .containsEntry(AgentSandboxes.GATEWAY_ENV, "http://10.43.0.12:8081")
                .containsKey(AgentSandboxes.TOKEN_ENV);
        var token = token(first);
        assertThat(token.sandboxId()).isEqualTo(first.id());
        assertThat(token.workspaceId()).isEqualTo(workspace);
        assertThat(token.subjectKey()).isEqualTo(first.subjectKey());
    }

    @Test
    void shouldRequestOneSandboxWhenTwoReplicasAskForTheSameSubjectAtOnce() throws Exception {
        String subject = "review:" + UUID.randomUUID();
        try (var pool = Executors.newFixedThreadPool(4)) {
            var asked = new ArrayList<Future<AgentSandboxes.LiveSandbox>>();
            for (int i = 0; i < 4; i++) asked.add(pool.submit(() -> ensure(subject, AgentSandboxKind.REVIEW)));
            var answered = new ArrayList<AgentSandboxes.LiveSandbox>();
            for (var future : asked) answered.add(future.get());
            assertThat(answered)
                    .map(AgentSandboxes.LiveSandbox::id)
                    .containsOnly(answered.getFirst().id());
        }
        assertThat(claims.creates).hasSize(1);
    }

    /**
     * A request that waits behind a suspension, as a person-data erasure suspends a personal space, gets no sandbox once
     * the suspension commits: no claim can appear after the erasure deleted the workspace's sandboxes.
     */
    @Test
    void shouldGiveNoSandboxToAWorkspaceThatWasSuspendedWhileItsRequestWaited() throws Exception {
        String subject = "conversation:" + UUID.randomUUID();
        var suspended = new CountDownLatch(1);
        var commit = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<?> suspension = pool.submit(() -> transactions.executeWithoutResult(status -> {
                jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace);
                suspended.countDown();
                await(commit);
            }));
            assertThat(suspended.await(20, TimeUnit.SECONDS)).isTrue();
            Future<AgentSandboxes.LiveSandbox> request =
                    pool.submit(() -> ensure(subject, AgentSandboxKind.CONVERSATION));
            awaitWorkspaceLockWaiter(request, "%FROM workspace WHERE id%FOR SHARE%");
            commit.countDown();
            suspension.get(20, TimeUnit.SECONDS);

            assertThatThrownBy(() -> request.get(20, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(AgentSandboxes.InactiveWorkspaceException.class);
        } finally {
            commit.countDown();
        }
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_sandbox WHERE workspace_id = ?", Long.class, workspace))
                .isZero();
        assertThat(claims.creates).isEmpty();
    }

    /**
     * A suspension waits for a request that saw the workspace active, so the sandbox it requests is in the table when
     * the erasure looks for the workspace's sandboxes to delete.
     */
    @Test
    void shouldHoldASuspensionUntilARequestThatSawTheWorkspaceActiveCommits() throws Exception {
        var held = new CountDownLatch(1);
        var commit = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<Boolean> request = pool.submit(() -> transactions.execute(status -> {
                boolean active = workspaceLocks.holdActive(workspace);
                held.countDown();
                await(commit);
                return active;
            }));
            assertThat(held.await(20, TimeUnit.SECONDS)).isTrue();
            Future<Integer> suspension = pool.submit(() -> transactions.execute(
                    status -> jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace)));
            awaitWorkspaceLockWaiter(suspension, "%UPDATE workspace SET status%");
            commit.countDown();

            assertThat(request.get(20, TimeUnit.SECONDS)).isTrue();
            assertThat(suspension.get(20, TimeUnit.SECONDS)).isOne();
        } finally {
            commit.countDown();
        }
        Boolean activeAfter = transactions.execute(status -> workspaceLocks.holdActive(workspace));
        assertThat(activeAfter).isFalse();
    }

    /**
     * An erasure that takes a sandbox back while its claim is being created finds no claim to delete. The request then
     * finds its row gone and deletes the claim it created.
     */
    @Test
    void shouldDeleteAClaimWhoseSandboxWasTakenBackWhileTheClaimWasCreated() {
        String subject = "conversation:" + UUID.randomUUID();
        claims.beforeCreate = () -> sandboxes.release(workspace, subject);

        assertThatThrownBy(() -> ensure(subject, AgentSandboxKind.CONVERSATION))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("taken back as its claim was created");

        assertThat(claims.creates).hasSize(1);
        assertThat(claims.created).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_sandbox WHERE workspace_id = ?", Long.class, workspace))
                .isZero();
    }

    private void awaitWorkspaceLockWaiter(Future<?> watched, String statement) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            if (watched.isDone()) {
                watched.get();
                throw new AssertionError("the operation completed before the other transaction committed");
            }
            Long waiting = jdbc.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE ?",
                    Long.class,
                    statement);
            if (waiting != null && waiting > 0) return;
            Thread.sleep(20); // NOPMD - poll interval of a bounded wait
        }
        throw new AssertionError("the operation never waited for the other transaction");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("release timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    void shouldBindTheAddressAndMakeTheSandboxReadyOnItsFirstCall() {
        var sandbox = ensure("conversation:" + UUID.randomUUID(), AgentSandboxKind.CONVERSATION);
        assertThat(repository.findById(sandbox.id()).orElseThrow().getAddress()).isNull();

        assertThat(sandboxes.authenticate(token(sandbox), ADDRESS).sandbox()).contains(sandbox);
        var bound = repository.findById(sandbox.id()).orElseThrow();
        assertThat(bound.getState()).isEqualTo(AgentSandboxState.READY);
        assertThat(bound.getAddress()).isEqualTo(ADDRESS);
    }

    @Test
    void shouldRefuseToChangeTheAddressOfAReadySandbox() {
        var sandbox = ensure("review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(sandbox), ADDRESS);

        assertThatThrownBy(() ->
                        jdbc.update("UPDATE agent_sandbox SET address = ? WHERE id = ?", "10.42.0.8", sandbox.id()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("a sandbox binds its address when it becomes ready");
        assertThat(repository.findById(sandbox.id()).orElseThrow().getAddress()).isEqualTo(ADDRESS);
    }

    @Test
    void shouldTakeBackAReadySandboxWithoutAnAddressAtItsNextCall() {
        var sandbox = ensure("review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        // A server of the previous release makes a sandbox READY without binding its address.
        jdbc.update("UPDATE agent_sandbox SET state = 'READY' WHERE id = ?", sandbox.id());

        var unbound = sandboxes.authenticate(token(sandbox), ADDRESS);
        assertThat(unbound.sandbox()).isEmpty();
        assertThat(unbound.foreignAddress())
                .as("an upgrade leftover is no foreign address")
                .isFalse();
        assertThat(state(sandbox)).isEqualTo("DELETING");
    }

    @Test
    void shouldRefuseTheTokenOfASandboxThatWasTakenBackAndRequestANewOne() {
        var sandbox = ensure("conversation:" + UUID.randomUUID(), AgentSandboxKind.CONVERSATION);
        var token = token(sandbox);

        sandboxes.release(workspace, sandbox.subjectKey());

        assertThat(sandboxes.authenticate(token, ADDRESS).sandbox()).isEmpty();
        assertThat(claims.created).doesNotContainKey(claimName(sandbox));
        assertThat(repository.findById(sandbox.id())).isEmpty();
        var next = ensure(sandbox.subjectKey(), AgentSandboxKind.CONVERSATION);
        assertThat(next.id()).isNotEqualTo(sandbox.id());
    }

    @Test
    void shouldRevokeASandboxInItsCallersTransactionAndLeaveItsClaimToTheReaper() {
        var sandbox = ensure("review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        var token = token(sandbox);
        assertThat(sandboxes.authenticate(token, ADDRESS).sandbox()).isPresent();

        assertThatThrownBy(() -> sandboxes.revoke(sandbox, AgentSandboxes.Revocation.UNISOLATED))
                .isInstanceOf(IllegalStateException.class);
        transactions.executeWithoutResult(status -> sandboxes.revoke(sandbox, AgentSandboxes.Revocation.UNISOLATED));

        assertThat(sandboxes.authenticate(token, ADDRESS).sandbox()).isEmpty();
        assertThat(claims.created).containsKey(claimName(sandbox));
        assertThat(meters.counter("agent.sandbox.revoked", "reason", "unisolated")
                        .count())
                .isEqualTo(1.0);
        reaper(Duration.ofMinutes(15)).reap();
        assertThat(claims.created).doesNotContainKey(claimName(sandbox));
    }

    @Test
    void shouldRefuseATokenThatNamesAnotherSubjectOrWorkspaceThanItsSandbox() {
        var sandbox = ensure("review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        var token = token(sandbox);

        assertThat(sandboxes
                        .authenticate(
                                new SandboxJwt(
                                        token.sandboxId(),
                                        token.workspaceId(),
                                        "review:other",
                                        token.jti(),
                                        token.expiresAt()),
                                ADDRESS)
                        .sandbox())
                .isEmpty();
        assertThat(sandboxes
                        .authenticate(
                                new SandboxJwt(
                                        token.sandboxId(),
                                        token.workspaceId() + 1,
                                        token.subjectKey(),
                                        token.jti(),
                                        token.expiresAt()),
                                ADDRESS)
                        .sandbox())
                .isEmpty();
    }

    @Test
    void shouldNotCountACallThatLeasesNothingAsUseSoAPollingSandboxStillGoesIdle() {
        var sandbox = ensure("review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        var token = token(sandbox);
        assertThat(sandboxes.authenticate(token, ADDRESS).sandbox()).contains(sandbox);
        waitPast(Duration.ofSeconds(1));
        // A poll of the gateway after the idle limit: the sandbox answers, but it leased nothing.
        assertThat(sandboxes.authenticate(token, ADDRESS).sandbox()).contains(sandbox);
        assertThat(sandboxes.lease(sandbox, Set.of(AgentRunKind.REVIEW), lease -> true))
                .isEmpty();

        reaper(Duration.ofHours(1)).reap();

        assertThat(repository.findById(sandbox.id())).isEmpty();
    }

    @Test
    void shouldCorrelateAClaimAndRestoreItsCallersContextOnSuccessAndFailure() {
        var enclosing = MDC.getCopyOfContextMap();
        try {
            var previous = Map.of(
                    StructuredLogKeys.WORKSPACE_ID,
                    "enclosing-workspace",
                    StructuredLogKeys.REVIEW_ID,
                    "enclosing-review");
            for (boolean fail : List.of(false, true)) {
                String reviewId = UUID.randomUUID().toString();
                String subject = "review:" + reviewId;
                queueRun(subject);
                var sandbox = ensure(subject, AgentSandboxKind.REVIEW);
                sandboxes.authenticate(token(sandbox), ADDRESS);
                MDC.setContextMap(previous);
                Predicate<AgentRunLease> claimed = lease -> {
                    assertThat(MDC.getCopyOfContextMap())
                            .containsEntry(StructuredLogKeys.WORKSPACE_ID, Long.toString(workspace))
                            .containsEntry(StructuredLogKeys.SUBJECT_KEY, subject)
                            .containsEntry(
                                    StructuredLogKeys.RUN_ID, lease.runId().toString())
                            .containsEntry(StructuredLogKeys.RUN_EPOCH, Integer.toString(lease.epoch()))
                            .containsEntry(StructuredLogKeys.REVIEW_ID, reviewId);
                    if (fail) throw new IllegalStateException("claim failed");
                    return true;
                };
                if (fail) {
                    assertThatThrownBy(() -> sandboxes.lease(sandbox, Set.of(AgentRunKind.REVIEW), claimed))
                            .isInstanceOf(IllegalStateException.class)
                            .hasMessage("claim failed");
                } else {
                    assertThat(sandboxes.lease(sandbox, Set.of(AgentRunKind.REVIEW), claimed))
                            .isPresent();
                }
                assertThat(MDC.getCopyOfContextMap()).isEqualTo(previous);
            }
        } finally {
            if (enclosing == null) MDC.clear();
            else MDC.setContextMap(enclosing);
        }
    }

    @Test
    void shouldAnswerTheDeadlineThatTheClaimHookWroteSoTheDriverTimesTheRun() {
        String subject = "review:" + UUID.randomUUID();
        queueRun(subject);
        var sandbox = ensure(subject, AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(sandbox), ADDRESS);
        var bound = Instant.now().plus(Duration.ofMinutes(11)).truncatedTo(ChronoUnit.MICROS);

        assertThat(sandboxes.lease(sandbox, Set.of(AgentRunKind.REVIEW), lease -> runs.limit(lease.fence(), bound)))
                .hasValueSatisfying(lease -> assertThat(lease.deadline()).isEqualTo(bound));
    }

    @Test
    void shouldLeaseARunOnlyOfTheOfferedKindsAndOnlyWhenItsKindTakesIt() {
        String subject = "review:" + UUID.randomUUID();
        queueRun(subject);
        var sandbox = ensure(subject, AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(sandbox), ADDRESS);

        assertThat(sandboxes.lease(sandbox, Set.of(), lease -> true)).isEmpty();
        assertThat(sandboxes.lease(sandbox, Set.of(AgentRunKind.REVIEW_COMPOSE), lease -> true))
                .isEmpty();
        assertThat(runState(subject)).isEqualTo("QUEUED");

        // A kind that finds its work gone ends the run in the transaction of the lease, and the sandbox gets none.
        assertThat(sandboxes.lease(
                        sandbox,
                        Set.of(AgentRunKind.REVIEW),
                        lease -> runs.end(lease.fence(), AgentRunStopReason.COMPLETED) != AgentRuns.EndOutcome.ENDED))
                .isEmpty();
        assertThat(runState(subject)).isEqualTo("ENDED");

        queueRun(subject);
        assertThat(sandboxes.lease(sandbox, Set.of(AgentRunKind.REVIEW), lease -> true))
                .hasValueSatisfying(lease -> assertThat(lease.kind()).isEqualTo(AgentRunKind.REVIEW));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRollBackAClaimWhenItsPullExpiresBeforeCommit(boolean held) {
        String subject = "review:" + UUID.randomUUID();
        var run = queueReview(subject);
        var sandbox = ensure(subject, AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(sandbox), ADDRESS);
        var remaining = new AtomicLong(Duration.ofSeconds(20).toNanos());

        var leases = events(
                () -> assertThat(sandboxes.lease(
                                sandbox, Set.of(AgentRunKind.REVIEW), remaining::get, () -> {}, lease -> {
                                    if (held)
                                        assertThat(runs.requeue(
                                                        lease.fence(),
                                                        AgentRuns.Charge.FREE,
                                                        Duration.ofMinutes(1),
                                                        AgentRunHold.MODEL_POOL))
                                                .isTrue();
                                    remaining.set(0);
                                    return !held;
                                }))
                        .isEmpty(),
                AgentSandboxes.class,
                "agent.sandbox.leased",
                sandbox.claimName());

        assertThat(leases).isEmpty();
        assertThat(runs.isHeld(run)).isFalse();
        assertThat(runState(subject)).isEqualTo("QUEUED");
        assertThat(sandboxes.isLive(sandbox)).isTrue();
        assertThat(claims.created).containsKey(claimName(sandbox));
        assertThat(meters.counter(AgentMetrics.AGENT_SANDBOX_REVOKED, "reason", "run_held")
                        .count())
                .isZero();
        assertThat(sandboxes.lease(sandbox, Set.of(AgentRunKind.REVIEW), lease -> true))
                .hasValueSatisfying(lease -> assertThat(lease.epoch()).isEqualTo(1));
    }

    @Test
    void shouldAbortABlockedClaimAtItsDatabaseDeadline() {
        String subject = "review:" + UUID.randomUUID();
        var run = queueReview(subject);
        var sandbox = ensure(subject, AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(sandbox), ADDRESS);
        long lock = run.id().getLeastSignificantBits();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            transactions.executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT 1 FROM pg_advisory_xact_lock(?)", Integer.class, lock);
                var blocked = executor.submit(() -> sandboxes.lease(
                        sandbox, Set.of(AgentRunKind.REVIEW), Duration.ofSeconds(2)::toNanos, () -> {}, lease -> {
                            jdbc.queryForObject("SELECT 1 FROM pg_advisory_xact_lock(?)", Integer.class, lock);
                            return true;
                        }));
                assertThatThrownBy(() -> blocked.get(6, TimeUnit.SECONDS))
                        .rootCause()
                        .isInstanceOfSatisfying(
                                SQLException.class,
                                sql -> assertThat(sql.getSQLState()).isEqualTo("25P04"));
            });
        }
        assertThat(runState(subject)).isEqualTo("QUEUED");
        assertThat(sandboxes.lease(sandbox, Set.of(AgentRunKind.REVIEW), lease -> true))
                .hasValueSatisfying(lease -> assertThat(lease.epoch()).isEqualTo(1));
    }

    private String runState(String subject) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT state FROM agent_run WHERE concurrency_key = ? ORDER BY created_at DESC LIMIT 1",
                String.class,
                subject));
    }

    @Test
    void shouldLeaveANewerSandboxOfTheSubjectAloneWhenAnOlderOnesClaimFails() {
        String subject = "review:" + UUID.randomUUID();
        var older = ensure(subject, AgentSandboxKind.REVIEW);
        // The reaper took the older sandbox back while its claim was being created, and another replica requested a
        // newer one.
        transactions.executeWithoutResult(status -> repository.release(workspace, subject));
        var newer = ensure(subject, AgentSandboxKind.REVIEW);

        transactions.executeWithoutResult(status -> repository.releaseSandbox(older.id(), workspace));

        assertThat(state(newer)).isEqualTo("REQUESTED");
    }

    @Test
    void shouldNotRequestASandboxThatOutlivesTheKeyThatSignsItsToken() {
        assertThatThrownBy(() -> sandboxes.ensure(
                        workspace,
                        "review:" + UUID.randomUUID(),
                        AgentSandboxKind.REVIEW,
                        Instant.now().plus(Duration.ofDays(1))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldTakeBackItsRowWhenTheClaimCannotBeCreated() {
        claims.failCreates = true;
        String subject = "review:" + UUID.randomUUID();

        assertThatThrownBy(() -> ensure(subject, AgentSandboxKind.REVIEW)).isInstanceOf(IllegalStateException.class);

        assertThat(repository.findLive(workspace, subject)).isEmpty();
    }

    @Test
    void shouldKeepASandboxWhoseSubjectHasAQueuedRunAndTakeItBackAfterItsIdleLimitWithoutOne() {
        String needed = "review:" + UUID.randomUUID();
        String done = "review:" + UUID.randomUUID();
        queueRun(needed);
        var kept = ensure(needed, AgentSandboxKind.REVIEW);
        var idle = ensure(done, AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(kept), ADDRESS);
        sandboxes.authenticate(token(idle), ADDRESS);
        waitPast(Duration.ofSeconds(1));

        reaper(Duration.ofHours(1)).reap();

        assertThat(repository.findById(kept.id())).isPresent();
        assertThat(claims.created).containsKey(claimName(kept)).doesNotContainKey(claimName(idle));
        assertThat(repository.findById(idle.id())).isEmpty();
    }

    @Test
    void shouldTakeBackOnlyTheSandboxOfAReviewWhoseHoldIsInForceAndKeepItsNewOneWhenTheHoldLifts() {
        String held = "review:" + UUID.randomUUID();
        String waiting = "review:" + UUID.randomUUID();
        String ranOut = "review:" + UUID.randomUUID();
        var heldRun = queueReview(held);
        queueRun(waiting);
        var ranOutRun = queueReview(ranOut);
        // The claim found the workspace's budget spent and held the run for an hour.
        hold(heldRun, Duration.ofHours(1));
        // This hold ran out on its own: the run is due again, and its hold reason stays until a claim clears it.
        hold(ranOutRun, Duration.ofHours(1));
        jdbc.update(
                "UPDATE agent_run SET available_at = clock_timestamp() - interval '1 second' WHERE id = ?",
                ranOutRun.id());
        var heldSandbox = ensure(held, AgentSandboxKind.REVIEW);
        var waitingSandbox = ensure(waiting, AgentSandboxKind.REVIEW);
        var ranOutSandbox = ensure(ranOut, AgentSandboxKind.REVIEW);
        for (var sandbox : List.of(heldSandbox, waitingSandbox, ranOutSandbox))
            sandboxes.authenticate(token(sandbox), ADDRESS);
        waitPast(Duration.ofSeconds(AgentSandboxRepository.HELD_GRACE_SECONDS));

        var takenBack = takenBack(() -> reaper(Duration.ofHours(1)).reap(), claimName(heldSandbox));

        assertThat(repository.findLive(workspace, held))
                .as("a held review frees its sandbox at the next tick, while it is not idle")
                .isEmpty();
        assertThat(takenBack)
                .singleElement()
                .satisfies(event -> assertThat(event).containsEntry("sandbox.reason", "held"));
        assertThat(repository.findLive(workspace, waiting))
                .as("a review that is due keeps its sandbox")
                .isPresent();
        assertThat(repository.findLive(workspace, ranOut))
                .as("a review whose hold ran out is due, so it keeps its sandbox")
                .isPresent();

        transactions.executeWithoutResult(status -> runs.releaseHolds(workspace, AgentRunHold.BUDGET));
        var fresh = ensure(held, AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(fresh), ADDRESS);
        reaper(Duration.ofHours(1)).reap();

        assertThat(repository.findLive(workspace, held))
                .as("the review's new sandbox stays once its hold is lifted")
                .hasValueSatisfying(row -> assertThat(row.getId()).isEqualTo(fresh.id()));
    }

    @Test
    void shouldTakeBackTheSandboxInTheLeaseThatHeldItsRunAndKeepItForARequeueWithoutAHold() {
        String pooled = "review:" + UUID.randomUUID();
        String requeued = "review:" + UUID.randomUUID();
        queueReview(pooled);
        queueReview(requeued);
        var pooledSandbox = ensure(pooled, AgentSandboxKind.REVIEW);
        var requeuedSandbox = ensure(requeued, AgentSandboxKind.REVIEW);
        var pooledToken = token(pooledSandbox);
        sandboxes.authenticate(pooledToken, ADDRESS);
        sandboxes.authenticate(token(requeuedSandbox), ADDRESS);

        // The claim found the model pool full and held the run: no reaper pass is needed to free the sandbox.
        assertThat(sandboxes.lease(
                        pooledSandbox,
                        Set.of(AgentRunKind.REVIEW),
                        lease -> !runs.requeue(
                                lease.fence(), AgentRuns.Charge.FREE, Duration.ofMinutes(1), AgentRunHold.MODEL_POOL)))
                .isEmpty();
        assertThat(sandboxes.lease(
                        requeuedSandbox,
                        Set.of(AgentRunKind.REVIEW),
                        lease -> !runs.requeue(lease.fence(), AgentRuns.Charge.FREE, Duration.ofMinutes(1), null)))
                .isEmpty();

        assertThat(sandboxes.authenticate(pooledToken, ADDRESS).sandbox())
                .as("the held run's sandbox gives its pool slot back in the refused claim")
                .isEmpty();
        assertThat(claims.created)
                .as("its claim is deleted after the commit, with no reaper tick")
                .doesNotContainKey(claimName(pooledSandbox));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_sandbox WHERE id = ?", Long.class, pooledSandbox.id()))
                .as("so the dispatch counts its slot as free at once")
                .isZero();
        assertThat(sandboxes.isLive(pooledSandbox)).isFalse();
        assertThat(sandboxes.isLive(requeuedSandbox)).isTrue();
        assertThat(meters.counter("agent.sandbox.revoked", "reason", "run_held").count())
                .isEqualTo(1.0);
        assertThat(repository.findLive(workspace, requeued))
                .as("a run that waits without a hold keeps its sandbox")
                .isPresent();
    }

    @Test
    void shouldTakeBackTheSandboxInTheLeaseThatPutItsRunBackForLongerThanASandboxMayStayIdle() {
        String subject = "review:" + UUID.randomUUID();
        queueReview(subject);
        var sandbox = ensure(subject, AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(sandbox), ADDRESS);

        assertThat(sandboxes.lease(
                        sandbox,
                        Set.of(AgentRunKind.REVIEW),
                        lease -> !runs.requeue(lease.fence(), AgentRuns.Charge.FREE, Duration.ofHours(1), null)))
                .isEmpty();

        assertThat(runState(subject)).isEqualTo("QUEUED");
        assertThat(sandboxes.isLive(sandbox)).isFalse();
        assertThat(claims.created).doesNotContainKey(claimName(sandbox));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_sandbox WHERE id = ?", Long.class, sandbox.id()))
                .as("so the dispatch counts its slot as free for the reviews of other workspaces")
                .isZero();
    }

    @Test
    void shouldKeepAHeldReviewsSandboxThatLeasedARunJustNow() {
        String subject = "review:" + UUID.randomUUID();
        var run = queueReview(subject);
        var sandbox = ensure(subject, AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(sandbox), ADDRESS);
        hold(run, Duration.ofHours(1));

        reaper(Duration.ofHours(1)).reap();

        assertThat(repository.findLive(workspace, subject))
                .as("a lease that commits while the reaper reads must not lose its sandbox")
                .isPresent();
    }

    private AgentRunRef queueReview(String subject) {
        return Objects.requireNonNull(transactions.execute(
                status -> runs.enqueue(workspace, AgentRunKind.REVIEW, AgentRunBand.BATCH, subject, null)));
    }

    private void hold(AgentRunRef run, Duration delay) {
        transactions.executeWithoutResult(
                status -> assertThat(runs.hold(run, AgentRunHold.BUDGET, delay)).isTrue());
    }

    @Test
    void shouldKeepAConversationsSandboxWarmUntilItsOwnIdleLimit() {
        var conversation = ensure("conversation:" + UUID.randomUUID(), AgentSandboxKind.CONVERSATION);
        sandboxes.authenticate(token(conversation), ADDRESS);
        waitPast(Duration.ofSeconds(1));

        reaper(Duration.ofHours(1)).reap();
        assertThat(repository.findById(conversation.id())).isPresent();

        reaper(Duration.ofSeconds(1)).reap();
        assertThat(repository.findById(conversation.id())).isEmpty();
    }

    @Test
    void shouldTakeBackASandboxThatNeverCalledTheGatewayWithinTheStartLimitEvenWhileItsSubjectNeedsIt() {
        String subject = "review:" + UUID.randomUUID();
        queueRun(subject);
        var silent = ensure(subject, AgentSandboxKind.REVIEW);
        waitPast(Duration.ofSeconds(1));

        reaper(Duration.ofHours(1)).reap();

        assertThat(repository.findById(silent.id())).isEmpty();
        assertThat(claims.created).doesNotContainKey(claimName(silent));
    }

    @Test
    void shouldTakeBackAReadySandboxWhoseClaimIsGoneSoItsSubjectGetsANewOne() {
        String subject = "review:" + UUID.randomUUID();
        queueRun(subject);
        var lost = ensure(subject, AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(lost), ADDRESS);
        String starting = "review:" + UUID.randomUUID();
        queueRun(starting);
        var requested = ensure(starting, AgentSandboxKind.REVIEW);
        // A stopped window deleted the claims outside the server, while every server was down.
        claims.created.remove(claimName(lost));
        claims.created.remove(claimName(requested));
        // Its Pod may still be stopping; the server did not end it, so its end is deleted, whatever the Pod shows.
        claims.pods.put(claimName(lost), new SandboxClaims.PodEnd("Running", null, null, null, 0, false));
        keepClaimsOfOtherReadySandboxes(Set.of(lost.id()));

        var ended = ended(() -> reaper(Duration.ofHours(1)).reap(), claimName(lost));

        assertThat(repository.findById(lost.id()))
                .as("the next pass takes the ready row back")
                .isEmpty();
        assertThat(meters.counter(AgentMetrics.AGENT_SANDBOX_REAPED, "reason", "lost")
                        .count())
                .isEqualTo(1);
        assertThat(ended)
                .singleElement()
                .satisfies(end -> assertThat(end)
                        .containsEntry("sandbox.reason", "deleted")
                        .doesNotContainKeys("sandbox.exit_code", "sandbox.termination_reason", "error.type"));
        assertThat(state(requested))
                .as("a requested sandbox can still be creating its claim, so the start limit decides it")
                .isEqualTo("REQUESTED");
        var next = ensure(subject, AgentSandboxKind.REVIEW);
        assertThat(next.id()).isNotEqualTo(lost.id());
        assertThat(claims.created).containsKey(claimName(next));
    }

    @Test
    void shouldTakeBackALiveSandboxWhoseClaimFinishedWhileItsSubjectStillNeedsIt() {
        // A rollout ended the old server and the Pods of its review sandboxes exited. The controller kept each claim
        // with Finished=True, and each subject's run waits in the queue, so neither the lost nor the idle rule applies.
        String subject = "review:" + UUID.randomUUID();
        queueRun(subject);
        var exited = ensure(subject, AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(exited), ADDRESS);
        String failedStart = "review:" + UUID.randomUUID();
        queueRun(failedStart);
        var failed = ensure(failedStart, AgentSandboxKind.REVIEW);
        String running = "review:" + UUID.randomUUID();
        queueRun(running);
        var live = ensure(running, AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(live), ADDRESS);
        String starting = "review:" + UUID.randomUUID();
        queueRun(starting);
        var requested = ensure(starting, AgentSandboxKind.REVIEW);
        claims.finished.add(claimName(exited));
        claims.finished.add(claimName(failed));
        claims.pods.put(claimName(exited), new SandboxClaims.PodEnd("Succeeded", null, "Completed", 0, 0, false));
        keepClaimsOfOtherReadySandboxes(Set.of());
        // The start limit is far off, so only the finished claim can take back the requested sandbox.
        var reaper = reaper(Duration.ofHours(1), Duration.ofHours(1));

        var retired = new ArrayList<Map<String, Object>>();
        var ended = ended(() -> retired.addAll(takenBack(reaper::reap, claimName(exited))), claimName(exited));

        assertThat(retired)
                .singleElement()
                .satisfies(event -> assertThat(event).containsEntry("sandbox.reason", "finished"));
        assertThat(ended)
                .as("its claim is deleted in the same tick, with the end its Pod shows")
                .singleElement()
                .satisfies(end -> assertThat(end)
                        .containsEntry("sandbox.reason", "completed")
                        .containsEntry("sandbox.exit_code", 0));
        assertThat(repository.findById(exited.id())).isEmpty();
        assertThat(repository.findById(failed.id()))
                .as("a finished claim ends a sandbox that never called the gateway too")
                .isEmpty();
        assertThat(claims.created).doesNotContainKeys(claimName(exited), claimName(failed));
        assertThat(meters.counter(AgentMetrics.AGENT_SANDBOX_REAPED, "reason", "finished")
                        .count())
                .isEqualTo(2);
        assertThat(state(live)).as("a running sandbox keeps its row").isEqualTo("READY");
        assertThat(state(requested))
                .as("a sandbox that is still starting keeps its row")
                .isEqualTo("REQUESTED");
        var next = ensure(subject, AgentSandboxKind.REVIEW);
        assertThat(next.id()).as("the subject gets a new sandbox").isNotEqualTo(exited.id());
        assertThat(claims.created).containsKey(claimName(next));
    }

    @Test
    void shouldLeaveTheNewerSandboxOfASubjectWhenTheClaimOfItsOlderOneFinished() {
        String subject = "review:" + UUID.randomUUID();
        queueRun(subject);
        var older = ensure(subject, AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(older), ADDRESS);
        // Another replica took the older sandbox back, and its claim delete failed; the subject started a newer one.
        transactions.executeWithoutResult(status -> repository.releaseSandbox(older.id(), workspace));
        var newer = ensure(subject, AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(newer), ADDRESS);
        claims.finished.add(claimName(older));
        keepClaimsOfOtherReadySandboxes(Set.of());

        reaper(Duration.ofHours(1)).reap();

        assertThat(repository.findLive(workspace, subject))
                .as("the finished claim names only its own sandbox")
                .hasValueSatisfying(row -> assertThat(row.getId()).isEqualTo(newer.id()));
        assertThat(meters.counter(AgentMetrics.AGENT_SANDBOX_REAPED, "reason", "finished")
                        .count())
                .isZero();
        assertThat(claims.created).doesNotContainKey(claimName(older));
    }

    @Test
    void shouldTakeBackAtMostOneBatchOfLostSandboxesPerTick() {
        var lost = new ArrayList<UUID>();
        for (int i = 0; i <= AgentSandboxReaper.BATCH; i++) {
            String subject = "review:" + UUID.randomUUID();
            queueRun(subject);
            var sandbox = ensure(subject, AgentSandboxKind.REVIEW);
            sandboxes.authenticate(token(sandbox), ADDRESS);
            claims.created.remove(claimName(sandbox));
            lost.add(sandbox.id());
        }
        keepClaimsOfOtherReadySandboxes(Set.copyOf(lost));
        var reaper = reaper(Duration.ofHours(1));

        reaper.reap();
        assertThat(stillReady(lost)).as("one tick takes back one batch").hasSize(1);

        reaper.reap();
        assertThat(stillReady(lost)).isEmpty();
        assertThat(meters.counter(AgentMetrics.AGENT_SANDBOX_REAPED, "reason", "lost")
                        .count())
                .isEqualTo(AgentSandboxReaper.BATCH + 1);
    }

    @Test
    void shouldTakeBackASandboxAtItsShutdownWhileItsSubjectStillNeedsIt() {
        String subject = "review:" + UUID.randomUUID();
        queueRun(subject);
        // A token's expiry is a whole second, so the shutdown is far enough ahead that the token still verifies now.
        var sandbox = sandboxes.ensure(
                workspace, subject, AgentSandboxKind.REVIEW, Instant.now().plus(Duration.ofSeconds(3)));
        var token = token(sandbox);
        sandboxes.authenticate(token, ADDRESS);
        waitPast(Duration.ofSeconds(3));

        assertThat(sandboxes.authenticate(token, ADDRESS).sandbox()).isEmpty();
        reaper(Duration.ofHours(1)).reap();
        assertThat(repository.findById(sandbox.id())).isEmpty();
    }

    @Test
    void shouldTryAClaimDeleteAgainOnTheNextTickWhenTheApiRefusedIt() {
        var sandbox = ensure("review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(sandbox), ADDRESS);
        waitPast(Duration.ofSeconds(1));
        claims.failDeletes = true;

        var refused = ended(() -> reaper(Duration.ofHours(1)).reap(), claimName(sandbox));
        assertThat(state(sandbox)).isEqualTo("DELETING");
        assertThat(sandboxes.authenticate(token(sandbox), ADDRESS).sandbox())
                .as("its token stops at once")
                .isEmpty();
        assertThat(refused).as("a sandbox whose claim stays has not ended").isEmpty();

        claims.failDeletes = false;
        var deleted = ended(() -> reaper(Duration.ofHours(1)).reap(), claimName(sandbox));
        assertThat(repository.findById(sandbox.id())).isEmpty();
        assertThat(claims.created).doesNotContainKey(claimName(sandbox));
        assertThat(deleted).hasSize(1);
    }

    @Test
    void shouldRetryExplicitReleaseUntilTheClaimAndItsDeletingRowAreGone() {
        var sandbox = ensure("review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        claims.failDeletes = true;
        assertThatThrownBy(() -> sandboxes.release(workspace, sandbox.id())).isInstanceOf(RuntimeException.class);
        assertThat(state(sandbox)).isEqualTo("DELETING");
        assertThat(claims.created).containsKey(claimName(sandbox));

        var newer = ensure(sandbox.subjectKey(), AgentSandboxKind.REVIEW);
        claims.failDeletes = false;
        sandboxes.release(workspace, sandbox.id());
        assertThat(repository.findById(sandbox.id())).isEmpty();
        assertThat(claims.created).doesNotContainKey(claimName(sandbox));
        assertThat(repository.findById(newer.id())).isPresent();
        assertThat(claims.created).containsKey(claimName(newer));
    }

    @Test
    void shouldDeleteTheReceiptsPhysicalSandboxAfterWorkspacePurgeRemovedItsRow() {
        var sandbox = ensure("review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        transactions.executeWithoutResult(status -> repository.deleteAllByWorkspaceId(workspace));
        assertThat(repository.findById(sandbox.id())).isEmpty();
        assertThat(claims.created).containsKey(claimName(sandbox));

        sandboxes.release(workspace, sandbox.id());
        assertThat(repository.findById(sandbox.id())).isEmpty();
        assertThat(claims.created).doesNotContainKey(claimName(sandbox));
    }

    @Test
    void shouldNeverReleaseAnotherWorkspacesSandboxThroughACopyReceipt() {
        var sandbox = ensure("review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        assertThatThrownBy(() -> sandboxes.release(workspace + 1, sandbox.id()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(repository.findById(sandbox.id())).isPresent();
        assertThat(claims.created).containsKey(claimName(sandbox));
    }

    @Test
    void shouldDeleteAClaimThatNoRowNamesAsAfterItsWorkspaceWasPurged() {
        var sandbox = ensure("review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        queueRun(sandbox.subjectKey());

        transactions.executeWithoutResult(status -> repository.deleteAllByWorkspaceId(workspace));
        reaper(Duration.ofHours(1)).reap();

        assertThat(claims.created).doesNotContainKey(claimName(sandbox));
    }

    @Test
    void shouldRefuseToMakeASandboxThatIsBeingDeletedLiveAgain() {
        var sandbox = ensure("review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(sandbox), ADDRESS);
        transactions.executeWithoutResult(status -> repository.release(workspace, sandbox.subjectKey()));

        assertThatThrownBy(() -> jdbc.update("UPDATE agent_sandbox SET state = 'READY' WHERE id = ?", sandbox.id()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("never live again");
    }

    @Test
    void shouldRecordHowASandboxEndedFromItsPodBeforeItsClaimIsDeleted() {
        String subject = "review:" + UUID.randomUUID();
        queueRun(subject);
        var sandbox = ensure(subject, AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(sandbox), ADDRESS);
        var lease = sandboxes
                .lease(sandbox, Set.of(AgentRunKind.REVIEW), leased -> true)
                .orElseThrow();
        claims.pods.put(claimName(sandbox), new SandboxClaims.PodEnd("Running", null, "OOMKilled", 137, 2, false));

        var ended = ended(() -> sandboxes.release(workspace, subject), claimName(sandbox));

        assertThat(claims.created).doesNotContainKey(claimName(sandbox));
        assertThat(repository.findById(sandbox.id())).isEmpty();
        assertThat(meters.counter(AgentMetrics.AGENT_SANDBOX_ENDED, "kind", "review", "reason", "oom_killed")
                        .count())
                .isEqualTo(1);
        assertThat(ended)
                .singleElement()
                .satisfies(end -> assertThat(end)
                        .containsEntry(StructuredLogKeys.SUBJECT_KEY, subject)
                        .containsEntry(StructuredLogKeys.WORKSPACE_ID, workspace)
                        .containsEntry(StructuredLogKeys.RUN_ID, lease.runId())
                        .containsEntry("sandbox.kind", "REVIEW")
                        .containsEntry("sandbox.reason", "oom_killed")
                        .containsEntry("sandbox.exit_code", 137)
                        .containsEntry("sandbox.termination_reason", "OOMKilled")
                        .containsEntry("sandbox.oom", true)
                        .containsEntry("sandbox.restart_count", 2));
    }

    @Test
    void shouldStillDeleteTheClaimWhenThePodsStatusCannotBeRead() {
        var sandbox = ensure("conversation:" + UUID.randomUUID(), AgentSandboxKind.CONVERSATION);
        claims.failPodReads = true;

        var ended = ended(() -> sandboxes.release(workspace, sandbox.id()), claimName(sandbox));

        assertThat(claims.created).doesNotContainKey(claimName(sandbox));
        assertThat(repository.findById(sandbox.id())).isEmpty();
        assertThat(meters.counter(AgentMetrics.AGENT_SANDBOX_ENDED, "kind", "conversation", "reason", "unread")
                        .count())
                .isEqualTo(1);
        assertThat(ended)
                .singleElement()
                .satisfies(end -> assertThat(end)
                        .containsEntry("sandbox.reason", "unread")
                        .containsEntry("error.type", "io.fabric8.kubernetes.client.KubernetesClientException")
                        .containsEntry("http.response.status_code", 403)
                        .doesNotContainKey(StructuredLogKeys.RUN_ID));
    }

    @Test
    void shouldRecordOneEndWhenTwoReplicasDeleteTheSameSandboxAtOnce() throws Exception {
        var sandbox = ensure("review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);
        claims.pods.put(claimName(sandbox), new SandboxClaims.PodEnd("Running", null, null, null, 0, false));
        // A release took the sandbox back, and a reaper on another replica found the same DELETING row.
        var row = Objects.requireNonNull(
                        transactions.execute(status -> repository.releaseSandbox(sandbox.id(), workspace)))
                .orElseThrow();

        var ended = ended(
                () -> {
                    try (var pool = Executors.newFixedThreadPool(2)) {
                        var deletes = List.of(
                                pool.submit(() -> sandboxes.deleteClaim(row)),
                                pool.submit(() -> sandboxes.deleteClaim(row)));
                        for (var delete : deletes) delete.get();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(e);
                    } catch (ExecutionException e) {
                        throw new IllegalStateException(e);
                    }
                    // A later tick that repeats the deletion records nothing more.
                    sandboxes.deleteClaim(row);
                },
                claimName(sandbox));

        assertThat(repository.findById(sandbox.id())).isEmpty();
        assertThat(ended).hasSize(1);
        assertThat(meters.counter(AgentMetrics.AGENT_SANDBOX_ENDED, "kind", "review", "reason", "running")
                                .count()
                        + meters.counter(AgentMetrics.AGENT_SANDBOX_ENDED, "kind", "review", "reason", "deleted")
                                .count())
                .isEqualTo(1);
    }

    @Test
    void shouldNameTheRunThatTheSandboxServedAndNotANewerSandboxsRun() {
        String subject = "review:" + UUID.randomUUID();
        queueRun(subject);
        var older = ensure(subject, AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(older), ADDRESS);
        var served = sandboxes
                .lease(older, Set.of(AgentRunKind.REVIEW), leased -> true)
                .orElseThrow();
        AgentRuns.EndOutcome outcome = Objects.requireNonNull(
                transactions.execute(status -> runs.end(served.fence(), AgentRunStopReason.COMPLETED)));
        assertThat(outcome).isEqualTo(AgentRuns.EndOutcome.ENDED);
        // The older sandbox is taken back, and its claim waits for deletion while the subject starts a newer one.
        var row = Objects.requireNonNull(
                        transactions.execute(status -> repository.releaseSandbox(older.id(), workspace)))
                .orElseThrow();
        queueRun(subject);
        var newer = ensure(subject, AgentSandboxKind.REVIEW);
        sandboxes.authenticate(token(newer), ADDRESS);
        var later = sandboxes
                .lease(newer, Set.of(AgentRunKind.REVIEW), leased -> true)
                .orElseThrow();

        var ended = ended(() -> sandboxes.deleteClaim(row), claimName(older));

        assertThat(later.runId()).isNotEqualTo(served.runId());
        assertThat(ended)
                .singleElement()
                .satisfies(end -> assertThat(end).containsEntry(StructuredLogKeys.RUN_ID, served.runId()));
    }

    @Test
    void shouldRecordASandboxWhosePodIsGoneAsDeleted() {
        var sandbox = ensure("review:" + UUID.randomUUID(), AgentSandboxKind.REVIEW);

        var ended = ended(() -> sandboxes.release(workspace, sandbox.id()), claimName(sandbox));

        assertThat(meters.counter(AgentMetrics.AGENT_SANDBOX_ENDED, "kind", "review", "reason", "deleted")
                        .count())
                .isEqualTo(1);
        assertThat(ended).singleElement().satisfies(end -> assertThat(end).containsEntry("sandbox.reason", "deleted"));
    }

    /** The fields of each {@code agent.sandbox.ended} record of the named sandbox that the action wrote. */
    private static List<Map<String, Object>> ended(Runnable action, String sandboxName) {
        return events(action, AgentSandboxes.class, "agent.sandbox.ended", sandboxName);
    }

    private static List<Map<String, Object>> takenBack(Runnable action, String sandboxName) {
        return events(action, AgentSandboxReaper.class, "agent.sandbox.taken_back", sandboxName);
    }

    private static List<Map<String, Object>> events(
            Runnable action, Class<?> source, String eventName, String sandboxName) {
        var logger = (Logger) LoggerFactory.getLogger(source);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
        var records = new ArrayList<Map<String, Object>>();
        for (var event : appender.list) {
            if (event.getKeyValuePairs() == null) continue;
            var fields = new HashMap<String, Object>();
            event.getKeyValuePairs().forEach(pair -> fields.put(pair.key, pair.value));
            if (eventName.equals(fields.get("event.name"))
                    && sandboxName.equals(fields.get(StructuredLogKeys.SANDBOX_NAME))) records.add(fields);
        }
        return records;
    }

    /** Taken back means no longer ready; its row goes once the claim delete of a later step or tick removes it. */
    private List<UUID> stillReady(List<UUID> sandboxIds) {
        return sandboxIds.stream()
                .filter(id -> repository
                        .findById(id)
                        .map(row -> row.getState() == AgentSandboxState.READY)
                        .orElse(false))
                .toList();
    }

    /** The reaper reads every workspace: ready sandboxes that earlier tests left keep their claims here. */
    private void keepClaimsOfOtherReadySandboxes(Set<UUID> lost) {
        for (var other : repository.findRows()) {
            if (lost.contains(other.getId()) || !"READY".equals(other.getState())) continue;
            claims.created.putIfAbsent(
                    other.getClaimName(),
                    new SandboxClaims.Claim(
                            other.getClaimName(),
                            other.getId(),
                            AgentSandboxKind.valueOf(other.getKind()),
                            other.getShutdownAt(),
                            Map.of()));
        }
    }

    private String state(AgentSandboxes.LiveSandbox sandbox) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT state FROM agent_sandbox WHERE id = ?", String.class, sandbox.id()));
    }

    /**
     * #5277: a sandbox that received a repository's content serves no later run. The claim that finds the mark takes the
     * sandbox back before it claims a run, so the run stays queued for a new sandbox.
     */
    @Test
    void shouldTakeBackASandboxThatCarriesASourceBeforeItLeasesTheNextRun() {
        String subject = "conversation:" + UUID.randomUUID();
        queueRun(subject);
        var sandbox = ensure(subject, AgentSandboxKind.CONVERSATION);
        sandboxes.authenticate(token(sandbox), ADDRESS);
        Boolean held = transactions.execute(status -> sandboxes.hold(sandbox, true));
        assertThat(held).isTrue();

        assertThat(sandboxes.lease(sandbox, Set.of(AgentRunKind.REVIEW), lease -> true))
                .isEmpty();

        assertThat(runState(subject)).isEqualTo("QUEUED");
        assertThat(sandboxes.isLive(sandbox)).isFalse();
        assertThat(claims.created).doesNotContainKey(claimName(sandbox));
        assertThat(meters.counter(AgentMetrics.AGENT_SANDBOX_REVOKED, "reason", "carries_source")
                        .count())
                .isEqualTo(1.0);
    }

    /**
     * The run's end retires a sandbox that received a source and requests the subject's next sandbox at once, so the next
     * turn finds one booted. It is new in every way: another sandbox, with its own claim and Pod, and no mark. A second
     * call changes nothing.
     */
    @Test
    void shouldRetireASandboxThatCarriedASourceAndRequestANewUnmarkedOneOnce() {
        String subject = "conversation:" + UUID.randomUUID();
        var sandbox = carrying(subject);
        var carriers = carriers(repository, withTurns(null));

        carriers.retire(sandbox);
        carriers.retire(sandbox);

        assertThat(sandboxes.isLive(sandbox)).isFalse();
        var replacement = repository.findLive(workspace, subject).orElseThrow();
        assertThat(replacement.getId()).isNotEqualTo(sandbox.id());
        assertThat(claims.creates).containsOnlyOnce(AgentSandboxes.claimName(replacement.getId()));
        assertThat(jdbc.queryForObject(
                        "SELECT carries_source FROM agent_sandbox WHERE id = ?", Boolean.class, replacement.getId()))
                .isFalse();
        assertThat(meters.counter(AgentMetrics.AGENT_SANDBOX_REVOKED, "reason", "carries_source")
                        .count())
                .isEqualTo(1.0);
    }

    /**
     * No run is cut: a sandbox serves one run at a time, so a run that its subject queued meanwhile is not in it. After
     * the retirement, that run is leased by the new sandbox, never by the retired one.
     */
    @Test
    void shouldLeaveTheSubjectsNextRunToTheNewSandbox() {
        String subject = "conversation:" + UUID.randomUUID();
        var sandbox = carrying(subject);

        carriers(repository, withTurns(null)).retire(sandbox);

        assertThat(repository.findLive(workspace, subject))
                .as("the retirement itself requested the subject's next sandbox")
                .hasValueSatisfying(next -> assertThat(next.getId()).isNotEqualTo(sandbox.id()));
        assertThat(sandboxes.lease(sandbox, Set.of(AgentRunKind.REVIEW), lease -> true))
                .isEmpty();
        // The subject's live sandbox: the one that the retirement requested.
        var replacement = ensure(subject, AgentSandboxKind.CONVERSATION);
        assertThat(replacement.id()).isNotEqualTo(sandbox.id());
        sandboxes.authenticate(token(replacement), ADDRESS);
        assertThat(sandboxes.lease(replacement, Set.of(AgentRunKind.REVIEW), lease -> true))
                .isPresent();
    }

    /**
     * At the cap, the retirement requests no new sandbox: the retired sandbox counts as occupied while it is deleted, as
     * the cluster's quota counts its terminating Pod. Once its row is gone, there is room again, and the subject's next
     * sandbox leases its queued run, as any dispatch does.
     */
    @Test
    void shouldRequestNoNewSandboxAtTheCapUntilTheRetiredOneIsGone() {
        String subject = "conversation:" + UUID.randomUUID();
        var sandbox = carrying(subject);
        int cap = sandboxes.live(AgentSandboxKind.CONVERSATION);

        carriers(repository, withTurns(cap)).retire(sandbox);

        assertThat(sandboxes.isLive(sandbox)).isFalse();
        assertThat(repository.findLive(workspace, subject)).isEmpty();
        Awaitility.await()
                .atMost(Duration.ofSeconds(10))
                .until(() -> repository.findDeleting(sandbox.id(), workspace).isEmpty());
        assertThat(sandboxes.live(AgentSandboxKind.CONVERSATION)).isLessThan(cap);
        var next = ensure(subject, AgentSandboxKind.CONVERSATION);
        sandboxes.authenticate(token(next), ADDRESS);
        assertThat(sandboxes.lease(next, Set.of(AgentRunKind.REVIEW), lease -> true))
                .isPresent();
    }

    /**
     * A new sandbox that the API refuses changes nothing for the guard: the retirement throws nothing, the sandbox that
     * carried the source is gone, and the run waits for the dispatch.
     */
    @Test
    void shouldStillRetireTheSandboxWhenItsReplacementFails() {
        String subject = "conversation:" + UUID.randomUUID();
        var sandbox = carrying(subject);
        double failures =
                meters.counter(AgentMetrics.AGENT_SANDBOX_DISPATCH_FAILURE).count();
        claims.failCreates = true;
        try {
            carriers(repository, withTurns(null)).retire(sandbox);
        } finally {
            claims.failCreates = false;
        }

        assertThat(meters.counter(AgentMetrics.AGENT_SANDBOX_DISPATCH_FAILURE).count())
                .as("the failed request of the new sandbox is counted")
                .isEqualTo(failures + 1);
        assertThat(sandboxes.isLive(sandbox)).isFalse();
        assertThat(runState(subject)).isEqualTo("QUEUED");
        assertThat(repository.findLive(workspace, subject)).isEmpty();
    }

    /**
     * When the run's end fails to retire the sandbox, the claim is the guard: the next pull takes the sandbox back before
     * it leases a run.
     */
    @Test
    void shouldTakeBackAtTheNextClaimASandboxThatTheRunsEndFailedToRetire() {
        String subject = "conversation:" + UUID.randomUUID();
        var sandbox = carrying(subject);
        AgentSandboxRepository failing = mock(AgentSandboxRepository.class, delegatesTo(repository));
        doThrow(new IllegalStateException("revocation failed")).when(failing).releaseSandbox(any(), anyLong());

        carriers(failing, runs).retire(sandbox);
        assertThat(sandboxes.isLive(sandbox)).isTrue();

        assertThat(sandboxes.lease(sandbox, Set.of(AgentRunKind.REVIEW), lease -> true))
                .isEmpty();
        assertThat(sandboxes.isLive(sandbox)).isFalse();
        assertThat(runState(subject)).isEqualTo("QUEUED");
    }

    /**
     * At most one sandbox of a subject is in deletion while its successor starts: when an earlier retired sandbox of the
     * subject is still being deleted, the retirement requests no new one, and the next turn's dispatch does.
     */
    @Test
    void shouldRequestNoNewSandboxWhileAnEarlierOneOfTheSubjectIsStillBeingDeleted() {
        String subject = "conversation:" + UUID.randomUUID();
        var earlier = ensure(subject, AgentSandboxKind.CONVERSATION);
        transactions.executeWithoutResult(
                status -> sandboxes.revoke(earlier, AgentSandboxes.Revocation.CARRIES_SOURCE));
        var sandbox = carrying(subject);

        carriers(repository, withTurns(null)).retire(sandbox);

        assertThat(repository.findDeleting(earlier.id(), workspace)).isPresent();
        assertThat(repository.findLive(workspace, subject)).isEmpty();
    }

    /**
     * The real runs, with this many conversation turns at once; null for no cap. A mock that delegates to the bean, not a
     * spy of it: the bean is a Spring proxy, and stubbing a spy of a proxy makes Spring unwrap it mid-stubbing.
     */
    private AgentRuns withTurns(@Nullable Integer turns) {
        AgentRuns capped = mock(AgentRuns.class, delegatesTo(runs));
        var limits = runs.capacity();
        doReturn(new AgentCapacityProperties(
                        limits.leaseTtl(),
                        limits.turnLeaseTtl(),
                        turns,
                        limits.leaseRenewal(),
                        limits.reviewRetries(),
                        limits.bandAging(),
                        limits.permitAging(),
                        limits.sandboxStart(),
                        limits.sandboxIdle(),
                        limits.conversationSandboxIdle(),
                        limits.modelOutageWindow()))
                .when(capped)
                .capacity();
        return capped;
    }

    private SourceCarrierSandboxes carriers(AgentSandboxRepository rows, AgentRuns owned) {
        return new SourceCarrierSandboxes(rows, owner(rows, owned), owned, transactions, meters);
    }

    /** A live conversation sandbox with a queued run, marked as one that received a repository's content. */
    private AgentSandboxes.LiveSandbox carrying(String subject) {
        queueRun(subject);
        var sandbox = ensure(subject, AgentSandboxKind.CONVERSATION);
        sandboxes.authenticate(token(sandbox), ADDRESS);
        Boolean held = transactions.execute(status -> sandboxes.hold(sandbox, true));
        assertThat(held).isTrue();
        return sandbox;
    }

    private AgentSandboxes owner(AgentSandboxRepository rows, AgentRuns owned) {
        return new AgentSandboxes(
                rows,
                workspaceLocks,
                owned,
                claims,
                new AttemptTokenIssuer(AttemptKeyFixtures.keyring(key)),
                transactions,
                "http://hephaestus-sandbox-gateway.hephaestus.svc:8081",
                host -> "10.43.0.12",
                meters);
    }

    /** A hold that does not carry a source leaves the sandbox warm: it leases its subject's next run. */
    @Test
    void shouldLeaseTheNextRunToASandboxThatCarriesNoSource() {
        String subject = "conversation:" + UUID.randomUUID();
        queueRun(subject);
        var sandbox = ensure(subject, AgentSandboxKind.CONVERSATION);
        sandboxes.authenticate(token(sandbox), ADDRESS);
        Boolean held = transactions.execute(status -> sandboxes.hold(sandbox, false));
        assertThat(held).isTrue();

        assertThat(sandboxes.lease(sandbox, Set.of(AgentRunKind.REVIEW), lease -> true))
                .isPresent();
        assertThat(sandboxes.isLive(sandbox)).isTrue();
    }

    /**
     * No fallback: when the revocation of a marked sandbox fails, the claim rolls back with it. The sandbox leases
     * nothing, the run stays queued, and the mark stays, so the next claim takes the sandbox back.
     */
    @Test
    void shouldLeaseNothingToAMarkedSandboxWhenItsRevocationFails() {
        String subject = "conversation:" + UUID.randomUUID();
        queueRun(subject);
        var sandbox = ensure(subject, AgentSandboxKind.CONVERSATION);
        sandboxes.authenticate(token(sandbox), ADDRESS);
        transactions.executeWithoutResult(status -> sandboxes.hold(sandbox, true));
        AgentSandboxRepository failing = mock(AgentSandboxRepository.class, delegatesTo(repository));
        doThrow(new IllegalStateException("revocation failed")).when(failing).releaseSandbox(any(), anyLong());
        var owner = owner(failing, runs);

        assertThatThrownBy(() -> owner.lease(sandbox, Set.of(AgentRunKind.REVIEW), lease -> true))
                .hasMessageContaining("revocation failed");

        assertThat(runState(subject)).isEqualTo("QUEUED");
        assertThat(jdbc.queryForObject(
                        "SELECT carries_source FROM agent_sandbox WHERE id = ?", Boolean.class, sandbox.id()))
                .isTrue();
        assertThat(sandboxes.lease(sandbox, Set.of(AgentRunKind.REVIEW), lease -> true))
                .isEmpty();
        assertThat(runState(subject)).isEqualTo("QUEUED");
        assertThat(sandboxes.isLive(sandbox)).isFalse();
    }
}
