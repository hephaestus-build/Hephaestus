package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.platform.runtime.time.TimeRange;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewFeedbackCounts.StateCount;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewOverviewRepository.BucketCount;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewOverviewRepository.OutcomeCount;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewOverviewRepository.StatusCount;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewPracticeCountsDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.quality.Strictness;

class ReviewOverviewServiceTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final long PRACTICE = 2L;
    private static final Instant START = Instant.parse("2026-03-10T00:00:00Z");
    private static final Instant END = Instant.parse("2026-03-12T00:00:00Z");

    private final ReviewOverviewRepository repository = mock(ReviewOverviewRepository.class);
    private final ReviewPracticeQueries practices = mock(ReviewPracticeQueries.class);
    private final ReviewFeedbackCounts feedbackCounts = mock(ReviewFeedbackCounts.class);
    private final List<ReviewFeedbackCounts.BucketReview> feedbackBuckets = new ArrayList<>();
    private Map<Long, Integer> reviewsByPractice = Map.of();
    private final List<StateCount> states = new ArrayList<>();
    private final ReviewOverviewService service =
            new ReviewOverviewService(repository, feedbackCounts, practices, Clock.fixed(END, ZoneOffset.UTC));

    @BeforeEach
    void feedbackOverview() {
        when(feedbackCounts.overview(anyLong(), any(), any(), any()))
                .thenAnswer(call -> new ReviewFeedbackCounts.Overview(
                        states,
                        reviewsByPractice.entrySet().stream()
                                .flatMap(entry -> IntStream.range(0, entry.getValue())
                                        .mapToObj(i -> new ReviewFeedbackCounts.PracticeReview(
                                                entry.getKey(), null, new UUID(entry.getKey(), i))))
                                .toList(),
                        feedbackBuckets));
    }

    @Test
    void shouldShowBothLiveCountsWhenTheWholeRangeHasFewerThanFiveReviews() {
        statuses(status(ReviewStatus.QUEUED, 1), status(ReviewStatus.RUNNING, 2), status(ReviewStatus.FAILED, 1));
        buckets(bucket(1, 4, 0, 0));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        var reviews = overview.reviews();
        assertThat(reviews).isNotNull();
        assertThat(reviews.queued()).isOne();
        assertThat(reviews.running()).isEqualTo(2);
        assertThat(reviews.failed()).isNull();
        assertThat(overview.buckets().getFirst().reviews()).isNull();
    }

    @Test
    void shouldWithholdTheBucketReviewTotalWhenAStatusIsWithheld() {
        statuses(
                status(ReviewStatus.QUEUED, 1),
                status(ReviewStatus.RUNNING, 2),
                status(ReviewStatus.COMPLETE, 5),
                status(ReviewStatus.FAILED, 1));
        buckets(bucket(1, 9, 0, 0));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        assertThat(overview.buckets().getFirst().reviews()).isNull();
        var reviews = overview.reviews();
        assertThat(reviews).isNotNull();
        assertThat(reviews.queued()).isOne();
        assertThat(reviews.running()).isEqualTo(2);
        assertThat(reviews.complete()).isEqualTo(5);
        assertThat(reviews.failed()).isNull();
    }

    @Test
    void shouldWithholdTheBucketResultTotalWhenAnOutcomeIsWithheld() {
        checkReviews(6);
        outcomes(outcome(null, CheckOutcome.MET, 5), outcome(null, CheckOutcome.NOT_MET, 1));
        buckets(bucket(1, 6, 6, 0));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        var checks = overview.checks();
        assertThat(checks).isNotNull();
        assertThat(checks.met()).isEqualTo(5);
        assertThat(checks.notMet()).isNull();
        assertThat(overview.buckets().getFirst().checks()).isNull();
    }

    @Test
    void shouldWithholdTheBucketFeedbackTotalWhenAStateIsWithheld() {
        feedbackRows(new StateCount(null, null, 6, 6));
        feedbackRows(feedback(null, FeedbackState.DELIVERED, 5), feedback(null, FeedbackState.FAILED, 1));
        buckets(bucket(1, 6, 0, 6));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        var feedback = overview.feedback();
        assertThat(feedback).isNotNull();
        assertThat(feedback.delivered()).isEqualTo(5);
        assertThat(feedback.failed()).isNull();
        assertThat(overview.buckets().getFirst().feedback()).isNull();
    }

    @Test
    void shouldWithholdTheRangeReviewBreakdownWhenABucketIsWithheld() {
        statuses(status(ReviewStatus.COMPLETE, 6));
        buckets(bucket(1, 5, 0, 0), bucket(2, 1, 0, 0));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        var reviews = overview.reviews();
        assertThat(reviews).isNotNull();
        assertThat(reviews.complete()).isNull();
        assertThat(reviews.failed()).isNull();
        assertThat(overview.buckets().getFirst().reviews()).isEqualTo(5);
        assertThat(overview.buckets().getLast().reviews()).isNull();
    }

    @Test
    void shouldWithholdTheCheckTotalWhenItWouldShowTheNumberOfUnmarkedChecks() {
        checkReviews(6);
        outcomes(outcome(null, CheckOutcome.MET, 6));
        var marked = marked(null, 5);
        when(marked.getUnmarkedReviews()).thenReturn(1);
        when(repository.incorrect(anyLong(), any(), any())).thenReturn(List.of(marked));
        buckets(bucket(1, 6, 6, 0));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        assertThat(overview.resultsMarkedIncorrect()).isEqualTo(5);
        assertThat(overview.checks()).isNull();
        assertThat(overview.buckets().getFirst().checks()).isNull();
    }

    @Test
    void shouldWithholdTheCheckTotalWhenFiveUnmarkedChecksComeFromOneReview() {
        checkReviews(6);
        var outcome = outcome(null, CheckOutcome.MET, 6);
        when(outcome.getCount()).thenReturn(10);
        outcomes(outcome);
        var marked = marked(null, 5);
        when(marked.getUnmarkedReviews()).thenReturn(1);
        when(repository.incorrect(anyLong(), any(), any())).thenReturn(List.of(marked));
        var bucket = bucket(1, 6, 10, 0);
        when(bucket.getCheckReviews()).thenReturn(6);
        buckets(bucket);

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        assertThat(overview.resultsMarkedIncorrect()).isEqualTo(5);
        assertThat(overview.checks()).isNull();
        assertThat(overview.buckets().getFirst().checks()).isNull();
    }

    @Test
    void shouldWithholdTheRangeResultBreakdownWhenABucketIsWithheld() {
        checkReviews(6);
        outcomes(outcome(null, CheckOutcome.MET, 6));
        buckets(bucket(1, 5, 5, 0), bucket(2, 1, 1, 0));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        assertThat(overview.checks()).isNull();
        assertThat(overview.buckets().getFirst().checks()).isEqualTo(5);
        assertThat(overview.buckets().getLast().checks()).isNull();
    }

    @Test
    void shouldWithholdTheRangeFeedbackBreakdownWhenABucketIsWithheld() {
        feedbackRows(new StateCount(null, null, 6, 6));
        feedbackRows(feedback(null, FeedbackState.DELIVERED, 6));
        buckets(bucket(1, 5, 0, 5), bucket(2, 1, 0, 1));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        assertThat(overview.feedback()).isNull();
        assertThat(overview.buckets().getFirst().feedback()).isEqualTo(5);
        assertThat(overview.buckets().getLast().feedback()).isNull();
    }

    @Test
    void shouldWithholdTheRangeOutcomeAndBucketTotalWhenAPracticeOutcomeIsWithheld() {
        checkReviews(6);
        reviewsByPractice = Map.of(PRACTICE, 1, 3L, 5);
        outcomes(
                outcome(null, CheckOutcome.MET, 6),
                outcome(PRACTICE, CheckOutcome.MET, 1),
                outcome(3L, CheckOutcome.MET, 5));
        buckets(bucket(1, 6, 6, 0));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        var checks = overview.checks();
        assertThat(checks).isNotNull();
        assertThat(checks.met()).isNull();
        assertThat(overview.buckets().getFirst().checks()).isNull();
    }

    @Test
    void shouldWithholdTheRangeFeedbackStateAndBucketTotalWhenAPracticeStateIsWithheld() {
        feedbackRows(new StateCount(null, null, 6, 6));
        feedbackRows(
                feedback(null, FeedbackState.DELIVERED, 6),
                feedback(PRACTICE, FeedbackState.DELIVERED, 1),
                feedback(3L, FeedbackState.DELIVERED, 5));
        buckets(bucket(1, 6, 0, 6));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        var feedback = overview.feedback();
        assertThat(feedback).isNotNull();
        assertThat(feedback.delivered()).isNull();
        assertThat(overview.buckets().getFirst().feedback()).isNull();
    }

    @Test
    void shouldWithholdTheRangeMarkedCountAndBucketTotalWhenAPracticeMarkedCountIsWithheld() {
        checkReviews(6);
        reviewsByPractice = Map.of(PRACTICE, 1, 3L, 5);
        outcomes(
                outcome(null, CheckOutcome.MET, 6),
                outcome(PRACTICE, CheckOutcome.MET, 1),
                outcome(3L, CheckOutcome.MET, 5));
        var marked = List.of(marked(null, 6), marked(PRACTICE, 1), marked(3L, 5));
        when(repository.incorrect(anyLong(), any(), any())).thenReturn(marked);
        buckets(bucket(1, 6, 6, 0));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        assertThat(overview.resultsMarkedIncorrect()).isNull();
        assertThat(overview.buckets().getFirst().checks()).isNull();
    }

    @Test
    void shouldWithholdRangeResultsWhenFeedbackBringsOnlyThePracticeToFiveReviews() {
        checkReviews(4);
        reviewsByPractice = Map.of(PRACTICE, 5);
        when(practices.inUse(WORKSPACE)).thenReturn(List.of(practice(PRACTICE, "tests", "Tests")));
        outcomes(outcome(null, CheckOutcome.MET, 4), outcome(PRACTICE, CheckOutcome.MET, 4));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        assertThat(overview.checks()).isNull();
        assertThat(overview.resultsMarkedIncorrect()).isNull();
        var checks = overview.practices().getFirst().checks();
        assertThat(checks).isNotNull();
        assertThat(checks.met()).isNull();
        assertThat(checks.notMet()).isZero();
    }

    @Test
    void shouldListThePracticesBusiestFirstThenWithheldByNameWhateverOrderTheDatabaseReturns() {
        reviewsByPractice = Map.of(10L, 6, 11L, 9, 12L, 6, 13L, 2, 14L, 4);
        outcomes(
                outcome(10L, CheckOutcome.MET, 6),
                outcome(11L, CheckOutcome.MET, 9),
                outcome(12L, CheckOutcome.MET, 6),
                outcome(13L, CheckOutcome.MET, 2),
                outcome(14L, CheckOutcome.MET, 4));
        // The database returns them in no order: here neither busiest first nor by name.
        var listed = List.of(
                practice(14L, "regression-tests", "Regression tests"),
                practice(12L, "small-commits", "Small commits"),
                practice(13L, "describe-the-change", "Describe the change"),
                practice(10L, "naming", "naming"),
                practice(11L, "tests-first", "Tests first"));
        when(practices.inUse(WORKSPACE)).thenReturn(listed);

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        assertThat(overview.practices())
                .extracting(ReviewPracticeCountsDTO::practiceSlug)
                .containsExactly("tests-first", "naming", "small-commits", "describe-the-change", "regression-tests");
        assertThat(overview.practices().subList(3, 5))
                .allSatisfy(row -> assertThat(row.checks()).isNull());
    }

    private static PracticeFacts practice(long id, String slug, String name) {
        var facts = ReviewTestData.practice(WORKSPACE, id, slug);
        var current = facts.current();
        var version = new PracticeVersionFacts(
                WORKSPACE,
                current.id(),
                id,
                slug,
                current.number(),
                name,
                current.reviewDigest(),
                current.meaningKey(),
                current.definition());
        return new PracticeFacts(WORKSPACE, id, slug, facts.kind(), facts.position(), null, version, false, null);
    }

    private void statuses(StatusCount... rows) {
        when(repository.statuses(anyLong(), any(), any())).thenReturn(List.of(rows));
    }

    private void buckets(BucketCount... rows) {
        when(repository.buckets(anyLong(), any(), any(), any(), any(), any())).thenReturn(List.of(rows));
    }

    private void checkReviews(int reviews) {
        when(repository.checkReviews(WORKSPACE, START, END)).thenReturn(reviews);
    }

    private void outcomes(OutcomeCount... rows) {
        when(repository.outcomes(anyLong(), any(), any())).thenReturn(List.of(rows));
    }

    private void feedbackRows(StateCount... rows) {
        states.addAll(List.of(rows));
    }

    private static StatusCount status(ReviewStatus status, int count) {
        var row = mock(StatusCount.class);
        when(row.getStatus()).thenReturn(status);
        when(row.getCount()).thenReturn(count);
        return row;
    }

    private static OutcomeCount outcome(@Nullable Long practice, CheckOutcome outcome, int reviews) {
        var row = projection(OutcomeCount.class);
        when(row.getPracticeId()).thenReturn(practice);
        when(row.getOutcome()).thenReturn(outcome);
        when(row.getCount()).thenReturn(reviews);
        when(row.getReviews()).thenReturn(reviews);
        return row;
    }

    private static StateCount feedback(@Nullable Long practice, FeedbackState state, int reviews) {
        return new StateCount(practice == null ? null : practice.toString(), state.name(), reviews, reviews);
    }

    private static ReviewOverviewRepository.MarkedCount marked(@Nullable Long practice, int reviews) {
        var row = projection(ReviewOverviewRepository.MarkedCount.class);
        when(row.getPracticeId()).thenReturn(practice);
        when(row.getCount()).thenReturn(reviews);
        when(row.getReviews()).thenReturn(reviews);
        return row;
    }

    private BucketCount bucket(int index, int listed, int checks, int feedback) {
        var row = projection(BucketCount.class);
        when(row.getBucket()).thenReturn(index);
        when(row.getReviews()).thenReturn(listed);
        when(row.getChecks()).thenReturn(checks);
        when(row.getCheckReviews()).thenReturn(checks);
        when(row.getCellReviews()).thenReturn(listed);
        for (int i = 0; i < feedback; i++) {
            feedbackBuckets.add(new ReviewFeedbackCounts.BucketReview(index, new UUID(index, i), 1));
        }
        when(row.getFeedbackReviews()).thenReturn(feedback);
        return row;
    }

    // Withheld figures may need only the review count from a projection.
    private static <T> T projection(Class<T> type) {
        return mock(type, withSettings().strictness(Strictness.LENIENT));
    }
}
