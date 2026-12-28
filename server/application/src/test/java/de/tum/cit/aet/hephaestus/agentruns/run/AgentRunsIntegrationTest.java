package de.tum.cit.aet.hephaestus.agentruns.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewComposeRunKind;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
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
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@DisplayName("Agent runs over PostgreSQL Integration")
class AgentRunsIntegrationTest extends BaseIntegrationTest {

    private static final int JOB_SCHEMA = 1;

    @Autowired
    private AgentRuns runs;

    @Autowired
    private AgentRunRepository repository;

    @Autowired
    private AgentRunTiming timing;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private LlmUsageRecorder usage;

    @Autowired
    private ReviewComposeRunKind composeKind;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ReviewJobRepository jobs;

    private long workspace;
    private long other;

    @BeforeEach
    void setUp() {
        // The claim offers the next run of every workspace, so no run of another test may wait.
        databaseTestUtils.cleanDatabase();
        workspace = workspaces
                .save(TestEntities.activeWorkspace("runs-" + UUID.randomUUID()))
                .getId();
        other = workspaces
                .save(TestEntities.activeWorkspace("runs-other-" + UUID.randomUUID()))
                .getId();
    }

    @Test
    void shouldCountOnlyInFlightReviewWorkForTheServerDrain() {
        var measuring = enqueue(workspace, AgentRunBand.BATCH, "review:drain");
        var queued = enqueue(other, AgentRunBand.BATCH, "review:waiting");
        var composition = Objects.requireNonNull(transactions.execute(status ->
                runs.enqueue(other, AgentRunKind.REVIEW_COMPOSE, AgentRunBand.BATCH, "review:composing", null)));
        enqueueTurn(workspace, "conversation:drain");
        var measureLease = claimSubject(workspace, "review:drain").orElseThrow();
        transactions.executeWithoutResult(status -> {
            assertThat(runs.claimSubject(other, "review:composing", Set.of(AgentRunKind.REVIEW_COMPOSE)))
                    .isPresent();
            assertThat(runs.claimSubject(workspace, "conversation:drain", Set.of(AgentRunKind.TURN)))
                    .isPresent();
        });
        assertThat(runs.leasedReviews()).isEqualTo(2);
        assertThat(state(queued.id())).isEqualTo("QUEUED");
        assertThat(state(composition.id())).isEqualTo("LEASED");
        transactions.executeWithoutResult(status -> {
            assertThat(runs.renew(measureLease.fence())).isPresent();
            assertThat(runs.end(measureLease.fence(), AgentRunStopReason.COMPLETED))
                    .isEqualTo(AgentRuns.EndOutcome.ENDED);
        });
        assertThat(state(measuring.id())).isEqualTo("ENDED");
        assertThat(runs.leasedReviews()).isEqualTo(1);
    }

    @Test
    void shouldOfferEveryRunOfABandBeforeAnyRunOfTheNextBand() {
        AgentRunRef background = enqueue(workspace, AgentRunBand.BACKGROUND, "review:a");
        AgentRunRef batch = enqueue(workspace, AgentRunBand.BATCH, "review:b");
        AgentRunRef interactive = enqueue(workspace, AgentRunBand.INTERACTIVE, "conversation:c");

        assertThat(claim()).map(AgentRunLease::runId).contains(interactive.id());
        assertThat(claim()).map(AgentRunLease::runId).contains(batch.id());
        assertThat(claim()).map(AgentRunLease::runId).contains(background.id());
        assertThat(claim()).isEmpty();
    }

    @Test
    void shouldClaimABackgroundRunWithinItsAgingBoundUnderASteadyStreamOfBatchRuns() {
        Duration aging = runs.capacity().bandAging();
        AgentRunRef backfill = enqueue(workspace, AgentRunBand.BACKGROUND, "review:backfill");
        // Steady demand: a fresh batch run is due whenever a claim asks.
        for (int round = 0; round < 3; round++) {
            enqueue(other, AgentRunBand.BATCH, "review:request-" + round);
            assertThat(claim())
                    .as("a fresh backfill waits")
                    .hasValueSatisfying(lease -> assertThat(lease.runId()).isNotEqualTo(backfill.id()));
        }
        enqueue(other, AgentRunBand.BATCH, "review:request-late");
        // The backfill has waited one aging bound since it was due.
        jdbc.update(
                "UPDATE agent_run SET available_at = now() - make_interval(secs => ?) WHERE id = ?",
                aging.toSeconds() + 1,
                backfill.id());

        assertThat(claim())
                .map(AgentRunLease::runId)
                .as("after one aging bound the backfill orders with the batch band, and it is older")
                .contains(backfill.id());
    }

    @Test
    void shouldLeaseOnlyTheNamedSubjectsOldestRunToItsSandboxAndNoSecondWhileOneIsLeased() {
        AgentRunRef first = enqueue(workspace, AgentRunBand.BATCH, "review:sandboxed");
        AgentRunRef second = enqueue(workspace, AgentRunBand.BATCH, "review:sandboxed");
        AgentRunRef elsewhere = enqueue(other, AgentRunBand.INTERACTIVE, "review:sandboxed");
        AgentRunRef sibling = enqueue(workspace, AgentRunBand.INTERACTIVE, "review:sibling");

        assertThat(claimSubject(workspace, "review:sandboxed"))
                .map(AgentRunLease::runId)
                .contains(first.id());
        assertThat(claimSubject(workspace, "review:sandboxed"))
                .as("one leased run of a subject at a time")
                .isEmpty();
        assertThat(claimSubject(other, "review:sandboxed"))
                .map(AgentRunLease::runId)
                .contains(elsewhere.id());
        assertThat(claimSubject(workspace, "review:sibling"))
                .map(AgentRunLease::runId)
                .contains(sibling.id());
        assertThat(repository.findById(second.id())).map(AgentRun::getState).contains(AgentRunState.QUEUED);
        Optional<AgentRunLease> none = Objects.requireNonNull(
                transactions.execute(status -> runs.claimSubject(workspace, "review:sibling", Set.<AgentRunKind>of())));
        assertThat(none).as("a sandbox leases only the kinds it drives").isEmpty();
    }

    @Test
    void shouldNeverAgeQueuedWorkAheadOfAnInteractiveRun() {
        AgentRunRef backfill = enqueue(workspace, AgentRunBand.BACKGROUND, "review:old-backfill");
        jdbc.update("UPDATE agent_run SET available_at = now() - interval '1 day' WHERE id = ?", backfill.id());
        AgentRunRef turn = enqueue(workspace, AgentRunBand.INTERACTIVE, "conversation:asked");

        assertThat(claim()).map(AgentRunLease::runId).contains(turn.id());
        assertThat(claim()).map(AgentRunLease::runId).contains(backfill.id());
    }

    @Test
    void shouldOfferTheWorkspaceWithTheFewestLeasedRunsBeforeAnOlderBacklog() {
        enqueue(workspace, AgentRunBand.BATCH, "review:busy-1");
        AgentRunRef older = enqueue(workspace, AgentRunBand.BATCH, "review:busy-2");
        AgentRunRef idle = enqueue(other, AgentRunBand.BATCH, "review:idle");
        assertThat(claim()).map(AgentRunLease::workspaceId).contains(workspace);

        assertThat(claim())
                .map(AgentRunLease::runId)
                .as("the idle workspace first")
                .contains(idle.id());
        assertThat(claim()).map(AgentRunLease::runId).contains(older.id());
    }

    @Test
    void shouldLeaseOneRunOfASubjectAtATimeInTheOrderTheyWereQueued() {
        AgentRunRef first = enqueue(workspace, AgentRunBand.INTERACTIVE, "conversation:one");
        AgentRunRef second = enqueue(workspace, AgentRunBand.INTERACTIVE, "conversation:one");

        AgentRunLease lease = claim().orElseThrow();
        assertThat(lease.runId()).isEqualTo(first.id());
        assertThat(claim())
                .as("the subject's next run waits for the leased one")
                .isEmpty();

        transactions.executeWithoutResult(status -> assertThat(runs.end(lease.fence(), AgentRunStopReason.COMPLETED))
                .isEqualTo(AgentRuns.EndOutcome.ENDED));
        assertThat(claim()).map(AgentRunLease::runId).contains(second.id());
    }

    @Test
    void shouldOfferAHeldRunOnlyOnceItsOwnHoldIsReleasedAndClearTheHoldAtTheClaim() {
        AgentRunRef run = enqueue(workspace, AgentRunBand.BATCH, "review:held");
        assertThat(transactions.<Boolean>execute(status -> runs.hold(run, AgentRunHold.BUDGET, Duration.ofHours(1))))
                .isTrue();

        assertThat(claim()).isEmpty();
        assertThat(holdOf(run)).isEqualTo("BUDGET");
        assertThat(transactions.<Integer>execute(
                        status -> runs.releaseHolds(run.workspaceId(), AgentRunHold.SANDBOX_ROOM)))
                .as("another reason's release leaves the hold")
                .isZero();
        assertThat(transactions.<Integer>execute(status -> runs.releaseHolds(run.workspaceId(), AgentRunHold.BUDGET)))
                .isOne();
        assertThat(claim()).map(AgentRunLease::runId).contains(run.id());
        assertThat(holdOf(run)).as("the claim ends the hold").isNull();
    }

    @Test
    void shouldKeepABackoffThatIsNoHoldWhenHoldsAreReleased() {
        AgentRunRef run = enqueue(workspace, AgentRunBand.BATCH, "review:backoff");
        AgentRunLease lease = claim().orElseThrow();
        assertThat(transactions.<Boolean>execute(
                        status -> runs.requeue(lease.fence(), AgentRuns.Charge.SPEND, Duration.ofHours(1), null)))
                .isTrue();

        assertThat(transactions.<Integer>execute(status -> runs.releaseHolds(run.workspaceId(), AgentRunHold.BUDGET)))
                .isZero();
        assertThat(claim()).as("a retry's backoff stays").isEmpty();
    }

