package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.practices.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewFeedbackCounts;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamContent;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReviewFeedbackCountsAdapterTest extends BaseUnitTest {

    private static final long WS = 7L;

    private final ReviewFeedbackCountQuery query = mock(ReviewFeedbackCountQuery.class);
    private final ReviewFeedbackCounts counts = new ReviewFeedbackCountsAdapter(query);

    // One owner has states a developer sees and states only staff sees, one has only states that staff sees, and one
    // has no feedback.
    private final UUID mixed = UUID.randomUUID();
    private final UUID hiddenOnly = UUID.randomUUID();
    private final UUID none = UUID.randomUUID();
    private final Set<UUID> ids = Set.of(mixed, hiddenOnly, none);

    private void reviewRows() {
        when(query.ofReviews(WS, ids, TeamContent.NONE))
                .thenReturn(List.of(
                        new ReviewFeedbackCountQuery.StateCount(mixed, FeedbackState.DELIVERED, 2),
                        new ReviewFeedbackCountQuery.StateCount(mixed, FeedbackState.WITHHELD, 3),
                        new ReviewFeedbackCountQuery.StateCount(mixed, FeedbackState.FAILED, 1),
                        new ReviewFeedbackCountQuery.StateCount(hiddenOnly, FeedbackState.REJECTED, 4),
                        new ReviewFeedbackCountQuery.StateCount(hiddenOnly, FeedbackState.REPLACED, 1)));
    }

    private void resultRows() {
        when(query.ofResults(WS, ids, TeamContent.NONE))
                .thenReturn(List.of(
                        new ReviewFeedbackCountQuery.StateCount(mixed, FeedbackState.READY, 5),
                        new ReviewFeedbackCountQuery.StateCount(mixed, FeedbackState.UNCONFIRMED, 1),
                        new ReviewFeedbackCountQuery.StateCount(mixed, FeedbackState.REPLACED, 2),
                        new ReviewFeedbackCountQuery.StateCount(hiddenOnly, FeedbackState.WITHHELD, 3)));
    }

    @Test
    void shouldCountEveryStateOfEachReviewForStaff() {
        reviewRows();

        assertThat(counts.byReview(WS, ids, TeamContent.NONE, false))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        mixed, new ReviewFeedbackCountsDTO(0, 2, 0, 3, 0, 0, 1),
                        hiddenOnly, new ReviewFeedbackCountsDTO(0, 0, 0, 0, 4, 1, 0)));
    }

    @Test
    void shouldLeaveAReviewWithOnlyStaffStatesAbsentForAMemberAsOneWithoutFeedback() {
        reviewRows();

        var found = counts.byReview(WS, ids, TeamContent.NONE, true);

        assertThat(found).containsExactlyEntriesOf(Map.of(mixed, new ReviewFeedbackCountsDTO(0, 2, 0, 0, 0, 0, 1)));
        assertThat(found).doesNotContainKeys(hiddenOnly, none);
    }

    @Test
    void shouldCountEveryStateOfEachResultForStaff() {
        resultRows();

        assertThat(counts.byResult(WS, ids, TeamContent.NONE, false))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        mixed, new ReviewFeedbackCountsDTO(5, 0, 1, 0, 0, 2, 0),
                        hiddenOnly, new ReviewFeedbackCountsDTO(0, 0, 0, 3, 0, 0, 0)));
    }

    @Test
    void shouldLeaveAResultWithOnlyStaffStatesAbsentForAMemberAsOneWithoutFeedback() {
        resultRows();

        var found = counts.byResult(WS, ids, TeamContent.NONE, true);

        assertThat(found).containsExactlyEntriesOf(Map.of(mixed, new ReviewFeedbackCountsDTO(5, 0, 1, 0, 0, 0, 0)));
        assertThat(found).doesNotContainKeys(hiddenOnly, none);
    }
}
