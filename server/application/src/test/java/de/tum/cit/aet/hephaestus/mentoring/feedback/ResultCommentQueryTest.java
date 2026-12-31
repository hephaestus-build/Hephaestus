package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.actions.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.actions.spi.SummaryPreview;
import de.tum.cit.aet.hephaestus.reviews.result.QuotesInText;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ResultCommentQueryTest {
    private final ResultFeedbackRepository feedback = mock();
    private final FeedbackVisibilityService visibility = mock();
    private final FeedbackBasisRead basis = mock();
    private final SummaryPreview writer = mock();
    private final FeedbackQuotes quotes = mock();
    private final ResultCommentQuery query = new ResultCommentQuery(feedback, visibility, basis, writer, quotes);
    private final UUID review = UUID.randomUUID(),
            result = UUID.randomUUID(),
            id = UUID.randomUUID(),
            copy = UUID.randomUUID();

    @Test
    void shouldRejectMissingWithdrawnOrPartlyWithheldCopies() {
        assertThat(query.summary(1, 2, review, 3, result)).isEmpty();
        when(feedback.summary(1, 2, review, 3, result))
                .thenReturn(
                        Optional.of(new ResultFeedbackRepository.SummaryCopy(id, copy, "Body", Instant.EPOCH, null)));
        when(visibility.withdrawnAt(1, List.of(id))).thenReturn(Map.of(id, Instant.EPOCH));
        assertThat(query.summary(1, 2, review, 3, result)).isEmpty();
        verifyNoInteractions(basis);
        when(visibility.withdrawnAt(1, List.of(id))).thenReturn(Map.of());
        FeedbackBasisRead.Snapshot snapshot = mock();
        when(basis.read(1, id)).thenReturn(snapshot);
        assertThat(query.summary(1, 2, review, 3, result)).isEmpty();
        verifyNoInteractions(writer);
    }

    @Test
    void shouldUseTheWriterWithoutMarkersAndOnlyDateReceiptedWords() {
        var sent = Instant.ofEpochSecond(2);
        when(feedback.summary(1, 2, review, 3, result))
                .thenReturn(
                        Optional.of(new ResultFeedbackRepository.SummaryCopy(id, copy, "Body", Instant.EPOCH, null)))
                .thenReturn(
                        Optional.of(new ResultFeedbackRepository.SummaryCopy(id, copy, "Body", Instant.EPOCH, sent)));
        FeedbackBasisRead.Snapshot snapshot = mock();
        when(snapshot.readable()).thenReturn(true);
        when(basis.read(1, id)).thenReturn(snapshot);
        when(quotes.of(eq(1L), eq(List.of(id)), any()))
                .thenReturn(Map.of(id, new QuotesInText.Words(true, List.of(), List.of())));
        when(writer.render(new SummaryComment(copy, "Body", copy.toString(), null)))
                .thenReturn("Escaped words");
        var preview = query.summary(1, 2, review, 3, result).orElseThrow();
        assertThat(preview.text()).isEqualTo("Escaped words");
        assertThat(preview.sentAt()).isNull();
        assertThat(query.summary(1, 2, review, 3, result).orElseThrow().sentAt())
                .isEqualTo(sent);
    }
}
