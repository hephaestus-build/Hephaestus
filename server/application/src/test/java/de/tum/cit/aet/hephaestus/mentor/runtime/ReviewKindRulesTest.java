package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Which owner a review request serves, and which outcome it may carry. */
@Tag("unit")
class ReviewKindRulesTest {
    private final ReviewKindRules rules = new ReviewKindRules(
            mock(MentorReviewRepository.class),
            mock(ReviewAuthority.class),
            mock(ReviewRouteAdmission.class),
            mock(OnWorkFeedback.class),
            mock(BoardFeedbackCommit.class));

    @Test
    void shouldAdmitOnlyABoardForAReview() {
        for (var owner : OwnerKind.values()) {
            assertThat(rules.serves(owner)).isEqualTo(owner == OwnerKind.BOARD);
        }
    }

    @Test
    void shouldRefuseABoardOutcomeOnAPersonalRequest() {
        var request = mock(MentorRequest.class);
        when(request.owner()).thenReturn(new ReviewScope.Personal(1L));
        var silent = new Outcome.Reviewed(new ReviewDecision(ReviewOutcome.NOT_RUN, ReviewOutcome.NOTHING_TO_SAY));
        assertThatThrownBy(() -> rules.basisCurrent(request, mock(MentorAttempt.class), silent))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
