package de.tum.cit.aet.hephaestus.mentor.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.feedback.OpenBoardFeedback;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BoardFeedbackReadsAdapterTest {
    private final BoardFeedbackRepository feedback = mock(BoardFeedbackRepository.class);
    private final BoardFeedbackReadsAdapter reads = new BoardFeedbackReadsAdapter(
            mock(OwnerScope.class), feedback, mock(OpenBoardFeedback.class), mock(SealedReviewReads.class));

    @Test
    void shouldHideTheTextWhenItsSourcesGoAfterTheTextWasRead() {
        var review = UUID.randomUUID();
        var text = mock(BoardFeedback.class);
        when(text.getId()).thenReturn(UUID.randomUUID());
        when(feedback.findOfReviews(1L, 2L, List.of(review))).thenReturn(List.of(text));

        assertThat(reads.ofReviews(1L, 2L, List.of(review))).isEmpty();
    }
}
