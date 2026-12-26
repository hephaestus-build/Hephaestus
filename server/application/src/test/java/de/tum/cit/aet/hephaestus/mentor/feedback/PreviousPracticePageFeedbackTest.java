package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackBasis;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeStop;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PreviousPracticePageFeedbackTest {

    @Test
    void shouldNeverExposeACardWithUnreadableBasis() {
        var feedback = mock(FeedbackRepository.class);
        var practices = mock(Practices.class);
        when(practices.bySlug(1, "testing", null)).thenReturn(List.of(new PracticeStop(3L, null)));
        var basis = mock(PracticePageFeedbackBasis.class);
        var id = UUID.randomUUID();
        when(feedback.findLatestPracticePage(1, 2, 3L, null))
                .thenReturn(List.of(
                        Feedback.builder().id(id).createdAt(Instant.EPOCH).build()));
        assertThat(new PreviousPracticePageFeedback(
                                feedback,
                                basis,
                                mock(FeedbackResponseRepository.class),
                                mock(FeedbackVisibilityService.class),
                                practices)
                        .find(1, 2, "testing", Instant.EPOCH, null))
                .isEmpty();
    }

    @Test
    void shouldUseThePlanCutoffForAnswersAndCheckWithdrawalNow() {
        var feedback = mock(FeedbackRepository.class);
        var practices = mock(Practices.class);
        when(practices.bySlug(1, "testing", null)).thenReturn(List.of(new PracticeStop(3L, null)));
        var basis = mock(PracticePageFeedbackBasis.class);
        var responses = mock(FeedbackResponseRepository.class);
        var visibility = mock(FeedbackVisibilityService.class);
        UUID id = UUID.randomUUID();
        var cutoff = Instant.parse("2026-10-14T00:00:00Z");
        var now = cutoff.plusSeconds(5);
        var card = Feedback.builder().id(id).createdAt(cutoff.minusSeconds(30)).build();
        when(feedback.findLatestPracticePage(1, 2, 3L, null)).thenReturn(List.of(card));
        when(basis.visibleEvidence(1, List.of(id))).thenReturn(Map.of(id, List.of()));
        when(responses.findCurrentBefore(1, id, now.plusSeconds(1)))
                .thenReturn(Optional.of(FeedbackResponse.builder()
                        .createdAt(now)
                        .resolution(FeedbackResolution.NOT_APPLICABLE)
                        .build()));
        when(responses.findCurrentBefore(1, id, cutoff)).thenReturn(Optional.empty());
        when(visibility.withdrawn(1, id)).thenReturn(true);
        var previous = new PreviousPracticePageFeedback(feedback, basis, responses, visibility, practices);

        var afterAnswer =
                previous.find(1, 2, "testing", now, now.plusSeconds(1)).orElseThrow();
        assertThat(afterAnswer.closedAt()).isNull();
        assertThat(afterAnswer.deliveryEvidenceSince()).isEqualTo(now);
        var atCutoff = previous.find(1, 2, "testing", now, cutoff).orElseThrow();
        assertThat(atCutoff.closedAt()).isNull();
        assertThat(atCutoff.withdrawn()).isTrue();
        verify(responses).findCurrentBefore(1, id, cutoff);
    }

    @Test
    void shouldResumeTheEvidenceWindowAtTheClosureWithoutMovingItBackwards() {
        Instant prepared = Instant.parse("2026-01-01T00:00:00Z"),
                closed = prepared.plusSeconds(60),
                window = prepared.plusSeconds(120);
        var prior = new PreviousPracticePageFeedback.Previous(UUID.randomUUID(), prepared, closed, false);
        assertThat(prior.isOpen()).isFalse();
        assertThat(prior.nextEvidenceSince(prepared)).isEqualTo(closed);
        assertThat(prior.nextEvidenceSince(window)).isEqualTo(window);
    }
}
