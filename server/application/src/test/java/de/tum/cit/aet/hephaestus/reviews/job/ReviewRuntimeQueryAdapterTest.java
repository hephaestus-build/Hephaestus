package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFacts;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunState;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunStatistics;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFact;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFacts;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingStage;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingSums;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class ReviewRuntimeQueryAdapterTest extends BaseUnitTest {
    private static final long WORKSPACE = 7;
    private static final Instant CREATED = Instant.parse("2026-10-20T00:00:00Z");
    private static final Instant FROM = CREATED.minusSeconds(60);
    private static final Instant TO = CREATED.plusSeconds(2000);
    private final ReviewRuntimeRepository runtime = mock(ReviewRuntimeRepository.class);
    private final ReviewTimingFactsQuery facts = mock(ReviewTimingFactsQuery.class);
    private final AgentRuns runs = mock(AgentRuns.class);
    private final Map<UUID, AgentRunFacts> runFacts = new HashMap<>();
    private final RunStatistics statistics = mock(RunStatistics.class);
    private final ReviewRuntimeQueryAdapter adapter = new ReviewRuntimeQueryAdapter(
            statistics, mock(ReviewJobRepository.class), runtime, runs, mock(RunModelUsage.class), facts);

    @Test
    void shouldCountScheduledWaitsWithoutReportingThemAsStallsOrShowingHiddenWork() {
        var visible = UUID.randomUUID();
        var run = UUID.randomUUID();
        when(statistics.activeRuns(WORKSPACE))
                .thenReturn(List.of(
                        new RunStatistics.Active(run, visible, 1, true, CREATED, TO),
                        new RunStatistics.Active(UUID.randomUUID(), UUID.randomUUID(), 2, true, FROM, null)));
        when(runtime.queueCounts(eq(WORKSPACE), eq(CREATED), any()))
                .thenReturn(new ReviewRuntimeRepository.QueueCounts(2, 0, 0, 0, 0));
        var queue = adapter.queue(WORKSPACE, CREATED, 5, Set.of(visible));
        assertThat(queue.running()).isEqualTo(2);
        assertThat(queue.waiting()).isEqualTo(2);
        assertThat(queue.oldestWaitingSince()).isNull();
        assertThat(queue.head())
                .singleElement()
                .satisfies(job -> assertThat(job.jobId()).isEqualTo(run));
    }

    @Test
    void shouldCountTheSumOfPaidAttemptsSeparatelyFromOverlappingElapsedTime() {
        var review = UUID.randomUUID();
        when(statistics.runTimes(WORKSPACE, List.of(review)))
                .thenReturn(List.of(new RunStatistics.Timing(
                        review, CREATED, CREATED.plusSeconds(5), CREATED.plusSeconds(20), null, 24500L)));
        var result = timing(
                List.of(finished(review)),
                List.of(),
                new ReviewTimingFacts(2, Set.of(review), 2, Set.of(review), Set.of(), Set.of(), 0, 0));
        assertThat(result.stages())
                .containsEntry("QUEUE", new ReviewTimingStage(1, 1, 0, 5.0, 5.0))
                .containsEntry("MODEL", new ReviewTimingStage(1, 1, 0, 24.5, 24.5));
        assertThat(result.finished()).isEqualTo(new ReviewTimingSums(2, 5, 0, 0, 15, 2.0, 1));
    }

    @Test
    void shouldExcludeUnknownIntervalsWhenPublicCompletionPredatesTheRunningContinuation() {
        var review = UUID.randomUUID();
        var timeline = new ReviewTimingFact(
                review,
                ReviewOrigin.EVENT,
                CREATED,
                CREATED.minusSeconds(10),
                null,
                CREATED.plusSeconds(800),
                CREATED.plusSeconds(810),
                CREATED.plusSeconds(850),
                null,
                false,
                false);
        var current = job(
                review,
                ReviewJobStatus.RUNNING,
                1,
                CREATED.plusSeconds(900),
                CREATED.plusSeconds(902),
                CREATED.plusSeconds(904),
                null,
                null);

        var result = timing(
                List.of(timeline),
                List.of(current),
                new ReviewTimingFacts(10, Set.of(review), 0, Set.of(), Set.of(), Set.of(), 0, 0));

        assertThat(result.stages()).doesNotContainKeys("QUEUE", "PREPARATION", "MODEL", "RUN_UNSPLIT");
        assertThat(result.stages())
                .containsEntry("ASKED", new ReviewTimingStage(1, 1, 0, 10.0, 10.0))
                .containsEntry("TOTAL", new ReviewTimingStage(1, 1, 0, 820.0, 820.0))
                .containsEntry("POSTED", new ReviewTimingStage(1, 1, 0, 10.0, 10.0))
                .containsEntry("READ", new ReviewTimingStage(1, 1, 0, 50.0, 50.0));
        assertThat(result.total()).isNull();
    }

    @Test
    void shouldKeepFinishedElapsedFactsWithoutInventingACompleteRetryBreakdown() {
        var review = UUID.randomUUID();
        var timeline = new ReviewTimingFact(
                review,
                ReviewOrigin.EVENT,
                CREATED,
                CREATED.minusSeconds(10),
                CREATED.plusSeconds(940),
                CREATED.plusSeconds(800),
                CREATED.plusSeconds(810),
                CREATED.plusSeconds(850),
                null,
                true,
                false);
        var current = job(
                review,
                ReviewJobStatus.COMPLETED,
                1,
                CREATED.plusSeconds(900),
                CREATED.plusSeconds(902),
                CREATED.plusSeconds(904),
                CREATED.plusSeconds(930),
                null);

        var result = timing(
                List.of(timeline),
                List.of(current),
                new ReviewTimingFacts(
                        10,
                        Set.of(review),
                        10,
                        Set.of(review),
                        Set.of(review, UUID.randomUUID()),
                        Set.of(review),
                        3,
                        1));

        assertThat(result.stages()).doesNotContainKeys("QUEUE", "PREPARATION", "MODEL", "RUN_UNSPLIT");
        assertThat(result.stages())
                .containsEntry("FINISHED", new ReviewTimingStage(1, 1, 0, 950.0, 950.0))
                .containsEntry("TOTAL", new ReviewTimingStage(1, 1, 0, 820.0, 820.0))
                .containsEntry("POSTED", new ReviewTimingStage(1, 1, 0, 10.0, 10.0))
                .containsEntry("READ", new ReviewTimingStage(1, 1, 0, 50.0, 50.0));
        assertThat(result.total()).isNull();
        assertThat(result.finished()).isNull();
        assertThat(result.finishedAfterMerge()).isEqualTo(2);
        assertThat(result.finishedAfterMergeStartedByMerge()).isOne();
        assertThat(result.smallestMergeRemainder()).isOne();
        assertThat(result.feedbackWithheldAsMerged()).isEqualTo(3);
    }

    @Test
    void shouldKeepMeasuredFirstAttemptStagesAndBothCompleteBreakdowns() {
        var review = UUID.randomUUID();
        var row = job(
                review,
                ReviewJobStatus.COMPLETED,
                0,
                CREATED,
                CREATED.plusSeconds(5),
                CREATED.plusSeconds(8),
                CREATED.plusSeconds(20),
                null);

        var result = timing(
                List.of(finished(review)),
                List.of(row),
                new ReviewTimingFacts(2, Set.of(review), 2, Set.of(review), Set.of(), Set.of(), 0, 0));

        assertThat(result.stages())
                .containsEntry("QUEUE", new ReviewTimingStage(1, 1, 0, 5.0, 5.0))
                .containsEntry("PREPARATION", new ReviewTimingStage(1, 1, 0, 3.0, 3.0))
                .containsEntry("MODEL", new ReviewTimingStage(1, 1, 0, 12.0, 12.0))
                .containsEntry("FINISHED", new ReviewTimingStage(1, 1, 0, 24.0, 24.0));
        assertThat(result.total()).isEqualTo(new ReviewTimingSums(2, 5, 3, 7, 0, 2.0, 1));
        assertThat(result.finished()).isEqualTo(new ReviewTimingSums(2, 5, 3, 12, 0, 2.0, 1));
    }

    @Test
    void shouldKeepFirstAttemptRuntimeUnsplitWhenExecutionStartWasNotRecorded() {
        var review = UUID.randomUUID();
        var row = job(
                review,
                ReviewJobStatus.COMPLETED,
                0,
                CREATED,
                CREATED.plusSeconds(5),
                null,
                CREATED.plusSeconds(20),
                null);

        var result = timing(
                List.of(finished(review)),
                List.of(row),
                new ReviewTimingFacts(2, Set.of(review), 2, Set.of(review), Set.of(), Set.of(), 0, 0));

        assertThat(result.stages()).containsEntry("RUN_UNSPLIT", new ReviewTimingStage(1, 1, 0, 15.0, 15.0));
        assertThat(result.stages()).doesNotContainKeys("PREPARATION", "MODEL");
        assertThat(result.total()).isEqualTo(new ReviewTimingSums(2, 5, 0, 0, 10, 2.0, 1));
        assertThat(result.finished()).isEqualTo(new ReviewTimingSums(2, 5, 0, 0, 15, 2.0, 1));
    }

    @Test
    void shouldCountTheSmallRemainderBetweenSharePartsWithFiveOrMoreReviews() {
        var reviews = IntStream.range(0, 6).mapToObj(i -> UUID.randomUUID()).toList();
        var cohort = Set.copyOf(reviews);
        var jobs = IntStream.range(0, reviews.size())
                .mapToObj(i -> job(
                        reviews.get(i),
                        ReviewJobStatus.COMPLETED,
                        0,
                        i == 0 ? CREATED.plusSeconds(5) : CREATED,
                        CREATED.plusSeconds(5),
                        CREATED.plusSeconds(8),
                        CREATED.plusSeconds(20),
                        null))
                .toList();

        var result = timing(
                reviews.stream().map(ReviewRuntimeQueryAdapterTest::finished).toList(),
                jobs,
                new ReviewTimingFacts(12, cohort, 12, cohort, Set.of(), Set.of(), 0, 0));

        var total = result.total();
        var finished = result.finished();
        assertThat(total).isNotNull();
        assertThat(finished).isNotNull();
        assertThat(total.fewestReviews()).isOne();
        assertThat(finished.fewestReviews()).isOne();
    }

    @Test
    void shouldIgnoreTheCountDifferenceBetweenStagesWhenTheCohortsAreDisjoint() {
        var asked = IntStream.range(0, 6)
                .mapToObj(i -> new ReviewTimingFact(
                        UUID.randomUUID(),
                        ReviewOrigin.REQUEST,
                        CREATED,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        false,
                        false))
                .toList();
        var posted = IntStream.range(0, 5)
                .mapToObj(i -> new ReviewTimingFact(
                        UUID.randomUUID(),
                        ReviewOrigin.EVENT,
                        CREATED,
                        null,
                        null,
                        CREATED,
                        CREATED.plusSeconds(2),
                        null,
                        null,
                        false,
                        false))
                .toList();
        var timelines = Stream.concat(asked.stream(), posted.stream()).toList();

        var result =
                timing(timelines, List.of(), new ReviewTimingFacts(0, Set.of(), 0, Set.of(), Set.of(), Set.of(), 0, 0));

        assertThat(result.stages())
                .containsEntry("ASKED", new ReviewTimingStage(6, 6, 0, 0.0, 0.0))
                .containsEntry("POSTED", new ReviewTimingStage(5, 5, 0, 2.0, 2.0));
    }

    @Test
    void shouldKeepCurrentLongWaitCountsForQueuedRetriesWithoutTimingTheirUnknownPast() {
        var review = UUID.randomUUID();
        var timeline = new ReviewTimingFact(
                review, ReviewOrigin.REQUEST, CREATED, null, null, null, null, null, null, false, false);
        var waiting = job(review, ReviewJobStatus.QUEUED, 1, CREATED, null, null, null, null);
        var budgetHeld = job(review, ReviewJobStatus.QUEUED, 1, CREATED, null, null, null, AgentRunHold.BUDGET);

        var result = timing(
                List.of(timeline),
                List.of(waiting, budgetHeld),
                new ReviewTimingFacts(0, Set.of(), 0, Set.of(), Set.of(), Set.of(), 0, 0));

        assertThat(result.waitingLong()).isOne();
        assertThat(result.stages()).doesNotContainKeys("QUEUE", "PREPARATION", "MODEL", "RUN_UNSPLIT");
    }

    @Test
    void shouldKeepUnaffectedPopulationsCompleteWhenAnotherReviewIsStillContinuing() {
        var complete = UUID.randomUUID();
        var continuing = UUID.randomUUID();
        var incomplete = new ReviewTimingFact(
                continuing, ReviewOrigin.REQUEST, CREATED, null, null, null, null, null, null, false, false);
        var first = job(
                complete,
                ReviewJobStatus.COMPLETED,
                0,
                CREATED,
                CREATED.plusSeconds(5),
                CREATED.plusSeconds(8),
                CREATED.plusSeconds(20),
                null);
        var retry = job(
                continuing,
                ReviewJobStatus.RUNNING,
                1,
                CREATED.plusSeconds(900),
                CREATED.plusSeconds(902),
                CREATED.plusSeconds(904),
                null,
                null);

        var result = timing(
                List.of(finished(complete), incomplete),
                List.of(first, retry),
                new ReviewTimingFacts(2, Set.of(complete), 2, Set.of(complete), Set.of(), Set.of(), 0, 0));

        assertThat(result.stages())
                .containsEntry("QUEUE", new ReviewTimingStage(1, 1, 0, 5.0, 5.0))
                .containsEntry("MODEL", new ReviewTimingStage(1, 1, 0, 12.0, 12.0));
        assertThat(result.total()).isEqualTo(new ReviewTimingSums(2, 5, 3, 7, 0, 2.0, 1));
        assertThat(result.finished()).isEqualTo(new ReviewTimingSums(2, 5, 3, 12, 0, 2.0, 1));
    }

    private ReviewTimingSnapshot timing(
            List<ReviewTimingFact> timelines,
            List<ReviewRuntimeRepository.TimingJob> rows,
            ReviewTimingFacts aggregate) {
        var ids = timelines.stream().map(ReviewTimingFact::reviewId).toList();
        when(facts.window(WORKSPACE, FROM, TO)).thenReturn(timelines);
        when(runtime.timingJobs(WORKSPACE, ids)).thenReturn(rows);
        when(runs.facts(eq(WORKSPACE), anyCollection())).thenReturn(runFacts);
        when(facts.facts(WORKSPACE, ids, FROM, TO)).thenReturn(aggregate);
        return adapter.timing(WORKSPACE, FROM, TO, CREATED.plusSeconds(600));
    }

    /** A job whose run shows {@code attempt}, was offered to a claim at {@code availableAt} and waits for {@code hold}. */
    private ReviewRuntimeRepository.TimingJob job(
            UUID review,
            ReviewJobStatus status,
            int attempt,
            Instant availableAt,
            @Nullable Instant startedAt,
            @Nullable Instant executionStartedAt,
            @Nullable Instant completedAt,
            @Nullable AgentRunHold hold) {
        var run = UUID.randomUUID();
        var state = switch (status) {
            case QUEUED -> AgentRunState.QUEUED;
            case RUNNING -> AgentRunState.LEASED;
            default -> AgentRunState.ENDED;
        };
        runFacts.put(
                run,
                new AgentRunFacts(
                        run,
                        AgentRunKind.REVIEW,
                        AgentRunBand.BATCH,
                        "review:" + review,
                        state,
                        state == AgentRunState.QUEUED ? attempt : ReviewRunKind.epoch(attempt),
                        0,
                        availableAt,
                        hold,
                        null,
                        availableAt,
                        startedAt));
        return new ReviewRuntimeRepository.TimingJob(
                UUID.randomUUID(), review, run, status, startedAt, executionStartedAt, completedAt);
    }

    private static ReviewTimingFact finished(UUID review) {
        return new ReviewTimingFact(
                review,
                ReviewOrigin.EVENT,
                CREATED,
                CREATED.minusSeconds(2),
                CREATED.plusSeconds(22),
                CREATED.plusSeconds(15),
                CREATED.plusSeconds(17),
                CREATED.plusSeconds(19),
                null,
                true,
                false);
    }
}
