package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckSourceAuthorization;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * How many reads the recorded states of a developer's reviews cost, and that counts are never partly read.
 */
class ReviewAssignmentQueryServiceRecordedTest extends BaseUnitTest {
    private static final long WORKSPACE = 1;
    private static final long ITEM = 7;
    private static final long DEVELOPER = 5;
    private static final UUID REVIEW = UUID.fromString("20000000-0000-4000-8000-000000000001");

    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final ReviewItemRepository items = mock(ReviewItemRepository.class);
    private final CheckSourceAuthorization sourceAccess = mock(CheckSourceAuthorization.class);
    private final AccountMembershipQuery memberships = mock(AccountMembershipQuery.class);
    private final TrialGate gate = mock(TrialGate.class);
    private final ReviewAssignmentQueryService service = new ReviewAssignmentQueryService(
            reviews,
            mock(ReviewPracticeRepository.class),
            items,
            mock(LearningEntries.class),
            mock(ProductItemQuery.class),
            gate,
            memberships,
            sourceAccess);

    private record Holder(long getPracticeId, long getAccountId) implements ReviewItemRepository.Holder {
        @Override
        public UUID getReviewId() {
            return REVIEW;
        }
    }

    private static ReviewItem row(long practiceId) {
        return ReviewItem.builder()
                .workspaceId(WORKSPACE)
                .reviewId(REVIEW)
                .practiceId(practiceId)
                .itemId(ITEM)
                .itemVersion("retained-work-version")
                .build();
    }

    private static Review partialReview() {
        return Review.builder()
                .id(REVIEW)
                .workspaceId(WORKSPACE)
                .itemId(ITEM)
                .kind(ReviewKind.ITEM)
                .status(ReviewStatus.PARTIAL)
                .stopReason(ReviewStopReason.EXECUTION_INCOMPLETE)
                .build();
    }

    private static ReviewItem recorded(ReviewItem row, ReviewItemState state) {
        switch (state) {
            case JUDGED -> row.judge();
            case WITHHELD -> row.withhold("EXECUTION_FAILED");
            default -> throw new IllegalArgumentException("Record a judged or withheld membership");
        }
        return row;
    }

    @Test
    void shouldCountOnlyTheDevelopersRowsOfAPairAskedTwiceInOneReadOfEach() {
        when(items.holders(eq(WORKSPACE), anyCollection()))
                .thenReturn(List.of(new Holder(1, DEVELOPER), new Holder(2, DEVELOPER), new Holder(4, DEVELOPER + 1)));
        var pair = new ReviewAssignmentQuery.ReviewedItem(REVIEW, ITEM);
        when(reviews.findByWorkspaceIdAndIdIn(WORKSPACE, Set.of(REVIEW))).thenReturn(List.of(partialReview()));
        when(items.findByWorkspaceIdAndReviewedItems(WORKSPACE, new UUID[] {REVIEW}, new Long[] {ITEM}))
                .thenReturn(List.of(
                        recorded(row(1), ReviewItemState.JUDGED),
                        recorded(row(2), ReviewItemState.WITHHELD),
                        recorded(row(3), ReviewItemState.WITHHELD),
                        recorded(row(4), ReviewItemState.WITHHELD)));

        assertThat(service.recorded(WORKSPACE, DEVELOPER, List.of(pair, pair)))
                .as("a row naming nobody or a colleague is not the developer's")
                .containsOnly(entry(
                        pair,
                        new ReviewAssignmentQuery.Recorded(
                                ReviewStatus.PARTIAL,
                                ReviewStopReason.EXECUTION_INCOMPLETE,
                                new ReviewAssignmentQuery.AssignmentCounts(2, 1, 1, 0))));
        verify(reviews, times(1)).findByWorkspaceIdAndIdIn(anyLong(), any());
        verify(items, times(1)).findByWorkspaceIdAndReviewedItems(anyLong(), any(), any());
    }

    @Test
    void shouldKeepHowTheReviewEndedButCountNothingWhenARowCannotSayWhoseWorkItWas() {
        var pair = new ReviewAssignmentQuery.ReviewedItem(REVIEW, ITEM);
        var otherItem = new ReviewAssignmentQuery.ReviewedItem(REVIEW, ITEM + 1);
        var otherWorkspace = new ReviewAssignmentQuery.ReviewedItem(UUID.randomUUID(), ITEM);
        when(reviews.findByWorkspaceIdAndIdIn(eq(WORKSPACE), any())).thenReturn(List.of(partialReview()));
        when(items.findByWorkspaceIdAndReviewedItems(eq(WORKSPACE), any(), any()))
                .thenReturn(
                        List.of(recorded(row(1), ReviewItemState.JUDGED), recorded(row(2), ReviewItemState.WITHHELD)));

        assertThat(service.recorded(WORKSPACE, DEVELOPER, List.of(pair, otherItem, otherWorkspace)))
                .as("the review's end is known while its counts are not; no state is given for an item the review"
                        + " has no row for, or for a review outside the workspace")
                .containsOnly(entry(
                        pair,
                        new ReviewAssignmentQuery.Recorded(
                                ReviewStatus.PARTIAL, ReviewStopReason.EXECUTION_INCOMPLETE, null)));
    }

    @ParameterizedTest
    @CsvSource({"5, true, true", "6, true, false", "5, false, false"})
    void shouldReadStatusOnlyWhenTheWorkIsReadableAndTheReviewNamesTheDeveloper(
            long ownerId, boolean workReadable, boolean visible) {
        var pair = new ReviewAssignmentQuery.ReviewedItem(REVIEW, ITEM);
        when(items.holders(eq(WORKSPACE), anyCollection())).thenReturn(List.of(new Holder(1, ownerId)));
        when(memberships.isActiveVisibleMember(WORKSPACE, DEVELOPER)).thenReturn(true);
        when(reviews.findByWorkspaceIdAndIdIn(WORKSPACE, Set.of(REVIEW))).thenReturn(List.of(partialReview()));
        when(items.findByWorkspaceIdAndReviewedItems(WORKSPACE, new UUID[] {REVIEW}, new Long[] {ITEM}))
                .thenReturn(List.of(recorded(row(1), ReviewItemState.JUDGED)));
        lenient()
                .when(sourceAccess.permitsItem(WORKSPACE, ITEM, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .thenReturn(workReadable);

        assertThat(service.recordedForDeveloper(WORKSPACE, DEVELOPER, List.of(pair))
                        .containsKey(pair))
                .isEqualTo(visible);
    }
}
