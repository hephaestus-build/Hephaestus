package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.history.dto.FeedbackAfterReviewDTO.Outcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ReviewFeedbackReadTest extends BaseUnitTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCountAReceiptOnlyForItsAudienceRegardlessOfTheOrderOfTheRows(boolean personal) {
        var waiting = mock(ReviewFeedbackRepository.Fact.class);
        when(waiting.getPersonal()).thenReturn(personal);
        when(waiting.getRecordState()).thenReturn("OPEN");
        var receipt = mock(ReviewFeedbackRepository.Fact.class);
        when(receipt.getPersonal()).thenReturn(personal);
        when(receipt.getRecordState()).thenReturn("FEEDBACK");
        var facts = List.of(waiting, receipt);
        assertThat(ReviewFeedbackRead.outcome(List.of(waiting), personal)).isEqualTo(Outcome.PENDING);
        assertThat(ReviewFeedbackRead.outcome(facts, !personal)).isEqualTo(Outcome.NO_FEEDBACK);
        assertThat(ReviewFeedbackRead.outcome(facts, personal)).isEqualTo(Outcome.FEEDBACK);
        assertThat(ReviewFeedbackRead.outcome(facts.reversed(), personal)).isEqualTo(Outcome.FEEDBACK);
    }
}
