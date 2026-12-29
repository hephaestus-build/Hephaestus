package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewCoverageService;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.workspaces.settings.WorkspaceReviewScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ResultAdmissionPolicyTest extends BaseUnitTest {

    /** #5527 row 7: the board switch names a review that no model may read before every other reason. */
    @Test
    void shouldWithholdEveryMemberOfRefusedBoardWorkWithTheBoardReasonBeforeAnyOther() {
        var assessment = new ResultAdmissionPolicy.Assessment(
                true,
                new HistoryCustody(false, false, List.of(), List.of(), List.of()),
                true,
                ReviewWithholdings.OUTSIDE_REVIEW_SCOPE,
                new PracticeReviewCoverageService.Admission(Set.of(), WorkspaceReviewScope.ALL));

        assertThat(assessment.reason(5L)).isEqualTo(ReviewStopReason.BOARD_REVIEWS_OFF.name());
        assertThat(assessment.reason(null)).isEqualTo(ReviewStopReason.BOARD_REVIEWS_OFF.name());
    }

    @Test
    void shouldNameTheReasonOfEachPersonWhenTheWorkIsInScope() {
        var assessment = new ResultAdmissionPolicy.Assessment(
                false,
                new HistoryCustody(true, false, List.of(), List.of(), List.of()),
                false,
                null,
                new PracticeReviewCoverageService.Admission(
                        Set.of(5L, 6L),
                        new WorkspaceReviewScope(
                                ReviewScopeMode.ALL, ReviewScopeMode.SELECTED, List.of(), List.of(5L))));

        assertThat(assessment.reason(5L)).isNull();
        assertThat(assessment.reason(6L)).isEqualTo(ReviewWithholdings.OUTSIDE_REVIEW_SCOPE);
        assertThat(assessment.reason(7L)).isEqualTo(ReviewWithholdings.ROLE_UNAVAILABLE);
        assertThat(assessment.reason(null)).as("a practice about nobody").isNull();
    }

    /** #5527 row 12: a rule that cannot be read is no answer: the assessment throws before it reads anything else. */
    @Test
    void shouldThrowWhenTheBoardSwitchCannotBeRead() {
        var workspaces = mock(WorkspaceQueries.class);
        var custody = mock(HistoryCustodyQuery.class);
        var policy = new ResultAdmissionPolicy(
                workspaces,
                mock(PracticeReviewCoverageService.class),
                custody,
                (ws, id) -> {
                    throw new IllegalStateException("The rule cannot be read");
                },
                mock(SavedTrialInputs.class));

        assertThatThrownBy(() ->
                        policy.assess(1L, Review.builder().id(UUID.randomUUID()).build(), UUID.randomUUID()))
                .hasMessage("The rule cannot be read");
        verifyNoInteractions(workspaces, custody);
    }
}
