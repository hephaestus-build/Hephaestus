package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOverviewRepository.BucketCount;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOverviewRepository.CellReviews;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOverviewRepository.FeedbackCount;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOverviewRepository.OutcomeCount;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOverviewRepository.StatusCount;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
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
    private final TeamContentReader teamContent = mock(TeamContentReader.class);
    private final ReviewPracticeQueries practices = mock(ReviewPracticeQueries.class);
    private final ReviewOverviewService service =
            new ReviewOverviewService(repository, practices, Clock.fixed(END, ZoneOffset.UTC), teamContent);

    @BeforeEach
    void setUp() {
        when(teamContent.read(WORKSPACE)).thenReturn(TeamContent.NONE);
    }

    @Test
    void shouldShowBothLiveCountsWhenTheWholeRangeHasFewerThanFiveReviews() {
        statuses(status(ReviewStatus.QUEUED, 1), status(ReviewStatus.RUNNING, 2), status(ReviewStatus.FAILED, 1));
        buckets(bucket(1, 4, 4, 0, 0));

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
        buckets(bucket(1, 9, 9, 0, 0));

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
        cells(cell("RESULTS", null, 6));
        outcomes(outcome(null, ResultOutcome.MET, 5), outcome(null, ResultOutcome.NOT_MET, 1));
        buckets(bucket(1, 6, 6, 6, 0));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        var results = overview.results();
        assertThat(results).isNotNull();
        assertThat(results.met()).isEqualTo(5);
        assertThat(results.notMet()).isNull();
        assertThat(overview.buckets().getFirst().results()).isNull();
    }

    @Test
    void shouldWithholdTheBucketFeedbackTotalWhenAStateIsWithheld() {
        cells(cell("FEEDBACK", null, 6));
        feedbackRows(feedback(null, FeedbackState.DELIVERED, 5), feedback(null, FeedbackState.FAILED, 1));
        buckets(bucket(1, 6, 6, 0, 6));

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
        buckets(bucket(1, 5, 5, 0, 0), bucket(2, 1, 1, 0, 0));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        var reviews = overview.reviews();
        assertThat(reviews).isNotNull();
        assertThat(reviews.complete()).isNull();
        assertThat(reviews.failed()).isNull();
        assertThat(overview.buckets().getFirst().reviews()).isEqualTo(5);
        assertThat(overview.buckets().getLast().reviews()).isNull();
    }

    @Test
    void shouldWithholdTheObservationTotalWhenItWouldShowTheNumberOfUnmarkedObservations() {
        cells(cell("RESULTS", null, 6));
        outcomes(outcome(null, ResultOutcome.MET, 6));
        var marked = marked(null, 5);
        when(marked.getUnmarkedReviews()).thenReturn(1);
        when(repository.incorrect(anyLong(), any(), any(), anyString(), anyString()))
                .thenReturn(List.of(marked));
        buckets(bucket(1, 6, 6, 6, 0));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        assertThat(overview.resultsMarkedIncorrect()).isEqualTo(5);
        assertThat(overview.results()).isNull();
        assertThat(overview.buckets().getFirst().results()).isNull();
    }

    @Test
    void shouldWithholdTheObservationTotalWhenFiveUnmarkedObservationsComeFromOneReview() {
        cells(cell("RESULTS", null, 6));
        var outcome = outcome(null, ResultOutcome.MET, 6);
        when(outcome.getCount()).thenReturn(10);
        outcomes(outcome);
        var marked = marked(null, 5);
        when(marked.getUnmarkedReviews()).thenReturn(1);
        when(repository.incorrect(anyLong(), any(), any(), anyString(), anyString()))
                .thenReturn(List.of(marked));
        var bucket = bucket(1, 6, 6, 10, 0);
        when(bucket.getResultReviews()).thenReturn(6);
        buckets(bucket);

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        assertThat(overview.resultsMarkedIncorrect()).isEqualTo(5);
        assertThat(overview.results()).isNull();
        assertThat(overview.buckets().getFirst().results()).isNull();
    }

    @Test
    void shouldWithholdTheRangeResultBreakdownWhenABucketIsWithheld() {
        cells(cell("RESULTS", null, 6));
        outcomes(outcome(null, ResultOutcome.MET, 6));
        buckets(bucket(1, 5, 5, 5, 0), bucket(2, 1, 1, 1, 0));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        assertThat(overview.results()).isNull();
        assertThat(overview.buckets().getFirst().results()).isEqualTo(5);
        assertThat(overview.buckets().getLast().results()).isNull();
    }

    @Test
    void shouldWithholdTheRangeFeedbackBreakdownWhenABucketIsWithheld() {
        cells(cell("FEEDBACK", null, 6));
        feedbackRows(feedback(null, FeedbackState.DELIVERED, 6));
        buckets(bucket(1, 5, 5, 0, 5), bucket(2, 1, 1, 0, 1));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        assertThat(overview.feedback()).isNull();
        assertThat(overview.buckets().getFirst().feedback()).isEqualTo(5);
        assertThat(overview.buckets().getLast().feedback()).isNull();
    }

    @Test
    void shouldWithholdTheRangeOutcomeAndBucketTotalWhenAPracticeOutcomeIsWithheld() {
        cells(cell("RESULTS", null, 6), cell("PRACTICE", PRACTICE, 1), cell("PRACTICE", 3L, 5));
        outcomes(
                outcome(null, ResultOutcome.MET, 6),
                outcome(PRACTICE, ResultOutcome.MET, 1),
                outcome(3L, ResultOutcome.MET, 5));
        buckets(bucket(1, 6, 6, 6, 0));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        var results = overview.results();
        assertThat(results).isNotNull();
        assertThat(results.met()).isNull();
        assertThat(overview.buckets().getFirst().results()).isNull();
    }

    @Test
    void shouldWithholdTheRangeFeedbackStateAndBucketTotalWhenAPracticeStateIsWithheld() {
        cells(cell("FEEDBACK", null, 6), cell("PRACTICE", PRACTICE, 1), cell("PRACTICE", 3L, 5));
        feedbackRows(
                feedback(null, FeedbackState.DELIVERED, 6),
                feedback(PRACTICE, FeedbackState.DELIVERED, 1),
                feedback(3L, FeedbackState.DELIVERED, 5));
        buckets(bucket(1, 6, 6, 0, 6));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        var feedback = overview.feedback();
        assertThat(feedback).isNotNull();
        assertThat(feedback.delivered()).isNull();
        assertThat(overview.buckets().getFirst().feedback()).isNull();
    }

    @Test
    void shouldWithholdTheRangeMarkedCountAndBucketTotalWhenAPracticeMarkedCountIsWithheld() {
        cells(cell("RESULTS", null, 6), cell("PRACTICE", PRACTICE, 1), cell("PRACTICE", 3L, 5));
        outcomes(
                outcome(null, ResultOutcome.MET, 6),
                outcome(PRACTICE, ResultOutcome.MET, 1),
                outcome(3L, ResultOutcome.MET, 5));
        var marked = List.of(marked(null, 6), marked(PRACTICE, 1), marked(3L, 5));
        when(repository.incorrect(anyLong(), any(), any(), anyString(), anyString()))
                .thenReturn(marked);
        buckets(bucket(1, 6, 6, 6, 0));

        var overview = service.overview(WORKSPACE, new TimeRange(START, END));

        assertThat(overview.resultsMarkedIncorrect()).isNull();
        assertThat(overview.buckets().getFirst().results()).isNull();
    }

    @Test
    void shouldListThePracticesBusiestFirstThenWithheldByNameWhateverOrderTheDatabaseReturns() {
        cells(
                cell("PRACTICE", 10L, 6),
                cell("PRACTICE", 11L, 9),
                cell("PRACTICE", 12L, 6),
                cell("PRACTICE", 13L, 2),
                cell("PRACTICE", 14L, 4));
        outcomes(
                outcome(10L, ResultOutcome.MET, 6),
                outcome(11L, ResultOutcome.MET, 9),
                outcome(12L, ResultOutcome.MET, 6),
                outcome(13L, ResultOutcome.MET, 2),
                outcome(14L, ResultOutcome.MET, 4));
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
                .allSatisfy(row -> assertThat(row.results()).isNull());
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
        when(repository.statuses(anyLong(), any(), any(), anyString())).thenReturn(List.of(rows));
    }

    private void buckets(BucketCount... rows) {
        when(repository.buckets(anyLong(), any(), any(), any(), anyString(), anyString()))
                .thenReturn(List.of(rows));
    }

    private void cells(CellReviews... rows) {
        when(repository.cellReviews(anyLong(), any(), any(), anyString(), anyString()))
                .thenReturn(List.of(rows));
    }

    private void outcomes(OutcomeCount... rows) {
        when(repository.outcomes(anyLong(), any(), any(), anyString(), anyString()))
                .thenReturn(List.of(rows));
    }

    private void feedbackRows(FeedbackCount... rows) {
        when(repository.feedback(anyLong(), any(), any(), anyString(), anyString()))
                .thenReturn(List.of(rows));
    }

    private static StatusCount status(ReviewStatus status, int count) {
        var row = mock(StatusCount.class);
        when(row.getStatus()).thenReturn(status);
        when(row.getCount()).thenReturn(count);
        return row;
    }

    private static CellReviews cell(String name, @Nullable Long practice, int reviews) {
        var row = projection(CellReviews.class);
        when(row.getCell()).thenReturn(name);
        when(row.getPracticeId()).thenReturn(practice);
        when(row.getReviews()).thenReturn(reviews);
        return row;
    }

    private static OutcomeCount outcome(@Nullable Long practice, ResultOutcome outcome, int reviews) {
        var row = projection(OutcomeCount.class);
        when(row.getPracticeId()).thenReturn(practice);
        when(row.getOutcome()).thenReturn(outcome);
        when(row.getCount()).thenReturn(reviews);
        when(row.getReviews()).thenReturn(reviews);
        return row;
    }

    private static FeedbackCount feedback(@Nullable Long practice, FeedbackState state, int reviews) {
        var row = projection(FeedbackCount.class);
        when(row.getPracticeId()).thenReturn(practice);
        when(row.getState()).thenReturn(state);
        when(row.getCount()).thenReturn(reviews);
        when(row.getReviews()).thenReturn(reviews);
        return row;
    }

    private static ReviewOverviewRepository.MarkedCount marked(@Nullable Long practice, int reviews) {
        var row = projection(ReviewOverviewRepository.MarkedCount.class);
        when(row.getPracticeId()).thenReturn(practice);
        when(row.getCount()).thenReturn(reviews);
        when(row.getReviews()).thenReturn(reviews);
        return row;
    }

    private static BucketCount bucket(int index, int reviews, int listed, int results, int feedback) {
        var row = projection(BucketCount.class);
        when(row.getBucket()).thenReturn(index);
        when(row.getCellReviews()).thenReturn(reviews);
        when(row.getReviews()).thenReturn(listed);
        when(row.getResults()).thenReturn(results);
        when(row.getResultReviews()).thenReturn(results);
        when(row.getFeedback()).thenReturn(feedback);
        when(row.getFeedbackReviews()).thenReturn(feedback);
        return row;
    }

    // Withheld figures may need only the review count from a projection.
    private static <T> T projection(Class<T> type) {
        return mock(type, withSettings().strictness(Strictness.LENIENT));
    }
}
