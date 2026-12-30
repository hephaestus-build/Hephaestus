package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunStatistics;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueueJob;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFact;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFacts;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingStage;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingSums;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class ReviewRuntimeQueryAdapterTest extends BaseUnitTest {
    private static final long WORKSPACE = 7;
    private static final Instant CREATED = Instant.parse("2026-10-20T00:00:00Z");
    private static final Instant FROM = CREATED.minusSeconds(60);
    private static final Instant TO = CREATED.plusSeconds(2000);
    private final ReviewTimingFactsQuery facts = mock(ReviewTimingFactsQuery.class);
    private final RunStatistics statistics = mock(RunStatistics.class);
    private final ReviewRuntimeQueryAdapter adapter = new ReviewRuntimeQueryAdapter(
            statistics,
            mock(ReviewJobRepository.class),
            mock(ReviewRuntimeRepository.class),
            mock(AgentRuns.class),
            mock(RunModelUsage.class),
            facts);

    @Test
    void shouldCountScheduledWaitsWithoutReportingThemAsStallsOrShowingHiddenWork() {
        var visible = UUID.randomUUID();
        var run = UUID.randomUUID();
        when(statistics.activeRuns(WORKSPACE))
                .thenReturn(List.of(
                        new RunStatistics.Active(run, visible, 1, true, CREATED, TO),
                        new RunStatistics.Active(UUID.randomUUID(), UUID.randomUUID(), 2, true, FROM, null)));
        var queue = adapter.queue(WORKSPACE, CREATED, 5, Set.of(visible));
        assertThat(queue.running()).isZero();
        assertThat(queue.waiting()).isEqualTo(2);
        assertThat(queue.oldestWaitingSince()).isNull();
        assertThat(queue.head())
                .singleElement()
                .satisfies(job -> assertThat(job.jobId()).isEqualTo(run));
    }

    @Test
    void shouldOrderTheHeadByTimeThenRunAndCountTheRunsThatTheReaderCannotOpen() {
        var readable = UUID.randomUUID();
        var hidden = UUID.randomUUID();
        // The sign bit is set, so a signed comparison would put this run first.
        var last = new UUID(0x8000_0000_0000_0000L, 1);
        var first = new UUID(1, 1);
        when(statistics.activeRuns(WORKSPACE))
                .thenReturn(List.of(
                        new RunStatistics.Active(last, readable, 1, true, CREATED, null),
                        new RunStatistics.Active(first, readable, 1, false, CREATED, null),
                        new RunStatistics.Active(new UUID(2, 1), readable, 1, true, CREATED.plusSeconds(1), null),
                        new RunStatistics.Active(new UUID(0, 1), hidden, 2, true, FROM, null)));
        when(statistics.finishedRuns(WORKSPACE, TO.minusSeconds(3600), TO)).thenReturn(3L);
        when(statistics.finishedRuns(WORKSPACE, TO.minusSeconds(86400), TO)).thenReturn(8L);

        var queue = adapter.queue(WORKSPACE, TO, 2, Set.of(readable));

        assertThat(queue.head())
                .extracting(ReviewQueueJob::jobId, ReviewQueueJob::status)
                .containsExactly(tuple(first, ReviewJobStatus.RUNNING), tuple(last, ReviewJobStatus.QUEUED));
        assertThat(queue.running()).isOne();
        assertThat(queue.waiting()).isEqualTo(3);
        assertThat(queue.oldestWaitingSince())
                .as("not one that the reader cannot open")
                .isEqualTo(CREATED);
        assertThat(queue.finishedLastHour()).isEqualTo(3);
        assertThat(queue.finishedLastDay()).isEqualTo(8);
    }

    @Test
    void shouldCountTheSumOfPaidAttemptsSeparatelyFromOverlappingElapsedTime() {
        var review = UUID.randomUUID();
        when(statistics.runTimes(WORKSPACE, List.of(review)))
                .thenReturn(List.of(new RunStatistics.Timing(
                        review, CREATED, CREATED.plusSeconds(5), CREATED.plusSeconds(20), null, 24500L)));
        var result = timing(
                List.of(finished(review)),
                new ReviewTimingFacts(2, Set.of(review), 2, Set.of(review), Set.of(), Set.of(), 0, 0));
        assertThat(result.stages())
                .containsEntry("QUEUE", new ReviewTimingStage(1, 1, 0, 5.0, 5.0))
                .containsEntry("MODEL", new ReviewTimingStage(1, 1, 0, 24.5, 24.5));
        assertThat(result.finished()).isEqualTo(new ReviewTimingSums(2, 5, 0, 0, 15, 2.0, 1));
    }

    @Test
    void shouldCutTheTotalAtThePublicCommentAndKeepTheMergeFacts() {
        var review = UUID.randomUUID();
        when(statistics.runTimes(WORKSPACE, List.of(review)))
                .thenReturn(List.of(new RunStatistics.Timing(
                        review, CREATED, CREATED.plusSeconds(5), CREATED.plusSeconds(20), null, null)));

        var result = timing(
                List.of(finished(review)),
                new ReviewTimingFacts(
                        2, Set.of(review), 2, Set.of(review), Set.of(review, UUID.randomUUID()), Set.of(review), 3, 1));

        assertThat(result.stages())
                .doesNotContainKeys("PREPARATION", "MODEL")
                .containsEntry("QUEUE", new ReviewTimingStage(1, 1, 0, 5.0, 5.0))
                .containsEntry("ASKED", new ReviewTimingStage(1, 1, 0, 2.0, 2.0))
                .containsEntry("FINISHED", new ReviewTimingStage(1, 1, 0, 24.0, 24.0))
                .containsEntry("TOTAL", new ReviewTimingStage(1, 1, 0, 19.0, 19.0))
                .containsEntry("POSTED", new ReviewTimingStage(1, 1, 0, 2.0, 2.0))
                .containsEntry("READ", new ReviewTimingStage(1, 1, 0, 4.0, 4.0));
        assertThat(result.total()).isEqualTo(new ReviewTimingSums(2, 5, 0, 0, 10, 2.0, 1));
        assertThat(result.finished()).isEqualTo(new ReviewTimingSums(2, 5, 0, 0, 15, 2.0, 1));
        assertThat(result.finishedAfterMerge()).isEqualTo(2);
        assertThat(result.finishedAfterMergeStartedByMerge()).isOne();
        assertThat(result.smallestMergeRemainder()).isOne();
        assertThat(result.feedbackWithheldAsMerged()).isEqualTo(3);
    }

    @Test
    void shouldCountALongWaitOfARunThatHasNotStarted() {
        var review = UUID.randomUUID();
        var timeline = new ReviewTimingFact(
                review, ReviewOrigin.REQUEST, CREATED, null, null, null, null, null, null, false, false);
        when(statistics.runTimes(WORKSPACE, List.of(review)))
                .thenReturn(List.of(new RunStatistics.Timing(review, CREATED, null, null, CREATED, null)));

        var result =
                timing(List.of(timeline), new ReviewTimingFacts(0, Set.of(), 0, Set.of(), Set.of(), Set.of(), 0, 0));

        assertThat(result.waitingLong()).isOne();
        assertThat(result.stages()).doesNotContainKeys("QUEUE", "PREPARATION", "MODEL", "RUN_UNSPLIT");
    }

    @Test
    void shouldCountTheSmallRemainderBetweenSharePartsWithFiveOrMoreReviews() {
        var reviews = IntStream.range(0, 6).mapToObj(i -> UUID.randomUUID()).toList();
        var cohort = Set.copyOf(reviews);
        var times = IntStream.range(0, reviews.size())
                .mapToObj(i -> new RunStatistics.Timing(
                        reviews.get(i),
                        i == 0 ? CREATED.plusSeconds(5) : CREATED,
                        CREATED.plusSeconds(5),
                        CREATED.plusSeconds(20),
                        null,
                        null))
                .toList();
        when(statistics.runTimes(WORKSPACE, reviews)).thenReturn(times);

        var result = timing(
                reviews.stream().map(ReviewRuntimeQueryAdapterTest::finished).toList(),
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

        var result = timing(timelines, new ReviewTimingFacts(0, Set.of(), 0, Set.of(), Set.of(), Set.of(), 0, 0));

        assertThat(result.stages())
                .containsEntry("ASKED", new ReviewTimingStage(6, 6, 0, 0.0, 0.0))
                .containsEntry("POSTED", new ReviewTimingStage(5, 5, 0, 2.0, 2.0));
    }

    private ReviewTimingSnapshot timing(List<ReviewTimingFact> timelines, ReviewTimingFacts aggregate) {
        var ids = timelines.stream().map(ReviewTimingFact::reviewId).toList();
        when(facts.window(WORKSPACE, FROM, TO)).thenReturn(timelines);
        when(facts.facts(WORKSPACE, ids, FROM, TO)).thenReturn(aggregate);
        return adapter.timing(WORKSPACE, FROM, TO, CREATED.plusSeconds(600));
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
