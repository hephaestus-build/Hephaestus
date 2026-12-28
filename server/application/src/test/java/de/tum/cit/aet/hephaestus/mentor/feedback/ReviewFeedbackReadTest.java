package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.dto.FeedbackAfterReviewDTO.Outcome;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ReviewFeedbackReadTest extends BaseUnitTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldExplainOnlyTheDestinationWithheldForTheMissingModel(boolean personal) {
        var fact = mock(ReviewFeedbackRepository.Fact.class);
        when(fact.getPersonal()).thenReturn(personal);
        when(fact.getTextState()).thenReturn(FeedbackState.WITHHELD);
        when(fact.getStopReason()).thenReturn(FeedbackStopReason.NOT_COMPOSED);
        var facts = List.of(fact);
        assertThat(ReviewFeedbackRead.outcome(facts, personal, true)).isEqualTo(Outcome.NO_MODEL);
        assertThat(ReviewFeedbackRead.outcome(facts, !personal, true)).isEqualTo(Outcome.NO_FEEDBACK);
        assertThat(ReviewFeedbackRead.outcome(facts, personal, false))
                .isEqualTo(personal ? Outcome.NOT_WRITTEN : Outcome.NO_FEEDBACK);
    }
}
