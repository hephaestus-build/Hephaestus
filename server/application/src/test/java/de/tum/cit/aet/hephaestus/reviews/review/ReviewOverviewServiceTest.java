package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewFeedbackCounts.BucketState;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewFeedbackCounts.StateCount;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOverviewRepository.CellReviews;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOverviewRepository.OutcomeCount;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
    private List<StateCount> states = List.of();
    private List<BucketState> feedbackBuckets = List.of();
    private final ReviewOverviewService service =
            new ReviewOverviewService(repository, practices, feedbackCounts, Clock.fixed(END, ZoneOffset.UTC));

    @BeforeEach
    void readFeedback() {
        when(feedbackCounts.overview(anyLong(), any(), any(), any()))
                .thenAnswer(call -> new ReviewFeedbackCounts.Overview(states, feedbackBuckets, Map.of(), Map.of()));
    }

    @Test
    void shouldCountOneFailureInTheBucketAndRange() {
        states = List.of(feedback(null, FeedbackState.DELIVERED, 5), feedback(null, FeedbackState.FAILED, 1));
        feedbackBuckets = List.of(new BucketState(1, "DELIVERED", 5), new BucketState(1, "FAILED", 1));

        var overview = service.overview(WORKSPACE, false, new TimeRange(START, END), null);

        var feedback = overview.feedback();
        assertThat(feedback).isNotNull();
        assertThat(feedback.delivered()).isEqualTo(5);
        assertThat(feedback.failed()).isOne();
        assertThat(overview.buckets().getFirst().feedback()).isEqualTo(6);
        assertThat(Objects.requireNonNull(overview.buckets().getFirst().breakdown())
                        .feedback())
                .containsEntry("FAILED", 1);
    }

    @Test
    void shouldIncludeTheSingleReviewInTheLastBucket() {
        states = List.of(feedback(null, FeedbackState.DELIVERED, 6));
        feedbackBuckets = List.of(new BucketState(1, "DELIVERED", 5), new BucketState(2, "DELIVERED", 1));

        var overview = service.overview(WORKSPACE, false, new TimeRange(START, END), null);

        assertThat(overview.feedback()).isNotNull();
        assertThat(overview.buckets().getFirst().feedback()).isEqualTo(5);
        assertThat(overview.buckets().getLast().feedback()).isOne();
    }

    @Test
    void shouldCountEachPieceOnceAcrossPractices() {
        cells(cell(PRACTICE, 1), cell(3L, 5));
        states = List.of(
                feedback(null, FeedbackState.DELIVERED, 6),
                feedback(PRACTICE, FeedbackState.DELIVERED, 1),
                feedback(3L, FeedbackState.DELIVERED, 5));
        feedbackBuckets = List.of(new BucketState(1, "DELIVERED", 6));

        var overview = service.overview(WORKSPACE, false, new TimeRange(START, END), null);

        var feedback = overview.feedback();
        assertThat(feedback).isNotNull();
        assertThat(feedback.delivered()).isEqualTo(6);
        assertThat(overview.buckets().getFirst().feedback()).isEqualTo(6);
    }

    @Test
    void shouldListPracticesByReadableReviewsAndBreakTiesByName() {
        cells(cell(10L, 6), cell(11L, 9), cell(12L, 6), cell(13L, 2), cell(14L, 4));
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

        var overview = service.overview(WORKSPACE, false, new TimeRange(START, END), null);

        assertThat(overview.practices())
                .extracting(ReviewPracticeCountsDTO::practiceSlug)
                .containsExactly("tests-first", "naming", "small-commits", "regression-tests", "describe-the-change");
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

    private void cells(CellReviews... rows) {
        when(repository.cellReviews(anyLong(), any(), any())).thenReturn(List.of(rows));
    }

    private void outcomes(OutcomeCount... rows) {
        when(repository.outcomes(anyLong(), any(), any())).thenReturn(List.of(rows));
    }

    private static CellReviews cell(long practice, int reviews) {
        var row = projection(CellReviews.class);
        when(row.getPracticeId()).thenReturn(practice);
        when(row.getReviews()).thenReturn(reviews);
        return row;
    }

    private static OutcomeCount outcome(@Nullable Long practice, ResultOutcome outcome, int reviews) {
        var row = projection(OutcomeCount.class);
        when(row.getPracticeId()).thenReturn(practice);
        when(row.getOutcome()).thenReturn(outcome);
        when(row.getCount()).thenReturn(reviews);
        return row;
    }

    private static StateCount feedback(@Nullable Long practice, FeedbackState state, int pieces) {
        return new StateCount(practice, state.name(), pieces);
    }

    private static <T> T projection(Class<T> type) {
        return mock(type, withSettings().strictness(Strictness.LENIENT));
    }
}
