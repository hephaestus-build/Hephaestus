package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageEvent;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.aimodels.usage.MeasurementVerification;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewAttemptHistory.RetainedAttempt;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueueJob;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewUsageAttempt;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewUsageSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

class ReviewUsageBulkQueryIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private LlmUsageEventRepository ledger;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewRuntimeQuery runtime;

    @Autowired
    private AgentRuns agentRuns;

    @Autowired
    private ReviewRuntimeRepository repository;

    @Autowired
    private RunModelUsage modelUsage;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private ReviewAttemptHistory history;

    @Test
    void shouldReadOnlyRequestedTenantReviewsAndKeepAllCanonicalSourceAttempts() {
        var workspace = workspace("bulk-usage");
        var other = workspace("bulk-usage-other");
        var review = UUID.randomUUID();
        var freeReview = UUID.randomUUID();
        var unrequested = UUID.randomUUID();
        var missing = UUID.randomUUID();
        var foreignReview = UUID.randomUUID();
        review(workspace, review);
        review(workspace, freeReview);
        review(workspace, unrequested);
        review(other, foreignReview);
        var source = UUID.randomUUID();
        var first = event(
                workspace,
                review,
                source,
                UsageSourceType.REVIEW_JOB,
                0,
                2,
                100,
                50,
                20,
                new BigDecimal("0.25"),
                UsagePricingState.PRICED);
        first.setCacheReadTokens(10);
        first.setCacheWriteTokens(2);
        var script = event(
                workspace,
                review,
                source,
                UsageSourceType.PRACTICE_SCRIPT_DECISION,
                0,
                3,
                200,
                70,
                30,
                new BigDecimal("0.50"),
                UsagePricingState.PRICED);
        script.setCacheReadTokens(20);
        script.setCacheWriteTokens(3);
        var continuation = event(
                workspace,
                review,
                source,
                UsageSourceType.REVIEW_JOB,
                1,
                4,
                400,
                90,
                40,
                null,
                UsagePricingState.UNPRICED);
        continuation.setCacheReadTokens(40);
        continuation.setCacheWriteTokens(4);
        ledger.saveAllAndFlush(List.of(
                first,
                script,
                continuation,
                event(
                        workspace,
                        freeReview,
                        UUID.randomUUID(),
                        UsageSourceType.REVIEW_JOB,
                        0,
                        1,
                        10,
                        6,
                        2,
                        BigDecimal.ZERO,
                        UsagePricingState.NO_CHARGE),
                event(
                        workspace,
                        unrequested,
                        UUID.randomUUID(),
                        UsageSourceType.REVIEW_JOB,
                        0,
                        99,
                        9900,
                        990,
                        900,
                        new BigDecimal("99"),
                        UsagePricingState.PRICED),
                event(
                        other,
                        foreignReview,
                        UUID.randomUUID(),
                        UsageSourceType.REVIEW_JOB,
                        0,
                        88,
                        8800,
                        880,
                        800,
                        new BigDecimal("88"),
                        UsagePricingState.PRICED),
                event(
                        workspace,
                        null,
                        UUID.randomUUID(),
                        UsageSourceType.CONVERSATION_TURN,
                        0,
                        77,
                        7700,
                        770,
                        700,
                        new BigDecimal("77"),
                        UsagePricingState.PRICED)));

        var result = runtime.usageByReview(workspace.getId(), Set.of(review, freeReview, missing, foreignReview));

        assertThat(result).containsOnlyKeys(review, freeReview);
        var measured = Objects.requireNonNull(result.get(review));
        assertThat(measured.calls()).isEqualTo(9);
        assertThat(measured.inputTokens()).isEqualTo(700);
        assertThat(measured.outputTokens()).isEqualTo(210);
        assertThat(measured.priced()).isFalse();
        assertThat(measured.costUsd()).isNull();
        assertThat(measured.attempts())
                .containsExactly(
                        new ReviewUsageAttempt(
                                source,
                                0,
                                5,
                                300,
                                120,
                                50,
                                30,
                                5,
                                new BigDecimal("0.750000"),
                                UsagePricingState.PRICED,
                                false),
                        new ReviewUsageAttempt(
                                source, 1, 4, 400, 90, 40, 40, 4, null, UsagePricingState.UNPRICED, false));
        assertThat(runtime.usage(workspace.getId(), review)).isEqualTo(measured);
        var free = Objects.requireNonNull(result.get(freeReview));
        assertThat(free.priced()).isTrue();
        assertThat(free.costUsd()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(free.attempts())
                .singleElement()
                .satisfies(attempt -> assertThat(attempt.pricingState()).isEqualTo(UsagePricingState.NO_CHARGE));
        assertThat(runtime.usageByReview(other.getId(), Set.of(foreignReview)))
                .hasEntrySatisfying(
                        foreignReview, usage -> assertThat(usage.calls()).isEqualTo(88));
    }

    @Test
    void shouldReadUsageWhenTheRequestedReviewSetExceedsThePostgresqlParameterLimit() {
        var workspace = workspace("bulk-usage-large");
        var other = workspace("bulk-usage-large-other");
        var review = UUID.randomUUID();
        var foreignReview = UUID.randomUUID();
        review(workspace, review);
        review(other, foreignReview);
        var source = UUID.randomUUID();
        ledger.saveAllAndFlush(List.of(
                event(
                        workspace,
                        review,
                        source,
                        UsageSourceType.REVIEW_JOB,
                        0,
                        2,
                        100,
                        50,
                        20,
                        new BigDecimal("0.25"),
                        UsagePricingState.PRICED),
                event(
                        workspace,
                        review,
                        source,
                        UsageSourceType.REVIEW_JOB,
                        1,
                        3,
                        200,
                        60,
                        30,
                        null,
                        UsagePricingState.UNPRICED),
                event(
                        other,
                        foreignReview,
                        UUID.randomUUID(),
                        UsageSourceType.REVIEW_JOB,
                        0,
                        88,
                        8800,
                        880,
                        800,
                        new BigDecimal("88"),
                        UsagePricingState.PRICED)));
        var reviewIds = new HashSet<UUID>();
        reviewIds.add(review);
        reviewIds.add(foreignReview);
        for (long id = 0; id < 65_536; id++) {
            reviewIds.add(new UUID(0, id));
        }
        assertThat(reviewIds).hasSizeGreaterThan(65_535);

        var result = runtime.usageByReview(workspace.getId(), reviewIds);

        assertThat(result).containsOnlyKeys(review);
        var measured = Objects.requireNonNull(result.get(review));
        assertThat(measured.calls()).isEqualTo(5);
        assertThat(measured.inputTokens()).isEqualTo(300);
        assertThat(measured.outputTokens()).isEqualTo(110);
        assertThat(measured.priced()).isFalse();
        assertThat(measured.costUsd()).isNull();
        assertThat(measured.attempts())
                .containsExactly(
                        new ReviewUsageAttempt(
                                source,
                                0,
                                2,
                                100,
                                50,
                                20,
                                0,
                                0,
                                new BigDecimal("0.250000"),
                                UsagePricingState.PRICED,
                                false),
                        new ReviewUsageAttempt(
                                source, 1, 3, 200, 60, 30, 0, 0, null, UsagePricingState.UNPRICED, false));
    }

    @Test
    void shouldCountACallWhoseUsageWasNotMeasuredAtItsUpperBoundAndMarkTheCost() {
        var workspace = workspace("bulk-usage-bound");
        var review = UUID.randomUUID();
        var blind = UUID.randomUUID();
        review(workspace, review);
        review(workspace, blind);
        var source = UUID.randomUUID();
        var measured = event(
                workspace,
                review,
                source,
                UsageSourceType.REVIEW_JOB,
                0,
                1,
                100,
                50,
                0,
                new BigDecimal("0.25"),
                UsagePricingState.PRICED);
        measured.setCostBoundUsd(new BigDecimal("0.90"));
        var unmeasured = event(
                workspace, review, source, UsageSourceType.REVIEW_JOB, 0, 1, 0, 0, 0, null, UsagePricingState.UNPRICED);
        unmeasured.setMeasurementVerification(MeasurementVerification.UNVERIFIABLE);
        unmeasured.setUnreportedCalls(1);
        unmeasured.setCostBoundUsd(new BigDecimal("0.10"));
        var settled = event(
                workspace, review, source, UsageSourceType.REVIEW_JOB, 1, 1, 0, 0, 0, null, UsagePricingState.UNPRICED);
        settled.setMeasurementVerification(MeasurementVerification.UNVERIFIABLE);
        settled.setUnreportedCalls(1);
        settled.setCostBoundUsd(new BigDecimal("0.05"));
        var unbounded = event(
                workspace, blind, source, UsageSourceType.REVIEW_JOB, 0, 1, 0, 0, 0, null, UsagePricingState.UNPRICED);
        unbounded.setMeasurementVerification(MeasurementVerification.UNVERIFIABLE);
        ledger.saveAllAndFlush(List.of(measured, unmeasured, settled, unbounded));

        var usage = runtime.usage(workspace.getId(), review);

        assertThat(usage.priced()).as("a bound keeps the review's cost known").isTrue();
        assertThat(usage.includesUpperBound()).isTrue();
        assertThat(usage.costUsd()).isEqualByComparingTo("0.40");
        assertThat(usage.attempts())
                .containsExactly(
                        new ReviewUsageAttempt(
                                source,
                                0,
                                2,
                                100,
                                50,
                                0,
                                0,
                                0,
                                new BigDecimal("0.350000"),
                                UsagePricingState.PRICED,
                                true),
                        new ReviewUsageAttempt(
                                source,
                                1,
                                1,
                                0,
                                0,
                                0,
                                0,
                                0,
                                new BigDecimal("0.050000"),
                                UsagePricingState.PRICED,
                                true));
        var spent = modelUsage.reviewSpend(workspace.getId(), review);
        assertThat(spent.priced()).isTrue();
        assertThat(spent.cost()).as("the scan budget counts the bounds").isEqualByComparingTo("0.40");
        var unknown = modelUsage.reviewSpend(workspace.getId(), blind);
        assertThat(unknown.priced())
                .as("a call with neither a price nor a bound stays unknown")
                .isFalse();
        assertThat(runtime.usage(workspace.getId(), blind).costUsd()).isNull();
    }

    @Test
    void shouldReturnNoMeasuredRowsForAnEmptySelectionOrMissingReview() {
        var workspace = workspace("bulk-usage-empty");

        assertThat(modelUsage.reviewUsage(workspace.getId(), Set.of())).isEmpty();
        assertThat(runtime.usageByReview(workspace.getId(), Set.of(UUID.randomUUID())))
                .isEmpty();
    }

    @Test
    void shouldChargeAnAttemptWithTheInputItsModelReadAnewAndNotItsCacheReads() {
        var workspace = workspace("charged-input");
        var review = UUID.randomUUID();
        review(workspace, review);
        var job = UUID.randomUUID();
        // A long practice session over one cached opening: most of its prompt is cache reads.
        var call = event(
                workspace,
                review,
                job,
                UsageSourceType.REVIEW_JOB,
                0,
                1,
                4_117,
                972,
                0,
                BigDecimal.ZERO,
                UsagePricingState.NO_CHARGE);
        call.setCacheReadTokens(233_792);
        call.setCacheWriteTokens(145_600);
        ledger.saveAndFlush(call);

        var counted = ledger.countReviewCalls(workspace.getId(), job, 0);

        assertThat(counted.getCalls()).isEqualTo(1);
        assertThat(counted.getOutputTokens()).isEqualTo(972);
        assertThat(counted.getInputTokens())
                .as("uncached input and cache writes, without the cache reads")
                .isEqualTo(4_117 + 145_600);
    }

    @Test
    void shouldCountACallOnceThatCommitsBetweenTheReadsOfTheClaimsAndOfTheLedger() {
        var workspace = workspace("usage-between-reads");
        var review = UUID.randomUUID();
        review(workspace, review);
        var job = composition(workspace, review);
        assertThat(runtime.usage(workspace.getId(), review).attempts())
                .as("a claim without a call is an attempt that cost nothing")
                .containsExactly(composed(job, 0, 0, 0, 0));

        var usage = usageWhen(workspace, review, () -> ledger.saveAndFlush(composerCall(workspace, review, job, 0)));

        assertThat(usage.attempts()).containsExactly(composed(job, 0, 1, 10, 5));
        assertThat(runtime.usage(workspace.getId(), review)).isEqualTo(usage);
    }

    @Test
    void shouldKeepAReplacedClaimWithoutCallsWhenTheNewClaimCallsBetweenTheReads() {
        var workspace = workspace("claim-between-reads");
        var review = UUID.randomUUID();
        review(workspace, review);
        var job = composition(workspace, review);

        var usage = usageWhen(workspace, review, () -> {
            // A run takes its next claim only after a requeue.
            jdbc.update(
                    "UPDATE agent_run SET state = 'QUEUED', leased_until = NULL"
                            + " WHERE id = (SELECT run_id FROM review_job WHERE id = ?)",
                    job);
            jdbc.update(
                    "UPDATE agent_run SET state = 'LEASED', lease_epoch = lease_epoch + 1,"
                            + " leased_until = now() + interval '10 minutes'"
                            + " WHERE id = (SELECT run_id FROM review_job WHERE id = ?)",
                    job);
            ledger.saveAndFlush(composerCall(workspace, review, job, 1));
        });

        assertThat(usage.attempts())
                .as("the claim that was current at the first read, and the measured one that replaced it")
                .containsExactly(composed(job, 0, 0, 0, 0), composed(job, 1, 1, 10, 5));
        assertThat(usage.calls()).isEqualTo(1);
        assertThat(usage.costUsd()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(runtime.usage(workspace.getId(), review).attempts())
                .as("the next read knows only the current claim")
                .containsExactly(composed(job, 1, 1, 10, 5));
    }

    @Test
    void shouldNotShowTheStartedCompositionOfAnotherWorkspace() {
        var workspace = workspace("claims-own");
        var other = workspace("claims-other");
        var review = UUID.randomUUID();
        review(other, review);
        var job = composition(other, review);

        assertThat(runtime.usageByReview(workspace.getId(), Set.of(review))).isEmpty();
        assertThat(runtime.usage(other.getId(), review).attempts()).containsExactly(composed(job, 0, 0, 0, 0));
    }

    @Test
    void shouldListTheQueueInTheOrderThatClaimsFollowAndCountAReviewOfASpentBudgetApart() {
        var workspace = workspace("queue-order");
        var other = workspace("queue-order-other");
        var first = Instant.ofEpochSecond(Instant.now().getEpochSecond() - 3600);
        var held = job(workspace, 1, "QUEUED", null, first);
        hold(held, AgentRunHold.BUDGET);
        var running = job(workspace, 2, "RUNNING", null, first.plusSeconds(60));
        var noRoom = job(workspace, 3, "QUEUED", null, first.plusSeconds(120));
        hold(noRoom, AgentRunHold.SANDBOX_ROOM);
        var requested = Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT created_at FROM agent_run WHERE id=(SELECT run_id FROM review_job WHERE id=?)",
                        Timestamp.class,
                        held))
                .toInstant();
        var started = Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT started_at FROM agent_run WHERE id=(SELECT run_id FROM review_job WHERE id=?)",
                        Timestamp.class,
                        running))
                .toInstant();
        // Ten jobs of one time, stored in reverse. The run IDs are random, so only the job says the order.
        var tied = IntStream.range(0, 10)
                .mapToObj(stored -> job(workspace, 13 - stored, "QUEUED", null, first.plusSeconds(180)))
                .toList()
                .reversed();
        var unreadable = job(workspace, 14, "QUEUED", null, first.minusSeconds(60));
        var foreign = job(other, 15, "QUEUED", null, first.minusSeconds(120));
        var readable = reviewsOf(Stream.concat(Stream.of(held, running, noRoom, foreign), tied.stream())
                .toList());
        var asOf = Instant.now();

        var queue = runtime.queue(workspace.getId(), asOf, 5, readable);

        assertThat(queue.head())
                .extracting(ReviewQueueJob::jobId, ReviewQueueJob::status, ReviewQueueJob::heldForBudget)
                .containsExactly(
                        tuple(held, ReviewJobStatus.QUEUED, true),
                        tuple(running, ReviewJobStatus.RUNNING, false),
                        tuple(noRoom, ReviewJobStatus.QUEUED, false),
                        tuple(tied.get(0), ReviewJobStatus.QUEUED, false),
                        tuple(tied.get(1), ReviewJobStatus.QUEUED, false));
        assertThat(queue.head()).extracting(ReviewQueueJob::since).startsWith(requested, started);
        assertThat(queue.oldestWaitingSince())
                .as("neither the held review nor one that the reader cannot open")
                .isEqualTo(first.plusSeconds(120));
        assertThat(List.of(queue.running(), queue.waiting(), queue.heldForBudget()))
                .as("running, waiting with the one that the reader cannot open, and held")
                .containsExactly(1L, 12L, 1L);
        assertThat(runtime.queue(workspace.getId(), asOf, 5, reviewsOf(List.of(unreadable)))
                        .head())
                .extracting(ReviewQueueJob::jobId)
                .containsExactly(unreadable);
    }

    @Test
    void shouldLeaveOutAJobThatEndsAndNotCallAClaimedOneHeldWhenTheyMoveBetweenTheReads() {
        var workspace = workspace("queue-between-reads");
        var since = Instant.parse("2026-10-20T08:00:00Z");
        var ends = job(workspace, 1, "QUEUED", null, since);
        var claimed = job(workspace, 2, "QUEUED", null, since.plusSeconds(1));
        hold(claimed, AgentRunHold.BUDGET);
        var readable = reviewsOf(List.of(ends, claimed));
        var writer = new TransactionTemplate(transactions);
        writer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        var runsBeforeTheWrite = mock(AgentRuns.class);
        when(runsBeforeTheWrite.queuedHeld(workspace.getId(), AgentRunHold.BUDGET))
                .thenReturn(new UUID[0]);
        when(runsBeforeTheWrite.earliestAvailable(eq(workspace.getId()), anyCollection(), eq(5)))
                .thenAnswer(call -> {
                    var read = agentRuns.earliestAvailable(workspace.getId(), call.<Collection<UUID>>getArgument(1), 5);
                    writer.executeWithoutResult(status -> {
                        jdbc.update(
                                "UPDATE agent_run SET state = 'ENDED', stop_reason = 'CANCELLED', ended_at = now()"
                                        + " WHERE id = (SELECT run_id FROM review_job WHERE id = ?)",
                                ends);
                        jdbc.update(
                                "UPDATE review_job SET status = 'CANCELLED', completed_at = now() WHERE id = ?", ends);
                        jdbc.update(
                                "UPDATE agent_run SET state = 'LEASED', lease_epoch = lease_epoch + 1, hold_reason = NULL,"
                                        + " started_at = now(), leased_until = now() + interval '10 minutes'"
                                        + " WHERE id = (SELECT run_id FROM review_job WHERE id = ?)",
                                claimed);
                        jdbc.update(
                                "UPDATE review_job SET status = 'RUNNING', attempt = 0, started_at = now() WHERE id = ?",
                                claimed);
                    });
                    return read;
                });
        var adapter = new ReviewRuntimeQueryAdapter(
                mock(ReviewJobRepository.class),
                repository,
                runsBeforeTheWrite,
                modelUsage,
                mock(ReviewTimingFactsQuery.class));

        assertThat(adapter.queue(workspace.getId(), since.plusSeconds(60), 5, readable)
                        .head())
                .extracting(ReviewQueueJob::jobId, ReviewQueueJob::status, ReviewQueueJob::heldForBudget)
                .containsExactly(tuple(claimed, ReviewJobStatus.RUNNING, false));
    }

    @Test
    void shouldReadALongQueueWithTheStatementsOfAShortOne() {
        var workspace = workspace("queue-reads");
        var start = Instant.parse("2026-10-20T08:00:00Z");
        var jobs = IntStream.rangeClosed(1, 12)
                .mapToObj(number -> job(workspace, number, "QUEUED", null, start.plusSeconds(number)))
                .toList();
        var one = reviewsOf(jobs.subList(0, 1));
        var all = reviewsOf(jobs);

        var shortQueue = reads.measure(() -> runtime.queue(workspace.getId(), start, 12, one));
        var longQueue = reads.measure(() -> runtime.queue(workspace.getId(), start, 12, all));

        assertThat(shortQueue.value().head()).hasSize(1);
        assertThat(longQueue.value().head()).hasSize(12);
        assertThat(longQueue.cost().statements()).isEqualTo(shortQueue.cost().statements());
    }

    @Test
    void shouldShowInTheHistoryEachRunThatWasOfferedInTheWindow() {
        var workspace = workspace("history-window");
        var since = Instant.parse("2026-10-20T08:00:00Z");
        var waits = job(workspace, 1, "QUEUED", null, since.plusSeconds(20));
        var runs = job(workspace, 2, "RUNNING", null, since.plusSeconds(30));
        // It was cancelled before the window started, while its next try still waited for an hour.
        var cancelled = job(workspace, 3, "CANCELLED", since.minusSeconds(3500), since.plusSeconds(10));
        var ended = job(workspace, 4, "COMPLETED", since.plusSeconds(60), since);
        job(workspace, 5, "COMPLETED", since.plusSeconds(60), since.minusSeconds(1));
        job(workspace, 6, "QUEUED", null, since.minusSeconds(1));
        job(workspace("history-window-other"), 7, "QUEUED", null, since.plusSeconds(40));

        assertThat(history.recent(workspace.getId(), since, 10))
                .extracting(RetainedAttempt::id, RetainedAttempt::attempt)
                .containsExactly(tuple(runs, 0), tuple(waits, 0), tuple(cancelled, 0), tuple(ended, 0));
        assertThat(history.recent(workspace.getId(), since, 2))
                .extracting(RetainedAttempt::id)
                .containsExactly(runs, waits);
    }

    /** A job of its own review, whose ID sorts by {@code number}, with the run that its status needs. */
    private UUID job(
            Workspace workspace, int number, String status, @Nullable Instant completedAt, Instant availableAt) {
        var job = new UUID((long) number << 32, ThreadLocalRandom.current().nextLong());
        var review = UUID.randomUUID();
        review(workspace, review);
        var run = RuntimeJobTestData.insertRun(
                JdbcClient.create(jdbc), workspace.getId(), review, status, 0, availableAt);
        jdbc.update("""
                INSERT INTO review_job(id, review_id, workspace_id, run_id, attempt, submitted_at, status, started_at,
                    completed_at, trace_id, input, config_snapshot)
                SELECT ?, r.id, r.workspace_id, a.id, a.lease_epoch - 1, now(), ?, a.started_at, ?, 'trace',
                    jsonb_build_object('itemId', r.item_id, 'assignments', '[]'::jsonb), '{}'
                  FROM agent_run a, review r WHERE a.id = ? AND r.id = ?
                """, job, status, completedAt == null ? null : Timestamp.from(completedAt), run, review);
        return job;
    }

    private void hold(UUID job, AgentRunHold reason) {
        jdbc.update(
                "UPDATE agent_run SET hold_reason = ? WHERE id = (SELECT run_id FROM review_job WHERE id = ?)",
                reason.name(),
                job);
    }

    private Set<UUID> reviewsOf(List<UUID> jobs) {
        return Set.copyOf(jdbc.queryForList(
                "SELECT review_id FROM review_job WHERE id = ANY(?)", UUID.class, (Object) jobs.toArray(UUID[]::new)));
    }

    /** The review's usage, read in one transaction, when {@code write} commits after the claims are read and before the ledger. */
    private ReviewUsageSnapshot usageWhen(Workspace workspace, UUID review, Runnable write) {
        var writer = new TransactionTemplate(transactions);
        writer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        // The write follows the read of the claims, so an adapter that reads the ledger first misses it.
        var claimsBeforeTheWrite = mock(AgentRuns.class);
        when(claimsBeforeTheWrite.facts(eq(workspace.getId()), anyCollection())).thenAnswer(call -> {
            var claims = agentRuns.facts(workspace.getId(), call.<Collection<UUID>>getArgument(1));
            writer.executeWithoutResult(status -> write.run());
            return claims;
        });
        var adapter = new ReviewRuntimeQueryAdapter(
                mock(ReviewJobRepository.class),
                repository,
                claimsBeforeTheWrite,
                modelUsage,
                mock(ReviewTimingFactsQuery.class));
        var reader = new TransactionTemplate(transactions);
        reader.setReadOnly(true);
        return Objects.requireNonNull(reader.execute(status -> adapter.usage(workspace.getId(), review)));
    }

    /** A job whose composition run is at its first claim. */
    private UUID composition(Workspace workspace, UUID review) {
        var job = UUID.randomUUID();
        jdbc.update("""
                WITH run AS (
                  INSERT INTO agent_run(id, workspace_id, kind, band, concurrency_key, state, attempt, lease_epoch,
                      leased_until, available_at, created_at, started_at)
                  VALUES (gen_random_uuid(), ?, 'REVIEW_COMPOSE', 'BATCH', ?, 'LEASED', 0, 1,
                      now() + interval '10 minutes', now(), now(), now())
                  RETURNING id)
                INSERT INTO review_job(id, review_id, workspace_id, run_id, attempt, submitted_at, status, started_at, trace_id,
                    input, config_snapshot)
                SELECT ?, ?, ?, run.id, 0, now(), 'RUNNING', now(), 'trace', '{}', '{}' FROM run
                """, workspace.getId(), "review:" + review, job, review, workspace.getId());
        return job;
    }

    private static LlmUsageEvent composerCall(Workspace workspace, UUID review, UUID job, int attempt) {
        return event(
                workspace,
                review,
                job,
                UsageSourceType.REVIEW_JOB,
                attempt,
                1,
                10,
                5,
                0,
                BigDecimal.ZERO,
                UsagePricingState.NO_CHARGE);
    }

    private static ReviewUsageAttempt composed(UUID job, int attempt, long calls, long input, long output) {
        return new ReviewUsageAttempt(
                job,
                attempt,
                calls,
                input,
                output,
                0,
                0,
                0,
                new BigDecimal("0.000000"),
                UsagePricingState.NO_CHARGE,
                false);
    }

    private void review(Workspace workspace, UUID id) {
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES (?,'scm.pull_request',?,now()) RETURNING id",
                Long.class,
                workspace.getId(),
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE)));
        jdbc.update(
                "INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,created_at,admitted_at,completed_at,"
                        + "version_kind,audience) VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'ITEM','bulk-version','REQUEST','COMPLETE',now(),now(),now(),now(),"
                        + "'ITEM_REVISION','PERSONAL')",
                id,
                workspace.getId(),
                item,
                item,
                workspace.getId());
    }

    private Workspace workspace(String slug) {
        return createWorkspace(slug, "Bulk usage", slug + "-org", AccountType.ORG, persistUser(slug + "-owner"));
    }

    private static LlmUsageEvent event(
            Workspace workspace,
            @Nullable UUID review,
            UUID source,
            UsageSourceType type,
            int attempt,
            int calls,
            long input,
            long output,
            long reasoning,
            @Nullable BigDecimal cost,
            UsagePricingState pricing) {
        var event = new LlmUsageEvent();
        event.setId(UUID.randomUUID());
        event.setWorkspaceId(workspace.getId());
        event.setJobType(type == UsageSourceType.CONVERSATION_TURN ? "CONVERSATION_CHAT" : "PRACTICE_REVIEW");
        event.setSourceType(type);
        event.setSourceId(source);
        event.setSourceAttempt(attempt);
        event.setReviewId(review);
        event.setInputTokens(input);
        event.setOutputTokens(output);
        event.setReasoningTokens(reasoning);
        event.setTotalCalls(calls);
        event.setCostUsd(cost);
        event.setPricingState(pricing);
        event.setOccurredAt(Instant.parse("2026-10-20T00:00:00Z"));
        event.setStartedAt(event.getOccurredAt());
        return event;
    }
}