    @Test
    void shouldRefuseAHoldOnARunThatIsNotQueued() {
        AgentRunRef run = enqueue(workspace, AgentRunBand.BATCH, "review:leased-hold");
        assertThat(claim()).map(AgentRunLease::runId).contains(run.id());

        assertThatThrownBy(() -> jdbc.update("UPDATE agent_run SET hold_reason='BUDGET' WHERE id=?", run.id()))
                .hasMessageContaining("ck_agent_run_hold_queued");
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE agent_run SET hold_reason='LATER' WHERE id=?",
                        enqueue(workspace, AgentRunBand.BATCH, "review:unknown-hold")
                                .id()))
                .hasMessageContaining("ck_agent_run_hold_reason");
    }

    private @Nullable String holdOf(AgentRunRef run) {
        return jdbc.queryForObject("SELECT hold_reason FROM agent_run WHERE id=?", String.class, run.id());
    }

    @Test
    void shouldOfferARunOfASuspendedWorkspaceToNoClaim() {
        enqueue(workspace, AgentRunBand.BATCH, "review:suspended");
        jdbc.update("UPDATE workspace SET status='SUSPENDED' WHERE id=?", workspace);

        assertThat(claim()).isEmpty();
    }

    @Test
    void shouldTakeTheNextEpochAtEachClaimAndCountOnlyChargedRequeues() {
        AgentRunRef run = enqueue(workspace, AgentRunBand.BATCH, "review:epochs");

        AgentRunLease first = claim().orElseThrow();
        assertThat(first.epoch()).isEqualTo(1);
        assertThat(first.attempt()).isZero();
        transactions.executeWithoutResult(
                status -> assertThat(runs.requeue(first.fence(), AgentRuns.Charge.FREE, Duration.ZERO, null))
                        .isTrue());

        AgentRunLease second = claim().orElseThrow();
        assertThat(second.epoch()).isEqualTo(2);
        assertThat(second.attempt()).as("a free requeue spends nothing").isZero();
        transactions.executeWithoutResult(
                status -> assertThat(runs.requeue(second.fence(), AgentRuns.Charge.SPEND, Duration.ZERO, null))
                        .isTrue());

        AgentRunLease third = claim().orElseThrow();
        assertThat(third.epoch()).isEqualTo(3);
        assertThat(third.attempt()).isEqualTo(1);
        assertThat(third.runId()).isEqualTo(run.id());
    }

    @Test
    void shouldRefuseEveryWriteOfAStaleClaim() {
        enqueue(workspace, AgentRunBand.BATCH, "review:stale");
        AgentRunLease first = claim().orElseThrow();
        transactions.executeWithoutResult(
                status -> runs.requeue(first.fence(), AgentRuns.Charge.FREE, Duration.ZERO, null));
        AgentRunLease current = claim().orElseThrow();
        AgentRunFence stale = first.fence();

        transactions.executeWithoutResult(status -> {
            assertThat(runs.renew(stale)).isEmpty();
            assertThat(runs.requeue(stale, AgentRuns.Charge.FREE, Duration.ZERO, null))
                    .isFalse();
            assertThat(runs.end(stale, AgentRunStopReason.COMPLETED)).isEqualTo(AgentRuns.EndOutcome.STALE);
            assertThat(runs.renew(new AgentRunFence(current.runId(), other, current.epoch())))
                    .as("another workspace")
                    .isEmpty();
            assertThat(runs.renew(current.fence())).isPresent();
            runs.requireCurrent(current.fence());
        });
        // The refusal rolls back the transaction that asked.
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> runs.requireCurrent(stale)))
                .isInstanceOf(StaleRunException.class);
        assertThat(runs.isCurrent(current.fence().run(), current.epoch())).isTrue();
        assertThat(runs.isCurrent(stale.run(), stale.epoch())).isFalse();
    }

    @Test
    void shouldNeverReviveALeaseThatExpired() {
        enqueue(workspace, AgentRunBand.BATCH, "review:expired");
        AgentRunLease lease = claim().orElseThrow();
        expire(lease.runId());

        transactions.executeWithoutResult(
                status -> assertThat(runs.renew(lease.fence())).isEmpty());
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> runs.requireCurrent(lease.fence())))
                .isInstanceOf(StaleRunException.class);
    }

    @Test
    void shouldEndARunForGoodAndOfferItToNoClaim() {
        AgentRunRef run = enqueue(workspace, AgentRunBand.BATCH, "review:cancel");
        transactions.executeWithoutResult(status -> assertThat(runs.cancel(run)).isTrue());

        assertThat(claim()).isEmpty();
        assertThat(state(run.id())).isEqualTo("ENDED");
        assertThat(stopReason(run.id())).isEqualTo("CANCELLED");
        transactions.executeWithoutResult(status -> assertThat(runs.cancel(run)).isFalse());
    }

    @Test
    void shouldRefuseEveryTransitionThatTheStateTableRefuses() {
        AgentRunRef run = enqueue(workspace, AgentRunBand.BATCH, "review:guard");
        AgentRunLease lease = claim().orElseThrow();

        assertRefused("UPDATE agent_run SET lease_epoch = lease_epoch + 1 WHERE id = ?", run.id());
        assertRefused("UPDATE agent_run SET attempt = attempt + 1 WHERE id = ?", run.id());
        assertRefused("UPDATE agent_run SET concurrency_key = 'review:other' WHERE id = ?", run.id());
        assertRefused("UPDATE agent_run SET state = 'QUEUED' WHERE id = ?", run.id());
        transactions.executeWithoutResult(status -> runs.end(lease.fence(), AgentRunStopReason.COMPLETED));
        assertRefused(
                "UPDATE agent_run SET state = 'QUEUED', stop_reason = NULL, ended_at = NULL WHERE id = ?", run.id());
        assertRefused("UPDATE agent_run SET available_at = now() WHERE id = ?", run.id());
    }

    @Test
    void shouldWriteOnlySandboxRuns() {
        var review = enqueue(workspace, AgentRunBand.BATCH, "review:" + UUID.randomUUID());
        assertThat(runs.find(review).orElseThrow().getHolder()).isEqualTo(AgentRunHolder.SANDBOX);
        assertThat(jdbc.queryForObject(
                        "SELECT jsonb_exists(authorization_stamp, 'account') FROM agent_run WHERE id = ?",
                        Boolean.class,
                        review.id()))
                .isFalse();
        for (var kind : List.of(AgentRunKind.ANSWER, AgentRunKind.FEEDBACK)) {
            assertThatThrownBy(() -> transactions.executeWithoutResult(status ->
                            runs.enqueue(workspace, kind, AgentRunBand.BATCH, "review:" + UUID.randomUUID(), null)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void shouldReadServerRunsWithoutOfferingThemToAnySandbox() {
        String place = "place:" + UUID.randomUUID();
        var answer = personalAnswer(inserted("INSERT INTO account(display_name) VALUES ('Asker') RETURNING id"), place);
        var feedback = new AgentRunRef(UUID.randomUUID(), workspace);
        String review = "review:" + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO agent_run(id, workspace_id, holder, kind, band, concurrency_key, deadline)
                VALUES (?, ?, 'SERVER', 'FEEDBACK', 'BATCH', ?, now() + interval '1 hour')
                """, feedback.id(), workspace, review);

        var personal = runs.find(answer).orElseThrow();
        assertThat(personal.getHolder()).isEqualTo(AgentRunHolder.SERVER);
        assertThat(personal.getKind()).isEqualTo(AgentRunKind.ANSWER);
        assertThat(personal.getAuthorizationStamp().account()).isEqualTo(7L);
        assertThat(personal.getAuthorizationStamp().workspace()).isNull();
        var shared = runs.find(feedback).orElseThrow();
        assertThat(shared.getKind()).isEqualTo(AgentRunKind.FEEDBACK);
        assertThat(shared.getAuthorizationStamp().workspace()).isEqualTo(0L);
        assertThat(shared.getHoldReason())
                .as("no hold keeps the run from a sandbox")
                .isNull();

        var kinds = Set.of(AgentRunKind.ANSWER, AgentRunKind.FEEDBACK);
        assertThat(runs.due(kinds, 0, 10)).isEmpty();
        assertThat(runs.dueOf(kinds, List.of(AgentRunRef.INSTANCE_SCOPE, workspace), List.of(place, review)))
                .isEmpty();
        transactions.executeWithoutResult(status -> {
            assertThat(runs.claim(kinds, List.of())).isEmpty();
            assertThat(runs.claimCapped(AgentRunKind.FEEDBACK, 1)).isEmpty();
            assertThat(runs.claimSubject(AgentRunRef.INSTANCE_SCOPE, place, kinds))
                    .isEmpty();
            assertThat(runs.claimSubject(workspace, review, kinds)).isEmpty();
        });
        assertThat(state(answer.id())).isEqualTo("QUEUED");
        assertThat(state(feedback.id())).isEqualTo("QUEUED");
    }

    @Test
    void shouldRefuseASecondLeaseInTheSamePersonalPlace() {
        String place = "place:" + UUID.randomUUID();
        long account = inserted("INSERT INTO account(display_name) VALUES ('Asker') RETURNING id");
        var first = personalAnswer(account, place);
        var second = personalAnswer(account, place);
        var another = personalAnswer(account, "place:" + UUID.randomUUID());
        String lease = """
                UPDATE agent_run SET state = 'LEASED', lease_epoch = 1, started_at = now(),
                    leased_until = now() + interval '1 minute' WHERE id = ?
                """;

        assertThat(jdbc.update(lease, first.id())).isOne();
        assertThatThrownBy(() -> jdbc.update(lease, second.id())).hasMessageContaining("uq_agent_run_leased_subject");
        assertThat(jdbc.update(lease, another.id())).isOne();
        assertThat(state(second.id())).isEqualTo("QUEUED");
    }

    private AgentRunRef personalAnswer(long account, String place) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO agent_run(id, account_id, holder, kind, band, concurrency_key, deadline, authorization_stamp)
                VALUES (?, ?, 'SERVER', 'ANSWER', 'INTERACTIVE', ?, now() + interval '1 hour', '{"account":7}')
                """, id, account, place);
        return new AgentRunRef(id, AgentRunRef.INSTANCE_SCOPE);
    }

    @Test
    void shouldRefuseASecondLeasedRunOfOneSubject() {
        AgentRunRef first = enqueue(workspace, AgentRunBand.BATCH, "review:twice");
        AgentRunRef second = enqueue(workspace, AgentRunBand.BATCH, "review:twice");
        assertThat(claim()).map(AgentRunLease::runId).contains(first.id());

        assertRefused(
                "UPDATE agent_run SET state = 'LEASED', lease_epoch = 1, started_at = now(),"
                        + " leased_until = now() + interval '1 minute' WHERE id = ?",
                second.id());
        assertThat(state(first.id())).isEqualTo("LEASED");
    }

    @Test
    void shouldContinueTheEpochsAndSpentAttemptsOfAnEndedRunOnTheRunThatGoesOn() {
        AgentRunRef run = enqueue(workspace, AgentRunBand.BATCH, "review:continued");
        AgentRunLease lease = claim().orElseThrow();
        transactions.executeWithoutResult(status -> runs.end(lease.fence(), AgentRunStopReason.COMPLETED));

        Duration window = Duration.ofMinutes(11);
        AgentRunRef next = Objects.requireNonNull(transactions.execute(status -> {
            AgentRunRef continued =
                    runs.continueAfter(run, lease.epoch(), AgentRuns.Charge.SPEND, Duration.ZERO, window, null);
            runs.retire(run);
            return continued;
        }));

        AgentRunLease continued = claim().orElseThrow();
        assertThat(continued.deadline())
                .isEqualTo(runs.find(next).orElseThrow().getAvailableAt().plus(window));
        assertThat(continued.epoch()).isEqualTo(lease.epoch() + 1);
        assertThat(continued.attempt())
                .as("the continuation spends one attempt")
                .isEqualTo(lease.attempt() + 1);
        assertThat(state(run.id())).as("the ended run is retired").isNull();
        assertThat(state(next.id())).isEqualTo("LEASED");
    }

    @Test
    void shouldKeepTheStampOnAContinuationAndTakeTheCurrentOneOnAResume() {
        AgentRunRef run = enqueue(workspace, AgentRunBand.BATCH, "review:resumed");
        AgentRunLease lease = claim().orElseThrow();
        transactions.executeWithoutResult(status -> runs.end(lease.fence(), AgentRunStopReason.COMPLETED));
        long requested = Objects.requireNonNull(
                runs.find(run).orElseThrow().getAuthorizationStamp().workspace());
        jdbc.update("UPDATE workspace SET authority_generation = authority_generation + 1 WHERE id = ?", workspace);

        Duration window = Duration.ofMinutes(11);
        AgentRunRef continued = Objects.requireNonNull(transactions.execute(
                status -> runs.continueAs(run, lease.epoch(), AgentRunKind.REVIEW_COMPOSE, window, null)));
        AgentRunRef resumed = Objects.requireNonNull(transactions.execute(
                status -> runs.resume(run, lease.epoch(), AgentRunKind.REVIEW_COMPOSE, window, null)));

        assertThat(runs.find(continued).orElseThrow().getAuthorizationStamp().workspace())
                .as("a continuation is the same work, under the access it was requested with")
                .isEqualTo(requested);
        assertThat(runs.find(resumed).orElseThrow().getAuthorizationStamp().workspace())
                .as("a resume is new work, under the access of now")
                .isEqualTo(requested + 1);
    }

    @Test
    void shouldContinueAnEndedRunAsTheNextStepOfItsWorkWithoutSpendingAnAttempt() {
        AgentRunRef run = enqueue(workspace, AgentRunBand.INTERACTIVE, "review:composed");
        AgentRunLease measured = claim().orElseThrow();
        transactions.executeWithoutResult(status -> runs.end(measured.fence(), AgentRunStopReason.COMPLETED));

        Duration window = Duration.ofMinutes(11);
        Objects.requireNonNull(transactions.execute(
                status -> runs.continueAs(run, measured.epoch(), AgentRunKind.REVIEW_COMPOSE, window, null)));

        assertThat(claim())
                .as("the measuring kind's claim does not offer the composition")
                .isEmpty();
        AgentRunLease composing = Objects.requireNonNull(transactions.execute(
                        status -> runs.claimSubject(workspace, "review:composed", Set.of(AgentRunKind.REVIEW_COMPOSE))))
                .orElseThrow();
        assertThat(composing.deadline())
                .isEqualTo(runs.find(composing.fence().run())
                        .orElseThrow()
                        .getAvailableAt()
                        .plus(window));
        assertThat(composing.kind()).isEqualTo(AgentRunKind.REVIEW_COMPOSE);
        assertThat(composing.epoch()).isEqualTo(measured.epoch() + 1);
        assertThat(composing.attempt()).as("the next step is no retry").isEqualTo(measured.attempt());
        assertThat(jdbc.queryForObject("SELECT band FROM agent_run WHERE id = ?", String.class, composing.runId()))
                .isEqualTo("INTERACTIVE");
        assertThatThrownBy(() -> transactions.executeWithoutResult(
                        status -> runs.continueAs(run, measured.epoch(), AgentRunKind.REVIEW, window, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldKeepTheComposeDeadlineWhenAFreeRequeueRestoresALostLocalDecision() {
        AgentRunRef measured = enqueue(workspace, AgentRunBand.BATCH, "review:compose-reclaimed");
        var first = claim().orElseThrow();
        AgentRunRef composing = Objects.requireNonNull(transactions.execute(tx -> {
            runs.end(first.fence(), AgentRunStopReason.COMPLETED);
            return runs.continueAs(measured, first.epoch(), AgentRunKind.REVIEW_COMPOSE, Duration.ofMinutes(11), null);
        }));
        var leased = Objects.requireNonNull(transactions.execute(tx ->
                        runs.claimSubject(workspace, "review:compose-reclaimed", Set.of(AgentRunKind.REVIEW_COMPOSE))))
                .orElseThrow();
        var deadline = leased.deadline();
        transactions.executeWithoutResult(
                tx -> assertThat(runs.requeue(leased.fence(), AgentRuns.Charge.FREE, Duration.ZERO, null))
                        .isTrue());
        var reclaimed = Objects.requireNonNull(transactions.execute(tx ->
                        runs.claimSubject(workspace, "review:compose-reclaimed", Set.of(AgentRunKind.REVIEW_COMPOSE))))
                .orElseThrow();
        assertThat(reclaimed.runId()).isEqualTo(composing.id());
        assertThat(reclaimed.deadline()).isNotNull().isEqualTo(deadline);
        assertThat(reclaimed.attempt()).isEqualTo(leased.attempt());
        assertThat(reclaimed.epoch()).isEqualTo(leased.epoch() + 1);
    }

    @Test
    void shouldContinueAnExpiredRunOnceWhenTwoReapersCompete() throws Exception {
        AgentRunRef old = enqueue(workspace, AgentRunBand.BATCH, "review:competing-continuation");
        AgentRunLease lease = claim().orElseThrow();
        Instant originalDeadline = Instant.now().plus(Duration.ofHours(1)).truncatedTo(ChronoUnit.MICROS);
        transactions.executeWithoutResult(
                tx -> assertThat(runs.limit(lease.fence(), originalDeadline)).isTrue());
        UUID call = openCall(lease);
        expire(old.id());
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var window = Duration.ofMinutes(11);
        var delay = Duration.ofMinutes(12);
        var outcomes = new ConcurrentLinkedQueue<AgentRunRef>();
        var meters = new SimpleMeterRegistry();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++)
                futures.add(workers.submit(() -> {
                    var handler = new RecordingHandler(5) {
                        @Override
                        public void lock(AgentRunRef run) {
                            ready.countDown();
                            try {
                                assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                            } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                                throw new IllegalStateException(interrupted);
                            }
                        }

                        @Override
                        public LossOutcome lost(AgentRunFence fence) {
                            var next = runs.continueExpired(fence, delay, window, null);
                            outcomes.add(next);
                            return new Continued(next);
                        }
                    };
                    new AgentRunReaper(repository, transactions, List.of(handler), meters, timing).reap();
                }));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (var future : futures) future.get(10, TimeUnit.SECONDS);
        }
        assertThat(meters.counter(AgentMetrics.AGENT_RUN_REAPER_FAILURE).count())
                .isZero();
        assertThat(meters.counter(AgentMetrics.AGENT_RUN_REAPED, "kind", "review", "outcome", "continued")
                        .count())
                .isEqualTo(1);
        assertThat(outcomes).singleElement().satisfies(next -> {
            var successor = runs.find(next).orElseThrow();
            assertThat(successor.getAttempt()).isEqualTo(lease.attempt() + 1);
            assertThat(successor.getLeaseEpoch()).isEqualTo(lease.epoch());
            assertThat(successor.getAvailableAt())
                    .isEqualTo(successor.getCreatedAt().plus(delay));
            assertThat(successor.getDeadline())
                    .isEqualTo(successor.getAvailableAt().plus(window));
            assertThat(successor.getKind()).isEqualTo(lease.kind());
            assertThat(successor.getBand()).isEqualTo(AgentRunBand.BATCH);
            assertThat(successor.getConcurrencyKey()).isEqualTo("review:competing-continuation");
        });
        assertThat(state(old.id())).isEqualTo("ENDED");
        assertThat(stopReason(old.id())).isEqualTo("CANCELLED");
        assertThat(deadline(old.id())).isEqualTo(originalDeadline);
        assertThat(attempt(old.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_run WHERE workspace_id = ? AND state = 'QUEUED'",
                        Long.class,
                        workspace))
                .isEqualTo(1);
        assertThat(jdbc.queryForMap("SELECT call_state, unreported_calls FROM llm_usage_event WHERE id = ?", call))
                .containsEntry("call_state", "SETTLED")
                .containsEntry("unreported_calls", 1);
        assertThat(runs.isCurrent(old, lease.epoch())).isFalse();
        transactions.executeWithoutResult(
                tx -> assertThat(runs.renew(lease.fence())).isEmpty());
        assertThatThrownBy(() -> transactions.executeWithoutResult(tx -> runs.requireCurrent(lease.fence())))
                .isInstanceOf(StaleRunException.class);
    }

    @Test
    void shouldTreatARenewalThatWinsAContinuationAsANoopWithoutAReaperFailure() {
        AgentRunRef old = enqueue(workspace, AgentRunBand.BATCH, "review:continued-renewal");
        AgentRunLease lease = claim().orElseThrow();
        UUID call = openCall(lease);
        expire(old.id());
        var renewal = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        renewal.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        var handler = new RecordingHandler(5) {
            @Override
            public LossOutcome lost(AgentRunFence fence) {
                renewal.executeWithoutResult(tx -> jdbc.update(
                        "UPDATE agent_run SET leased_until = now() + interval '1 minute' WHERE id = ?", fence.runId()));
                return new Continued(runs.continueExpired(fence, Duration.ZERO, Duration.ofMinutes(11), null));
            }
        };
        var meters = new SimpleMeterRegistry();
        try (var logs = new LogCapture(AgentRunReaper.class)) {
            new AgentRunReaper(repository, transactions, List.of(handler), meters, timing).reap();
            assertThat(logs.events("agent.run.reaper.failed")).isEmpty();
            assertThat(logs.events("agent.run.continued")).isEmpty();
        }
        assertThat(meters.counter(AgentMetrics.AGENT_RUN_REAPER_FAILURE).count())
                .isZero();
        assertThat(state(old.id())).isEqualTo("LEASED");
        assertThat(attempt(old.id())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_run WHERE workspace_id = ?", Long.class, workspace))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT call_state FROM llm_usage_event WHERE id = ?", String.class, call))
                .isEqualTo("OPEN");
    }

    @Test
    void shouldRollBackTheSuccessorAndSettlementWhenDomainRelinkFailsAndKeepTheFailureSignal() {
        AgentRunRef old = enqueue(workspace, AgentRunBand.BATCH, "review:continued-rollback");
        AgentRunLease lease = claim().orElseThrow();
        UUID call = openCall(lease);
        expire(old.id());
        var handler = new RecordingHandler(5) {
            @Override
            public LossOutcome lost(AgentRunFence fence) {
                runs.continueExpired(fence, Duration.ZERO, Duration.ofMinutes(11), null);
                throw new IllegalStateException("domain relink refused");
            }
        };
        var meters = new SimpleMeterRegistry();
        new AgentRunReaper(repository, transactions, List.of(handler), meters, timing).reap();
        assertThat(meters.counter(AgentMetrics.AGENT_RUN_REAPER_FAILURE).count())
                .isEqualTo(1);
        assertThat(meters.counter(AgentMetrics.AGENT_RUN_REAPED, "kind", "review", "outcome", "continued")
                        .count())
                .isZero();
        assertThat(state(old.id())).isEqualTo("LEASED");
        assertThat(attempt(old.id())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_run WHERE workspace_id = ?", Long.class, workspace))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT call_state FROM llm_usage_event WHERE id = ?", String.class, call))
                .isEqualTo("OPEN");
    }

    @Test
    void shouldSignalAnExpiredCompositionWithNoDomainInsteadOfHidingItAsAStaleFence() {
        AgentRunRef orphan = Objects.requireNonNull(transactions.execute(tx -> runs.enqueue(
                workspace, AgentRunKind.REVIEW_COMPOSE, AgentRunBand.BATCH, "review:missing-domain", null)));
        var lease = Objects.requireNonNull(transactions.execute(tx ->
                        runs.claimSubject(workspace, "review:missing-domain", Set.of(AgentRunKind.REVIEW_COMPOSE))))
                .orElseThrow();
        UUID call = openCall(lease);
        expire(orphan.id());
        var meters = new SimpleMeterRegistry();
        try (var logs = new LogCapture(AgentRunReaper.class)) {
            new AgentRunReaper(repository, transactions, List.of(composeKind), meters, timing).reap();
            assertThat(logs.events("agent.run.reaper.failed"))
                    .singleElement()
                    .satisfies(fields -> assertThat(fields)
                            .containsEntry("run.id", orphan.id().toString())
                            .containsEntry("error.type", IllegalStateException.class.getName()));
        }
        assertThat(meters.counter(AgentMetrics.AGENT_RUN_REAPER_FAILURE).count())
                .isEqualTo(1);
        assertThat(state(orphan.id())).isEqualTo("LEASED");
        assertThat(attempt(orphan.id())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_run WHERE workspace_id = ?", Long.class, workspace))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT call_state FROM llm_usage_event WHERE id = ?", String.class, call))
                .isEqualTo("OPEN");
    }

    private UUID openCall(AgentRunLease lease) {
        return Objects.requireNonNull(transactions.execute(tx -> usage.open(new LlmUsageRecorder.OpenCall(
                workspace,
                lease.runId(),
                lease.epoch(),
                "PRACTICE_REVIEW",
                UsageSourceType.REVIEW_JOB,
                UUID.randomUUID(),
                lease.epoch() - 1,
                null,
                ModelKind.CHAT,
                null,
                "compose-test",
                new LlmPriceSnapshot(
                        UsageFundingSource.INSTANCE, UsagePricingState.UNPRICED, null, null, null, null, null, null),
                null))));
    }

    @Test
    void shouldListTheRunsThatTheClaimOffersNextInItsOrderWithoutLeasingThem() {
        AgentRunRef batch = enqueue(workspace, AgentRunBand.BATCH, "review:due-batch");
        AgentRunRef interactive = enqueue(workspace, AgentRunBand.INTERACTIVE, "review:due-interactive");
        enqueue(workspace, AgentRunBand.BATCH, "review:due-batch");

        var due = runs.due(Set.of(AgentRunKind.REVIEW), 0, 10);

        assertThat(runs.nextVisible(workspace, List.of(batch.id(), interactive.id()), 2))
                .containsExactly(interactive.id(), batch.id());
        assertThat(runs.nextVisible(workspace, List.of(batch.id()), 1)).containsExactly(batch.id());
        assertThat(due)
                .extracting(AgentRuns.DueRun::run)
                .as("the interactive run first, and a subject's younger run not at all")
                .containsExactly(interactive, batch);
        assertThat(runs.due(Set.of(AgentRunKind.REVIEW_COMPOSE), 0, 10)).isEmpty();
        assertThat(runs.due(Set.of(AgentRunKind.REVIEW), 0, 1)).hasSize(1);
        assertThat(runs.due(Set.of(AgentRunKind.REVIEW), 1, 10))
                .extracting(AgentRuns.DueRun::run)
                .as("the next page starts after the first run")
                .containsExactly(batch);
        assertThat(state(batch.id())).isEqualTo("QUEUED");
    }

    @Test
    void shouldRequeueAnExpiredLeaseWithItsDomainRowAndLeaveARenewedOneAlone() {
        var handler = new RecordingHandler(2);
        var reaper = reaper(handler);
        enqueue(workspace, AgentRunBand.BATCH, "review:lost");
        enqueue(workspace, AgentRunBand.BATCH, "review:live");
        AgentRunLease lost = claim().orElseThrow();
        AgentRunLease live = claim().orElseThrow();
        expire(lost.runId());

        try (var logs = new LogCapture(AgentRunReaper.class)) {
            reaper.reap();

            assertThat(logs.events("agent.run.requeued"))
                    .as("the event names the run as the records of its holder do")
                    .singleElement()
                    .satisfies(fields -> assertThat(fields)
                            .containsEntry("run.id", lost.runId().toString())
                            .containsEntry("run.epoch", Integer.toString(lost.epoch()))
                            .containsEntry("subject.key", "review:lost")
                            .containsEntry("workspace.id", Long.toString(workspace))
                            .containsEntry("run.kind", "REVIEW"));
        }
        assertThat(handler.requeued).containsExactly(lost.fence());
        assertThat(handler.ended).isEmpty();
        assertThat(state(lost.runId())).isEqualTo("QUEUED");
        assertThat(attempt(lost.runId())).as("a lost lease spends an attempt").isEqualTo(1);
        assertThat(state(live.runId())).isEqualTo("LEASED");
        assertThat(handler.lockedBeforeWrite)
                .as("the domain row is locked before the run is written")
                .isTrue();
        transactions.executeWithoutResult(status -> assertThat(runs.renew(lost.fence()))
                .as("the lost holder cannot renew")
                .isEmpty());
    }

    @Test
    void shouldEndARunWhoseLeasesWereLostMoreOftenThanItsKindAllows() {
        var handler = new RecordingHandler(1);
        var reaper = reaper(handler);
        AgentRunRef run = enqueue(workspace, AgentRunBand.BATCH, "review:exhausted");
        expire(claim().orElseThrow().runId());
        reaper.reap();
        jdbc.update("UPDATE agent_run SET available_at = now() WHERE id = ?", run.id());
        AgentRunLease last = claim().orElseThrow();
        expire(last.runId());

        reaper.reap();

        assertThat(handler.ended).containsExactly(run.id() + ":" + last.epoch() + ":ATTEMPTS_EXHAUSTED");
        assertThat(state(run.id())).isEqualTo("ENDED");
        assertThat(stopReason(run.id())).isEqualTo("ATTEMPTS_EXHAUSTED");
    }

    @Test
    void shouldEndTheRunWhenItsKindEndedTheDomainRowInsteadOfQueuingItAgain() {
        var handler = new RecordingHandler(5) {
            @Override
            public LossOutcome lost(AgentRunFence fence) {
                super.lost(fence);
                return new End();
            }
        };
        var reaper = reaper(handler);
        enqueue(workspace, AgentRunBand.BATCH, "review:kind-budget");
        AgentRunLease lease = claim().orElseThrow();
        expire(lease.runId());

        reaper.reap();

        assertThat(state(lease.runId())).isEqualTo("ENDED");
        assertThat(stopReason(lease.runId())).isEqualTo("ATTEMPTS_EXHAUSTED");
    }

    @Test
    void shouldRollTheDomainBackWhenTheLeaseWasRenewedBeforeTheReaperWroteTheRun() {
        var renewing = new RecordingHandler(5) {
            @Override
            public LossOutcome lost(AgentRunFence fence) {
                // The holder renews between the reaper's read and its write.
                jdbc.update(
                        "UPDATE agent_run SET leased_until = now() + interval '1 minute' WHERE id = ?", fence.runId());
                return super.lost(fence);
            }
        };
        enqueue(workspace, AgentRunBand.BATCH, "review:renewed");
        AgentRunLease lease = claim().orElseThrow();
        expire(lease.runId());

        reaper(renewing).reap();

        assertThat(state(lease.runId()))
                .as("the renewal rolled back with the reaper's transaction")
                .isEqualTo("LEASED");
    }

    @Test
    void shouldTakeBackTheRunsBehindARunWhoseTakeBackFails() {
        enqueue(workspace, AgentRunBand.BATCH, "review:failing");
        enqueue(workspace, AgentRunBand.BATCH, "review:behind");
        AgentRunLease failing = claim().orElseThrow();
        AgentRunLease behind = claim().orElseThrow();
        // The failing lease expired first, so the reaper meets it first.
        jdbc.update("UPDATE agent_run SET leased_until = now() - interval '2 seconds' WHERE id = ?", failing.runId());
        expire(behind.runId());
        var handler = new RecordingHandler(5) {
            @Override
            public LossOutcome lost(AgentRunFence fence) {
                if (fence.runId().equals(failing.runId())) throw new IllegalStateException("the domain row is broken");
                return super.lost(fence);
            }
        };

        var meters = new SimpleMeterRegistry();
        var sampler = new AgentRunSampler(repository, meters, timing);
        var firstFailure =
                meters.get(AgentMetrics.AGENT_RUN_REAPER_FIRST_FAILURE).gauge();
        try (var logs = new LogCapture(AgentRunReaper.class)) {
            reaper(handler).reap();
            reaper(handler).reap();

            assertThat(logs.events("agent.run.reaper.failed"))
                    .singleElement()
                    .satisfies(fields -> assertThat(fields)
                            .containsEntry("run.id", failing.runId().toString())
                            .containsEntry("subject.key", "review:failing")
                            .containsEntry("run.failures", "1")
                            .containsKeys("run.failed_at", "run.retry_at")
                            .containsEntry("error.type", IllegalStateException.class.getName()));
            assertThat(logs.messagesAtLeast(Level.ERROR)).isEmpty();
        }
        assertThat(state(failing.runId())).isEqualTo("LEASED");
        assertThat(state(behind.runId())).isEqualTo("QUEUED");
        assertThat(handler.requeued).contains(behind.fence()).doesNotContain(failing.fence());
        sampler.sample();
        assertThat(firstFailure.value()).isPositive();

        // A second replica that read the same expired lease before the rollback cannot count it twice.
        transactions.executeWithoutResult(tx -> assertThat(
                        repository.retryReap(failing.runId(), workspace, failing.epoch(), "LEASED", 0, timing.read()))
                .isEmpty());
        assertThat(retryDelay(failing.runId())).isBetween(20L, 30L);
        jdbc.update("""
                UPDATE agent_run SET reap_retry_at = now(), reap_failed_at = now() - interval '1 hour'
                 WHERE id = ?
                """, failing.runId());
        try (var logs = new LogCapture(AgentRunReaper.class)) {
            reaper(handler).reap();

            assertThat(logs.messagesAtLeast(Level.ERROR)).hasSize(1);
            assertThat(logs.events("agent.run.reaper.failed"))
                    .singleElement()
                    .satisfies(fields -> assertThat(fields).containsEntry("run.failures", "2"));
        }
        assertThat(retryDelay(failing.runId())).isBetween(50L, 60L);
        assertThat(attempt(failing.runId())).isZero();

        var repaired = new RecordingHandler(0);
        reaper(repaired).reap();
        assertThat(state(failing.runId())).isEqualTo("LEASED");
        jdbc.update("UPDATE agent_run SET reap_retry_at = now() WHERE id = ?", failing.runId());
        reaper(repaired).reap();
        assertThat(state(failing.runId())).isEqualTo("ENDED");
        assertThat(stopReason(failing.runId())).isEqualTo("ATTEMPTS_EXHAUSTED");
        sampler.sample();
        assertThat(firstFailure.value()).isZero();
    }

    private long retryDelay(UUID id) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT floor(extract(epoch FROM reap_retry_at - now())) FROM agent_run WHERE id = ?", Long.class, id));
    }

    @Test
    void shouldRetryAStaleFenceWhenTheSameClaimIsStillExpired() {
        enqueue(workspace, AgentRunBand.BATCH, "review:still-expired");
        var lease = claim().orElseThrow();
        expire(lease.runId());
        var handler = new RecordingHandler(5) {
            @Override
            public LossOutcome lost(AgentRunFence fence) {
                throw new StaleRunException(fence);
            }
        };
        try (var logs = new LogCapture(AgentRunReaper.class)) {
            reaper(handler).reap();
            reaper(handler).reap();
            assertThat(logs.events("agent.run.reaper.failed"))
                    .singleElement()
                    .satisfies(fields -> assertThat(fields)
                            .containsEntry("run.id", lease.runId().toString())
                            .containsEntry("error.type", StaleRunException.class.getName())
                            .containsKey("run.retry_at"));
        }
        assertThat(retryDelay(lease.runId())).isPositive();
    }

    @Test
    void shouldContinueWhenEvenTheRetryWriteFails() {
        enqueue(workspace, AgentRunBand.BATCH, "review:unwritable");
        enqueue(workspace, AgentRunBand.BATCH, "review:behind");
        var first = claim().orElseThrow();
        var second = claim().orElseThrow();
        // Force the retry UPDATE itself to fail with integer overflow, after the owner rolled back.
        jdbc.update("""
                UPDATE agent_run SET leased_until = now() - interval '2 seconds', reap_failures = 2147483647,
                       reap_failed_at = now(), reap_retry_at = now() WHERE id = ?
                """, first.runId());
        expire(second.runId());
        var handler = new RecordingHandler(5) {
            @Override
            public LossOutcome lost(AgentRunFence fence) {
                if (fence.equals(first.fence())) throw new IllegalStateException("Owner refused the handoff");
                return super.lost(fence);
            }
        };
        try (var logs = new LogCapture(AgentRunReaper.class)) {
            reaper(handler).reap();
            assertThat(logs.events("agent.run.reaper.failed"))
                    .singleElement()
                    .satisfies(fields -> assertThat(fields)
                            .containsEntry("run.id", first.runId().toString())
                            .doesNotContainKey("run.retry_at"));
        }
        assertThat(state(second.runId())).isEqualTo("QUEUED");
    }

    @Test
    void shouldPauseOnlyTheOverdueRunThatFailedAndCapItsWait() {
        var waiting = enqueueWithin(workspace, "review:late", Duration.ofSeconds(1));
        var behind = enqueueWithin(workspace, "review:also-late", Duration.ofSeconds(1));
        jdbc.update(
                "UPDATE agent_run SET available_at = now() - interval '2 seconds' WHERE id IN (?, ?)",
                waiting.id(),
                behind.id());
        var broken = new RecordingHandler(5) {
            @Override
            public void ended(AgentRunRef run, int lastEpoch, AgentRunStopReason reason) {
                if (run.equals(waiting)) throw new IllegalStateException("Cannot end this job");
                super.ended(run, lastEpoch, reason);
            }
        };
        reaper(broken).reap();
        assertThat(stopReason(behind.id())).isEqualTo("NOT_STARTED");
        var repaired = new RecordingHandler(5);
        reaper(repaired).reap();
        assertThat(state(waiting.id())).isEqualTo("QUEUED");
        jdbc.update("UPDATE agent_run SET reap_retry_at = now(), reap_failures = 100 WHERE id = ?", waiting.id());
        reaper(broken).reap();
        assertThat(retryDelay(waiting.id())).isBetween(890L, 900L);
        jdbc.update("UPDATE agent_run SET reap_retry_at = now() WHERE id = ?", waiting.id());
        reaper(repaired).reap();
        assertThat(stopReason(waiting.id())).isEqualTo("NOT_STARTED");
    }

    @Test
    void shouldEndARunThatWaitedForRoomPastItsStartWindowButKeepOneThatWaitsBehindItsSubject() {
        var handler = new RecordingHandler(5);
        var reaper = reaper(handler);
        enqueue(workspace, AgentRunBand.BATCH, "review:window-held");
        assertThat(claimSubject(workspace, "review:window-held")).isPresent();
        AgentRunRef behind = enqueueWithin(workspace, "review:window-held", Duration.ofSeconds(1));
        AgentRunRef waited = enqueueWithin(workspace, "review:window-free", Duration.ofSeconds(1));
        sleep(Duration.ofMillis(1100));

        try (var logs = new LogCapture(AgentRunReaper.class)) {
            reaper.reap();

            assertThat(logs.events("agent.run.ended"))
                    .anySatisfy(fields -> assertThat(fields)
                            .containsEntry("run.id", waited.id().toString())
                            .containsEntry("run.stop_reason", "NOT_STARTED"));
        }
        assertThat(stopReason(waited.id())).isEqualTo("NOT_STARTED");
        assertThat(handler.ended).contains(waited.id() + ":0:NOT_STARTED");
        assertThat(state(behind.id()))
                .as("it waits for its subject, not for room")
                .isEqualTo("QUEUED");
    }

    @Test
    void shouldGiveARequeuedRunItsStartWindowAgain() {
        var reaper = reaper(new RecordingHandler(5));
        AgentRunRef run = enqueueWithin(workspace, "review:window-again", Duration.ofSeconds(2));
        AgentRunLease lease = claimSubject(workspace, "review:window-again").orElseThrow();
        sleep(Duration.ofMillis(2100));
        transactions.executeWithoutResult(
                status -> assertThat(runs.requeue(lease.fence(), AgentRuns.Charge.FREE, Duration.ZERO, null))
                        .isTrue());

        reaper.reap();

        assertThat(state(run.id())).as("due again just now").isEqualTo("QUEUED");
    }

    @Test
    void shouldLeaseNoRunOfACappedKindBeyondItsCap() {
        String conversation = "conversation:" + UUID.randomUUID();
        AgentRunRef first = enqueueTurn(workspace, conversation + "-a");
        AgentRunRef second = enqueueTurn(workspace, conversation + "-b");
        int leased = countLeasedTurns();

        AgentRunLease taken = claimCapped(leased + 1).orElseThrow();
        assertThat(List.of(first.id(), second.id())).contains(taken.runId());
        assertThat(claimCapped(leased + 1)).as("the cap is taken").isEmpty();
        transactions.executeWithoutResult(status -> assertThat(runs.end(taken.fence(), AgentRunStopReason.COMPLETED))
                .isEqualTo(AgentRuns.EndOutcome.ENDED));
        assertThat(claimCapped(leased + 1)).isPresent();
    }

    @Test
    void shouldLeaseATurnForTheShorterTurnLease() {
        String subject = "conversation:" + UUID.randomUUID();
        enqueueTurn(workspace, subject);

        AgentRunLease lease = Objects.requireNonNull(transactions.execute(
                        status -> runs.claimSubject(workspace, subject, Set.of(AgentRunKind.TURN))))
                .orElseThrow();

        assertThat(Duration.between(Instant.now(), lease.leasedUntil()))
                .isLessThanOrEqualTo(runs.capacity().turnLeaseTtl())
                .isLessThan(runs.capacity().leaseTtl());
    }

    @Test
    void shouldMoveADeadlineOnlyEarlierAndClearItWhenTheRunIsRequeued() {
        AgentRunRef run = enqueue(workspace, AgentRunBand.BATCH, "review:deadline-moves");
        AgentRunLease lease = claimSubject(workspace, "review:deadline-moves").orElseThrow();
        Instant early = Instant.now().plusSeconds(60).truncatedTo(ChronoUnit.MICROS);

        transactions.executeWithoutResult(status -> {
            assertThat(runs.endBy(run, early)).isTrue();
            assertThat(runs.endBy(run, early.plusSeconds(60))).isTrue();
        });
        assertThat(deadline(run.id())).as("a later deadline keeps the earlier").isEqualTo(early);
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE agent_run SET deadline = deadline + interval '1 hour' WHERE id = ?", run.id()))
                .hasMessageContaining("only moves earlier");
        transactions.executeWithoutResult(
                status -> assertThat(runs.requeue(lease.fence(), AgentRuns.Charge.FREE, Duration.ZERO, null))
                        .isTrue());
        assertThat(deadline(run.id())).as("the next claim sets its own").isNull();
    }

    @Test
    void shouldEndALeasedRunAtItsDeadlineAlthoughItsLeaseIsLive() {
        var handler = new RecordingHandler(5);
        var reaper = reaper(handler);
        AgentRunRef run = enqueue(workspace, AgentRunBand.BATCH, "review:overran");
        AgentRunLease lease = claimSubject(workspace, "review:overran").orElseThrow();
        transactions.executeWithoutResult(
                status -> runs.endBy(run, Instant.now().minusSeconds(1)));

        transactions.executeWithoutResult(status -> assertThat(runs.renew(lease.fence()))
                .as("no renewal past the deadline")
                .isEmpty());
        reaper.reap();

        assertThat(stopReason(run.id())).isEqualTo("DEADLINE");
        assertThat(handler.ended).containsExactly(run.id() + ":" + lease.epoch() + ":DEADLINE");
    }

    @Test
    void shouldTellAHolderWhetherItsEndEndedTheRunRepeatedAnEndOrCameTooLate() {
        enqueue(workspace, AgentRunBand.BATCH, "review:ends");
        AgentRunLease lease = claimSubject(workspace, "review:ends").orElseThrow();

        transactions.executeWithoutResult(status -> {
            assertThat(runs.end(lease.fence(), AgentRunStopReason.COMPLETED)).isEqualTo(AgentRuns.EndOutcome.ENDED);
            assertThat(runs.end(lease.fence(), AgentRunStopReason.COMPLETED))
                    .isEqualTo(AgentRuns.EndOutcome.ALREADY_ENDED);
            assertThat(runs.end(
                            new AgentRunFence(lease.runId(), lease.workspaceId(), lease.epoch() + 1),
                            AgentRunStopReason.COMPLETED))
                    .isEqualTo(AgentRuns.EndOutcome.STALE);
        });
    }

    @Test
    void shouldRefuseAHandedOffRunThatNoReviewJobKeeps() {
        AgentRunRef run = enqueue(workspace, AgentRunBand.BATCH, "review:handed-off");
        AgentRunLease lease = claimSubject(workspace, "review:handed-off").orElseThrow();

        assertThatThrownBy(() -> transactions.executeWithoutResult(
                        status -> runs.end(lease.fence(), AgentRunStopReason.HANDED_OFF)))
                .rootCause()
                .hasMessageContaining("a handed-off run belongs to the review job that it handed on");
        assertThat(stopReason(run.id())).as("the end rolled back").isNull();
    }

    /**
     * {@link AgentRunLifeTest} reads the same cases without a database. These tests call the statements alone, so they
     * leave out what {@link AgentRunLife} names as not described there.
     */
    @Test
    void shouldChangeEachRunInTheDatabaseAsTheRuleSays() {
        inARolledBackTransaction(() -> {
            for (var line : AgentRunCases.life()) assertChangesAsTheRuleSays(line.run(), null, line.change(), null);
            for (var line : AgentRunCases.lifeOfAComposition())
                assertChangesAsTheRuleSays(line.run(), null, line.change(), null);
        });
    }

    /** The claim clears the hold and the deferral, and no later change of the claimed run brings one of them back. */
    @Test
    void shouldChangeAClaimedRunThatWaitedInTheDatabaseAsTheRuleSays() {
        for (var change : changesOfTheCurrentClaim())
            inARolledBackTransaction(() -> {
                for (var run : AgentRunCases.waitingRuns())
                    for (int lease : List.of(1, -1))
                        assertChangesAsTheRuleSays(run, AgentRunCases.minutes(lease), change, null);
            });
    }

    @Test
    void shouldChangeARunOfAnyKindInAnyStateInTheDatabaseAsTheRuleSays() {
        for (var change : changesOfTheCurrentClaim())
            inARolledBackTransaction(() -> {
                for (var run : AgentRunCases.everyRun()) {
                    assertChangesAsTheRuleSays(run, null, change, null);
                    // The clock of a replay moves only the deadlines of conversations.
                    AgentRunLife life = run.at(Instant.EPOCH);
                    if (life.deadline() != null
                            && (life.kind() == AgentRunKind.TURN || life.kind() == AgentRunKind.REVIEW))
                        assertChangesAsTheRuleSays(run, null, change, Duration.ofHours(2));
                }
            });
    }

    /** The table has the changes of another claim, so the tests over many runs leave them out. */
    private static List<AgentRunCases.Change> changesOfTheCurrentClaim() {
        return AgentRunCases.changes().stream()
                .filter(change -> !change.stale())
                .toList();
    }

    /** {@link AgentRunOrderTest} reads the same cases without a database. */
    @Test
    void shouldOfferEachQueueInTheDatabaseAsTheRuleSays() {
        var places = places();
        var lines = new ArrayList<>(AgentRunCases.order());
        lines.addAll(AgentRunCases.orderOfAComposition());
        for (var line : lines)
            inARolledBackTransaction(() -> {
                insert(line.queue(repository.databaseClock(), places), "{}");

                assertThat(offered(AgentRunCases.SANDBOX)).as(line.name()).isEqualTo(line.ids());
            });
    }

    /**
     * Random queues: the dispatch lists the runs of each, claims empty it one by one, the reaper ends its overdue runs,
     * and a retry looks for an earlier first measurement. Each answer is the one of the rule.
     */
    @Test
    void shouldOrderRandomQueuesInTheDatabaseAsTheRuleSays() {
        var places = places();
        var pool = measuringPool();
        int claimed = 0;
        for (int seed = 0; seed < 50; seed++) {
            long number = seed;
            claimed += countInARolledBackTransaction(() -> {
                Instant now = repository.databaseClock();
                var queue = AgentRunCases.queue(number).stream()
                        .map(run -> run.entry(now, places))
                        .toList();
                insert(queue, pool.jobConfiguration());

                assertOffersAsTheRuleSays(number, queue);
                assertEndsLateRunsAsTheRuleSays(number, queue);
                for (var retry : queue)
                    if (retry.life().kind() == AgentRunKind.REVIEW
                            && retry.life().state() == AgentRunState.LEASED)
                        assertThat(foundEarlierFirstMeasurement(retry, pool, places))
                                .as("queue %d: a first measurement before %s", number, retry)
                                .isEqualTo(hasEarlierFirstMeasurement(retry, queue));
                return assertClaimsAsTheRuleSays(number, queue);
            });
        }
        assertThat(claimed).as("claims").isGreaterThan(50);
    }

    @Test
    void shouldFindAFirstTryAheadOfARetryInTheDatabaseAsTheRuleSays() {
        var places = places();
        var pool = measuringPool();
        for (var line : AgentRunCases.retries())
            inARolledBackTransaction(() -> {
                Instant now = repository.databaseClock();
                var retry = line.retry().entry(now, places);
                var queue = List.of(retry, line.first().entry(now, places));
                insert(queue, pool.jobConfiguration());

                assertThat(foundEarlierFirstMeasurement(retry, pool, places))
                        .as(line.name())
                        .isEqualTo(line.ahead());
                assertThat(hasEarlierFirstMeasurement(retry, queue))
                        .as("the rule: %s", line.name())
                        .isEqualTo(line.ahead());
            });
    }

    private boolean foundEarlierFirstMeasurement(
            AgentRunOrder.Entry retry, MeasuringPool pool, AgentRunCases.Workspaces places) {
        return jobs.hasEarlierFirstMeasurement(
                retry.id(),
                retry.workspaceId(),
                pool.id(),
                JOB_SCHEMA,
                AgentRunCases.AGING.toSeconds(),
                List.of(places.first(), places.second()));
    }

    /**
     * Runs {@code change} on a stored run, and compares the row with the rule at the times around the statement.
     *
     * @param claimed null for a change of the run as it is, or how long the lease of a claim before the change still holds
     */
    private void assertChangesAsTheRuleSays(
            AgentRunCases.Run run,
            @Nullable Duration claimed,
            AgentRunCases.Change change,
            @Nullable Duration replayAhead) {
        Instant moment = repository.databaseClock();
        AgentRunLife stored = run.at(moment);
        boolean draft = stored.kind() == AgentRunKind.DRAFT_REPORT;
        String subject = draft ? "draft:" + UUID.randomUUID() + ":1" : "subject:" + UUID.randomUUID();
        var ref = new AgentRunRef(UUID.randomUUID(), draft ? AgentRunRef.INSTANCE_SCOPE : workspace);
        Instant replay = replayAhead == null ? null : moment.plus(replayAhead);

        jdbc.execute("SAVEPOINT one_change");
        insert(new AgentRunOrder.Entry(
                ref.id(), ref.workspaceId(), true, subject, AgentRunBand.BATCH, moment, null, null, stored));
        if (claimed != null) {
            var claim = AgentRunCases.claim();
            assertThat(claim.statement().write(repository, claim.target(ref, subject, stored, moment), timing.read()))
                    .as("a claim of %s", stored)
                    .isTrue();
            jdbc.update(
                    "UPDATE agent_run SET leased_until = ? WHERE id = ?", timestamp(moment.plus(claimed)), ref.id());
        }
        AgentRunLife before = claimed == null ? stored : life(ref.id());
        var target = change.target(ref, subject, before, moment);
        Instant from = repository.databaseClock();
        boolean changed = change.statement().write(repository, target, new AgentRunTiming.Reading(replay));
        Instant to = repository.databaseClock();
        AgentRunLife after = life(ref.id());
        jdbc.execute("ROLLBACK TO SAVEPOINT one_change");

        var earliest = change.rule().apply(target, new AgentRunLife.Time(from, replay == null ? from : replay));
        var latest = change.rule().apply(target, new AgentRunLife.Time(to, replay == null ? to : replay));
        String what = change + " on " + before + " at " + moment;
        assertThat(changed).as(what).isEqualTo(earliest.isPresent()).isEqualTo(latest.isPresent());
        var first = AgentRunCases.values(earliest.orElse(before));
        var last = AgentRunCases.values(latest.orElse(before));
        AgentRunCases.values(after).forEach((name, value) -> {
            if (value instanceof Instant at
                    && first.get(name) instanceof Instant start
                    && last.get(name) instanceof Instant end)
                assertThat(at).as("%s of %s", name, what).isBetween(start, end);
            else assertThat(value).as("%s of %s", name, what).isEqualTo(first.get(name));
        });
    }

    private void assertOffersAsTheRuleSays(long seed, List<AgentRunOrder.Entry> queue) {
        for (var kinds : List.of(AgentRunCases.SANDBOX, Set.of(AgentRunKind.REVIEW), Set.of(AgentRunKind.TURN)))
            assertThat(offered(kinds))
                    .as("queue %d: the offer of %s", seed, kinds)
                    .isEqualTo(offeredByTheRule(queue, kinds));
    }

    private int assertClaimsAsTheRuleSays(long seed, List<AgentRunOrder.Entry> queue) {
        List<AgentRunOrder.Entry> open = new ArrayList<>(queue);
        for (int claims = 0; ; claims++) {
            var lease = repository
                    .claim(
                            names(AgentRunCases.SANDBOX),
                            List.of(),
                            AgentRunCases.LEASES.run().toSeconds(),
                            AgentRunCases.LEASES.conversation().toSeconds(),
                            AgentRunCases.AGING.toSeconds(),
                            timing.read())
                    .map(AgentRunRepository.LeaseRow::getId);
            var offer = offeredByTheRule(open, AgentRunCases.SANDBOX);
            assertThat(lease)
                    .as("queue %d: claim %d", seed, claims)
                    .isEqualTo(offer.stream().findFirst());
            if (lease.isEmpty()) return claims;
            var time = AgentRunLife.Time.of(repository.databaseClock());
            open.replaceAll(run -> run.id().equals(lease.get())
                    ? run.with(run.life().claim(time, AgentRunCases.LEASES).orElseThrow())
                    : run);
        }
    }

    private void assertEndsLateRunsAsTheRuleSays(long seed, List<AgentRunOrder.Entry> queue) {
        for (var run : queue) {
            var subject = queue.stream()
                    .filter(other -> other.workspaceId() == run.workspaceId()
                            && other.subject().equals(run.subject()))
                    .toList();
            var reason = AgentRunStopReason.NOT_STARTED;
            var time = AgentRunLife.Time.of(repository.databaseClock());
            jdbc.execute("SAVEPOINT one_end");
            int ended = repository.endExpired(
                    run.id(), run.workspaceId(), run.life().epoch(), reason.name(), timing.read());
            jdbc.execute("ROLLBACK TO SAVEPOINT one_end");
            boolean late = run.life()
                    .endLate(run.life().epoch(), reason, time, AgentRunOrder.firstOfSubject(run, subject))
                    .isPresent();
            assertThat(ended == 1).as("queue %d: the late end of %s", seed, run).isEqualTo(late);
        }
    }

    /** The rule of {@link ReviewJobRepository#hasEarlierFirstMeasurement}: the retry's own lease counts for nobody. */
    private boolean hasEarlierFirstMeasurement(AgentRunOrder.Entry retry, List<AgentRunOrder.Entry> queue) {
        var time = AgentRunLife.Time.of(repository.databaseClock());
        var others = queue.stream().filter(run -> !run.id().equals(retry.id())).toList();
        var order = AgentRunOrder.order(others, time.now(), AgentRunCases.AGING);
        return AgentRunOrder.offered(queue, Set.of(AgentRunKind.REVIEW), time, AgentRunCases.AGING).stream()
                .anyMatch(run -> run.submittedAt() != null && !measuredBefore(run) && order.compare(run, retry) < 0);
    }

    private List<UUID> offeredByTheRule(List<AgentRunOrder.Entry> queue, Set<AgentRunKind> kinds) {
        var time = AgentRunLife.Time.of(repository.databaseClock());
        return AgentRunOrder.offered(queue, kinds, time, AgentRunCases.AGING).stream()
                .map(AgentRunOrder.Entry::id)
                .toList();
    }

    private List<UUID> offered(Set<AgentRunKind> kinds) {
        return repository.findDue(names(kinds), 0, 100, AgentRunCases.AGING.toSeconds(), timing.read()).stream()
                .map(AgentRunRepository.DueRow::getId)
                .toList();
    }

    private static List<String> names(Set<AgentRunKind> kinds) {
        return kinds.stream().map(Enum::name).toList();
    }

    private AgentRunCases.Workspaces places() {
        var suspended = TestEntities.activeWorkspace("runs-suspended-" + UUID.randomUUID());
        long id = workspaces.save(suspended).getId();
        jdbc.update("UPDATE workspace SET status='SUSPENDED' WHERE id=?", id);
        return new AgentRunCases.Workspaces(workspace, other, id);
    }

    private void inARolledBackTransaction(Runnable work) {
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            work.run();
        });
    }

    private int countInARolledBackTransaction(IntSupplier work) {
        return Objects.requireNonNull(transactions.<Integer>execute(status -> {
            status.setRollbackOnly();
            return work.getAsInt();
        }));
    }

    /** Stores a queue: each run, its question in the conversation, and the job of an open review. */
    private void insert(List<AgentRunOrder.Entry> queue, String jobConfiguration) {
        // The rows that these rows belong to are missing, and no statement of a run reads them.
        jdbc.execute("SET LOCAL session_replication_role = 'replica'");
        for (var run : queue) {
            insert(run);
            if (run.question() != null) insertQuestion(run, run.question());
            if (run.submittedAt() != null && run.life().state() != AgentRunState.ENDED)
                insertJob(run, run.submittedAt(), jobConfiguration);
        }
        jdbc.execute("SET LOCAL session_replication_role = 'origin'");
    }

    private void insert(AgentRunOrder.Entry run) {
        AgentRunLife life = run.life();
        jdbc.update(
                """
                INSERT INTO agent_run(id, workspace_id, holder, kind, band, concurrency_key, state, attempt, lease_epoch,
                    leased_until, available_at, start_within_seconds, deadline, deferred_until, hold_reason, stop_reason,
                    created_at, started_at, ended_at)
                VALUES (?, NULLIF(?, 0), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                run.id(),
                run.workspaceId(),
                (life.heldByServer() ? AgentRunHolder.SERVER : AgentRunHolder.SANDBOX).name(),
                life.kind().name(),
                run.band().name(),
                run.subject(),
                life.state().name(),
                life.attempt(),
                life.epoch(),
                timestamp(life.leasedUntil()),
                timestamp(life.availableAt()),
                life.startWithin() == null ? null : life.startWithin().toSeconds(),
                timestamp(life.deadline()),
                timestamp(life.deferredUntil()),
                life.hold() == null ? null : life.hold().name(),
                life.stopReason() == null ? null : life.stopReason().name(),
                timestamp(run.createdAt()),
                timestamp(life.startedAt()),
                life.state() == AgentRunState.ENDED ? timestamp(life.availableAt()) : null);
    }

    private void insertQuestion(AgentRunOrder.Entry run, long place) {
        UUID turn = UUID.randomUUID();
        UUID conversation =
                UUID.nameUUIDFromBytes((run.workspaceId() + ":" + run.subject()).getBytes(StandardCharsets.UTF_8));
        jdbc.update("""
                INSERT INTO conversation_turn(id, workspace_id, conversation_id, account_id, request_id, status, surface,
                    attempt, run_id, created_at)
                VALUES (?, ?, ?, 1, ?, 'QUEUED', 'APP', 0, ?, now())
                """, turn, run.workspaceId(), conversation, turn.toString(), run.id());
        jdbc.update("""
                INSERT INTO conversation_entry(id, workspace_id, conversation_id, account_id, turn_id, seq, kind, surface,
                    text, created_at)
                VALUES (?, ?, ?, 1, ?, ?, 'USER', 'APP', 'Why?', now())
                """, UUID.randomUUID(), run.workspaceId(), conversation, turn, place);
    }

    private void insertJob(AgentRunOrder.Entry run, Instant submittedAt, String configuration) {
        jdbc.update(
                """
                INSERT INTO review_job(id, review_id, workspace_id, run_id, status, submitted_at, admitted_at, trace_id,
                    input, config_snapshot)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'queue', '{}', CAST(? AS jsonb))
                """,
                UUID.randomUUID(),
                UUID.randomUUID(),
                run.workspaceId(),
                run.id(),
                run.life().state() == AgentRunState.LEASED ? "RUNNING" : "QUEUED",
                timestamp(submittedAt),
                measuredBefore(run) ? timestamp(submittedAt) : null,
                configuration);
    }

    /** A review that was claimed before had its first measurement admitted. */
    private static boolean measuredBefore(AgentRunOrder.Entry run) {
        return run.life().epoch() > 0;
    }

    private AgentRunLife life(UUID runId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT * FROM agent_run WHERE id = ?",
                (row, number) -> {
                    long within = row.getLong("start_within_seconds");
                    Duration startWithin = row.wasNull() ? null : Duration.ofSeconds(within);
                    String hold = row.getString("hold_reason");
                    String reason = row.getString("stop_reason");
                    return new AgentRunLife(
                            AgentRunKind.valueOf(row.getString("kind")),
                            AgentRunState.valueOf(row.getString("state")),
                            row.getInt("attempt"),
                            row.getInt("lease_epoch"),
                            row.getTimestamp("available_at").toInstant(),
                            startWithin,
                            instant(row.getTimestamp("deadline")),
                            instant(row.getTimestamp("leased_until")),
                            instant(row.getTimestamp("started_at")),
                            hold == null ? null : AgentRunHold.valueOf(hold),
                            instant(row.getTimestamp("deferred_until")),
                            reason == null ? null : AgentRunStopReason.valueOf(reason));
                },
                runId));
    }

    private static @Nullable Timestamp timestamp(@Nullable Instant at) {
        return at == null ? null : Timestamp.from(at);
    }

    private static @Nullable Instant instant(@Nullable Timestamp at) {
        return at == null ? null : at.toInstant();
    }

    /** A pool with one model, and the configuration of a job that measures with it. */
    private record MeasuringPool(long id, String jobConfiguration) {}

    private MeasuringPool measuringPool() {
        String slug = "queues-" + UUID.randomUUID();
        long pool = inserted(
                "INSERT INTO llm_call_pool(created_at, display_name, slug) VALUES (now(), 'Queues', ?) RETURNING id",
                slug);
        long connection = inserted("""
                INSERT INTO llm_connection(slug, display_name, base_url, api_protocol, created_at)
                VALUES (?, 'Queues', 'https://llm.example/v1', 'openai-completions', now()) RETURNING id
                """, slug);
        long model = inserted("""
                INSERT INTO llm_model(connection_id, slug, display_name, upstream_model_id, created_at, call_pool_id)
                VALUES (?, ?, 'Queues', 'model', now(), ?) RETURNING id
                """, connection, slug, pool);
        return new MeasuringPool(pool, """
                {"schemaVersion": %d, "model": {"connectionScope": "INSTANCE", "connectionId": %d, "modelId": %d}}
                """.formatted(JOB_SCHEMA, connection, model));
    }

    private long inserted(String sql, Object... values) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, values));
    }

    private AgentRunRef enqueueWithin(long workspaceId, String subject, Duration startWithin) {
        AgentRunRef run = Objects.requireNonNull(transactions.execute(
                status -> runs.enqueue(workspaceId, AgentRunKind.REVIEW, AgentRunBand.BATCH, subject, startWithin)));
        sleep();
        return run;
    }

    private AgentRunRef enqueueTurn(long workspaceId, String subject) {
        AgentRunRef run = Objects.requireNonNull(transactions.execute(
                status -> runs.enqueue(workspaceId, AgentRunKind.TURN, AgentRunBand.INTERACTIVE, subject, null)));
        sleep();
        return run;
    }

    private Optional<AgentRunLease> claimCapped(int cap) {
        return Objects.requireNonNull(transactions.execute(status -> runs.claimCapped(AgentRunKind.TURN, cap)));
    }

    private int countLeasedTurns() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM agent_run WHERE kind = 'TURN' AND state = 'LEASED'", Integer.class));
    }

    private @Nullable Instant deadline(UUID runId) {
        Timestamp at = jdbc.queryForObject("SELECT deadline FROM agent_run WHERE id = ?", Timestamp.class, runId);
        return at == null ? null : at.toInstant();
    }

    @Test
    void shouldOfferAndLeaseNoRunWhileAMigrationRunsAndLeaseItOnceTheMigrationEnds() throws Exception {
        AgentRunRef run = enqueue(workspace, AgentRunBand.BATCH, "review:barrier");

        try (var _ = RunningMigration.start(dataSource)) {
            assertThat(claim()).isEmpty();
            assertThat(claimSubject(workspace, "review:barrier")).isEmpty();
            Optional<AgentRunLease> capped = transactions.execute(status -> runs.claimCapped(AgentRunKind.REVIEW, 100));
            assertThat(capped).isEmpty();
            // Each in its own read-only transaction, as the dispatch and the wait read it.
            assertThat(runs.due(Set.of(AgentRunKind.REVIEW), 0, 100))
                    .as("no sandbox starts for the run")
                    .isEmpty();
            assertThat(runs.dueOf(Set.of(AgentRunKind.REVIEW), List.of(workspace), List.of("review:barrier")))
                    .as("no waiting next wakes for the run")
                    .isEmpty();
            assertThat(state(run.id())).isEqualTo("QUEUED");
        }

        assertThat(claimSubject(workspace, "review:barrier"))
                .map(AgentRunLease::runId)
                .contains(run.id());
    }

    @Test
    void shouldLetARunLeasedBeforeAMigrationRenewAndEndWhileTheMigrationRuns() throws Exception {
        AgentRunRef run = enqueue(workspace, AgentRunBand.BATCH, "review:in-flight");
        AgentRunLease lease = claimSubject(workspace, "review:in-flight").orElseThrow();

        try (var _ = RunningMigration.start(dataSource)) {
            transactions.executeWithoutResult(status -> {
                assertThat(runs.renew(lease.fence())).isPresent();
                assertThat(runs.end(lease.fence(), AgentRunStopReason.COMPLETED))
                        .isEqualTo(AgentRuns.EndOutcome.ENDED);
            });
            assertThat(state(run.id())).isEqualTo("ENDED");
        }
    }

    @Test
    void shouldRefuseANewLeaseOfAnyStatementShapeWhileAMigrationRunsAndLetTheMigrationTakeIt() throws Exception {
        AgentRunRef run = enqueue(workspace, AgentRunBand.BATCH, "review:shape");
        // Not the claim's own statement: a claim that forgot the barrier condition, written another way.
        String lease = "UPDATE agent_run r SET state = 'LEASED', lease_epoch = (r.lease_epoch + 1),"
                + " started_at = COALESCE(r.started_at, clock_timestamp()),"
                + " leased_until = clock_timestamp() + interval '1 minute' WHERE r.id = ?";

        try (var migration = RunningMigration.start(dataSource)) {
            assertThatThrownBy(() -> jdbc.update(lease, run.id())).hasMessageContaining("takes no new lease");
            assertThat(state(run.id())).isEqualTo("QUEUED");
            assertThat(migration.update(lease, run.id()))
                    .as("the migration's own session passes the barrier")
                    .isOne();
        }
        assertThat(state(run.id())).isEqualTo("LEASED");
    }

    private Optional<AgentRunLease> claim() {
        return Objects.requireNonNull(
                transactions.execute(status -> runs.claim(Set.of(AgentRunKind.REVIEW), List.of())));
    }

    private Optional<AgentRunLease> claimSubject(long workspaceId, String subject) {
        return Objects.requireNonNull(
                transactions.execute(status -> runs.claimSubject(workspaceId, subject, Set.of(AgentRunKind.REVIEW))));
    }

    private AgentRunRef enqueue(long workspaceId, AgentRunBand band, String subject) {
        AgentRunRef run = Objects.requireNonNull(
                transactions.execute(status -> runs.enqueue(workspaceId, AgentRunKind.REVIEW, band, subject, null)));
        // Creation times of runs queued within one clock tick could tie; each run is a little later.
        sleep();
        return run;
    }

    private static void sleep() {
        sleep(Duration.ofMillis(2));
    }

    private static void sleep(Duration wait) {
        try {
            Thread.sleep(wait); // NOPMD - the run's timestamps must differ, which needs real elapsed time
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void expire(UUID runId) {
        jdbc.update("UPDATE agent_run SET leased_until = now() - interval '1 second' WHERE id = ?", runId);
    }

    private @Nullable String state(UUID runId) {
        return jdbc.query("SELECT state FROM agent_run WHERE id = ?", (rs, row) -> rs.getString(1), runId).stream()
                .findFirst()
                .orElse(null);
    }

    private @Nullable String stopReason(UUID runId) {
        return jdbc.queryForObject("SELECT stop_reason FROM agent_run WHERE id = ?", String.class, runId);
    }

    private int attempt(UUID runId) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT attempt FROM agent_run WHERE id = ?", Integer.class, runId));
    }

    private void assertRefused(String sql, UUID runId) {
        Supplier<Integer> update = () -> jdbc.update(sql, runId);
        assertThatThrownBy(update::get).as(sql).isNotNull();
    }

    private AgentRunReaper reaper(AgentRunHandler handler) {
        return new AgentRunReaper(repository, transactions, List.of(handler), new SimpleMeterRegistry(), timing);
    }

    /** A kind whose domain row is a list: it records what the reaper hands it, in order. */
    private class RecordingHandler implements AgentRunHandler {
        private final int retries;
        final List<AgentRunFence> requeued = new ArrayList<>();
        final List<String> ended = new ArrayList<>();
        boolean lockedBeforeWrite;
        private @Nullable AgentRunRef locked;

        RecordingHandler(int retries) {
            this.retries = retries;
        }

        @Override
        public AgentRunKind kind() {
            return AgentRunKind.REVIEW;
        }

        @Override
        public int retries() {
            return retries;
        }

        @Override
        public void lock(AgentRunRef run) {
            // Nothing has written the run yet when the reaper asks for the domain lock.
            lockedBeforeWrite = !"ENDED".equals(state(run.id()));
            locked = run;
        }

        @Override
        public LossOutcome lost(AgentRunFence fence) {
            assertThat(locked).isEqualTo(fence.run());
            assertThat(state(fence.runId()))
                    .as("the domain moves before the run")
                    .isEqualTo("LEASED");
            requeued.add(fence);
            return new Requeue();
        }

        @Override
        public void ended(AgentRunRef run, int lastEpoch, AgentRunStopReason reason) {
            assertThat(locked).isEqualTo(run);
            ended.add(run.id() + ":" + lastEpoch + ":" + reason);
        }
    }
}
