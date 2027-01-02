package de.tum.cit.aet.hephaestus.reviews.history;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.platform.runtime.time.TimeRange;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Outcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewFeedbackCounts.StateCount;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewOverviewRepository.BucketCount;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewOverviewRepository.OutcomeCount;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewOverviewRepository.StatusCount;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewPracticeCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.quality.Strictness;

class ReviewOverviewServiceTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final String PRACTICE = "tests";
    private static final Instant START = Instant.parse("2026-03-10T00:00:00Z");
    private static final Instant END = Instant.parse("2026-03-12T00:00:00Z");

    private final ReviewOverviewRepository repository = mock(ReviewOverviewRepository.class);
    private final LearningEntries practices = mock(LearningEntries.class);
    private final ReviewFeedbackCounts feedbackCounts = mock(ReviewFeedbackCounts.class);
    private final List<ReviewFeedbackCounts.BucketReview> feedbackBuckets = new ArrayList<>();
    private Map<String, Integer> reviewsByPractice = Map.of();
    private final List<StateCount> states = new ArrayList<>();
    private final ReviewOverviewService service =
            new ReviewOverviewService(repository, feedbackCounts, practices, Clock.fixed(END, ZoneOffset.UTC));

    @BeforeEach
    void feedbackOverview() {
        when(feedbackCounts.overview(anyLong(), any(), any(), any()))
                .thenAnswer(call -> new ReviewFeedbackCounts.Overview(states, reviewsByPractice, feedbackBuckets));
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
        outcomes(outcome(null, Outcome.MET, 5), outcome(null, Outcome.NOT_MET, 1));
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
    void shouldWithholdTheCheckTotalWhenItWouldShowTheNumberOfUndisputedChecks() {
        checkReviews(6);
        outcomes(outcome(null, Outcome.MET, 6));
        var disputed = disputed(null, 5);
        when(disputed.getUndisputedReviews()).thenReturn(1);
        when(repository.disputed(anyLong(), any(), any())).thenReturn(List.of(disputed));
        buckets(bucket(1, 6, 6, 0));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        assertThat(overview.disputedAnswers()).isEqualTo(5);
        assertThat(overview.checks()).isNull();
        assertThat(overview.buckets().getFirst().checks()).isNull();
    }

    @Test
    void shouldWithholdTheCheckTotalWhenFiveUndisputedChecksComeFromOneReview() {
        checkReviews(6);
        var outcome = outcome(null, Outcome.MET, 6);
        when(outcome.getCount()).thenReturn(10);
        outcomes(outcome);
        var disputed = disputed(null, 5);
        when(disputed.getUndisputedReviews()).thenReturn(1);
        when(repository.disputed(anyLong(), any(), any())).thenReturn(List.of(disputed));
        var bucket = bucket(1, 6, 10, 0);
        when(bucket.getCheckReviews()).thenReturn(6);
        buckets(bucket);

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        assertThat(overview.disputedAnswers()).isEqualTo(5);
        assertThat(overview.checks()).isNull();
        assertThat(overview.buckets().getFirst().checks()).isNull();
    }

    @Test
    void shouldWithholdTheRangeResultBreakdownWhenABucketIsWithheld() {
        checkReviews(6);
        outcomes(outcome(null, Outcome.MET, 6));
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
        reviewsByPractice = Map.of(PRACTICE, 1, "another-practice", 5);
        outcomes(
                outcome(null, Outcome.MET, 6),
                outcome(PRACTICE, Outcome.MET, 1),
                outcome("another-practice", Outcome.MET, 5));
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
                feedback("another-practice", FeedbackState.DELIVERED, 5));
        buckets(bucket(1, 6, 0, 6));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        var feedback = overview.feedback();
        assertThat(feedback).isNotNull();
        assertThat(feedback.delivered()).isNull();
        assertThat(overview.buckets().getFirst().feedback()).isNull();
    }

    @Test
    void shouldWithholdTheRangeDisputedCountAndBucketTotalWhenAPracticeDisputedCountIsWithheld() {
        checkReviews(6);
        reviewsByPractice = Map.of(PRACTICE, 1, "another-practice", 5);
        outcomes(
                outcome(null, Outcome.MET, 6),
                outcome(PRACTICE, Outcome.MET, 1),
                outcome("another-practice", Outcome.MET, 5));
        var disputed = List.of(disputed(null, 6), disputed(PRACTICE, 1), disputed("another-practice", 5));
        when(repository.disputed(anyLong(), any(), any())).thenReturn(disputed);
        buckets(bucket(1, 6, 6, 0));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        assertThat(overview.disputedAnswers()).isNull();
        assertThat(overview.buckets().getFirst().checks()).isNull();
    }

    @Test
    void shouldWithholdRangeResultsWhenFeedbackBringsOnlyThePracticeToFiveReviews() {
        checkReviews(4);
        reviewsByPractice = Map.of(PRACTICE, 5);
        when(practices.inUse(WORKSPACE)).thenReturn(List.of(practice(2L, PRACTICE, "Tests")));
        outcomes(outcome(null, Outcome.MET, 4), outcome(PRACTICE, Outcome.MET, 4));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        assertThat(overview.checks()).isNull();
        assertThat(overview.disputedAnswers()).isNull();
        var checks = overview.practices().getFirst().checks();
        assertThat(checks).isNotNull();
        assertThat(checks.met()).isNull();
        assertThat(checks.notMet()).isZero();
    }

    @Test
    void shouldListThePracticesBusiestFirstThenWithheldByNameWhateverOrderTheDatabaseReturns() {
        reviewsByPractice = Map.of(
                "naming", 6, "tests-first", 9, "small-commits", 6, "describe-the-change", 2, "regression-tests", 4);
        outcomes(
                outcome("naming", Outcome.MET, 6),
                outcome("tests-first", Outcome.MET, 9),
                outcome("small-commits", Outcome.MET, 6),
                outcome("describe-the-change", Outcome.MET, 2),
                outcome("regression-tests", Outcome.MET, 4));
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

    private static LearningEntries.Entry practice(long id, String key, String name) {
        return new LearningEntries.Entry(
                id, key, LearningType.PRACTICE, LearningState.ACTIVE, id, name, name, null, null, List.of(), List.of());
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

    private static OutcomeCount outcome(@Nullable String practice, Outcome outcome, int reviews) {
        var row = projection(OutcomeCount.class);
        when(row.getPracticeKey()).thenReturn(practice);
        when(row.getOutcome()).thenReturn(outcome);
        when(row.getCount()).thenReturn(reviews);
        when(row.getReviews()).thenReturn(reviews);
        return row;
    }

    private static StateCount feedback(@Nullable String practice, FeedbackState state, int reviews) {
        return new StateCount(practice, state.name(), reviews, reviews);
    }

    private static ReviewOverviewRepository.DisputedCount disputed(@Nullable String practice, int reviews) {
        var row = projection(ReviewOverviewRepository.DisputedCount.class);
        when(row.getPracticeKey()).thenReturn(practice);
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
