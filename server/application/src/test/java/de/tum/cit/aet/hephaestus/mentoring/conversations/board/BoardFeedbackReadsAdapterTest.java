package de.tum.cit.aet.hephaestus.mentoring.conversations.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.OpenBoardFeedback;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewedBoards;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class BoardFeedbackReadsAdapterTest {
    private final BoardFeedbackRepository feedback = mock(BoardFeedbackRepository.class);
    private final ReviewedBoards boards = mock(ReviewedBoards.class);
    private final BoardFeedbackReadsAdapter reads =
            new BoardFeedbackReadsAdapter(mock(OwnerScope.class), feedback, mock(OpenBoardFeedback.class), boards);

    @Test
    void shouldHideTheTextWhenItsSourcesGoAfterTheTextWasRead() {
        var review = UUID.randomUUID();
        var text = mock(BoardFeedback.class);
        when(text.getId()).thenReturn(UUID.randomUUID());
        when(feedback.findOfReviews(1L, 2L, List.of(review))).thenReturn(List.of(text));

        assertThat(reads.ofReviews(1L, 2L, List.of(review))).isEmpty();
    }

    @Test
    void shouldHideTheTextWhenAPinnedVersionExpires() {
        var review = UUID.randomUUID();
        var feedbackId = UUID.randomUUID();
        var text = mock(BoardFeedback.class);
        when(text.getId()).thenReturn(feedbackId);
        when(text.getReviewId()).thenReturn(review);
        when(feedback.findOfReviews(1L, 2L, List.of(review))).thenReturn(List.of(text));

        var version = UUID.randomUUID();
        when(feedback.findSources(1L, List.of(feedbackId)))
                .thenReturn(List.of(new BoardFeedbackRepository.Rested(feedbackId, null, version, false)));
        when(boards.endedVersions(1L, 2L, Set.of(version))).thenReturn(Set.of()).thenReturn(Set.of(version));

        assertThat(reads.ofReviews(1L, 2L, List.of(review))).containsKey(review);
        assertThat(reads.ofReviews(1L, 2L, List.of(review))).isEmpty();
    }
}
