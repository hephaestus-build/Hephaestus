package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCompositions;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.practices.spi.PreparedPackage;
import de.tum.cit.aet.hephaestus.practices.spi.TeamAiReviewCheck;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** How a review request's commit submits the feedback of its practice page. */
@Tag("unit")
class ReviewKindRulesTest {
    private static final long WORKSPACE = 3L;
    private static final long ACCOUNT = 7L;
    private static final UUID REVIEW = UUID.fromString("8a3f0f4c-7d0e-4c55-9d43-1b2d9f2f4a10");
    private static final UUID REQUEST = UUID.fromString("5b7e8a52-3a0f-4b1e-a7bb-6f2c1d9e0c33");

    private final MentorReviewRepository rows = mock(MentorReviewRepository.class);
    private final OnWorkFeedback onWork = mock(OnWorkFeedback.class);
    private final MentorRequest request = mock(MentorRequest.class);
    private final ReviewKindRules rules = new ReviewKindRules(
            rows,
            mock(ReviewAuthority.class),
            mock(ReviewRouteAdmission.class),
            onWork,
            mock(TeamAiReviewCheck.class),
            mock(PracticePageCompositions.class));

    @BeforeEach
    void sealed() {
        var sealed = mock(MentorReviewRepository.Sealed.class);
        when(sealed.getWorkspaceId()).thenReturn(WORKSPACE);
        when(sealed.getReviewId()).thenReturn(REVIEW);
        when(sealed.getJobId()).thenReturn(UUID.randomUUID());
        when(sealed.getAdmissionDigest()).thenReturn("admission");
        when(rows.sealedOf(ACCOUNT, REQUEST)).thenReturn(Optional.of(sealed));
        when(request.getId()).thenReturn(REQUEST);
        when(request.owner()).thenReturn(new ReviewScope.Personal(ACCOUNT));
        when(request.getState()).thenReturn(MentorRequest.State.RUNNING);
    }

    /** More page decisions than one package holds go in several packages: each decision is submitted once, in order. */
    @Test
    void shouldSubmitEveryPageDecisionInPackagesThatPreparationTakes() {
        var page = withheld(2 * OnWorkFeedback.MAX_DRAFTS + 1);

        rules.committed(request, mock(MentorAttempt.class), decided(page), MentorRequest.State.ANSWERED);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<FeedbackDraft>> packages = ArgumentCaptor.forClass(List.class);
        verify(onWork, times(3)).submit(eq(WORKSPACE), eq(REVIEW), packages.capture());
        assertThat(packages.getAllValues())
                .extracting(List::size)
                .containsExactly(OnWorkFeedback.MAX_DRAFTS, OnWorkFeedback.MAX_DRAFTS, 1);
        assertThat(packages.getAllValues().stream().flatMap(List::stream)).containsExactlyElementsOf(page);
    }

    /** A refusal of any page package is the page's refusal: the runner keeps the feedback on the work. */
    @Test
    void shouldNameThePageWhenItsLastPackageIsRefused() {
        var page = withheld(OnWorkFeedback.MAX_DRAFTS + 1);
        when(onWork.submit(eq(WORKSPACE), eq(REVIEW), any()))
                .thenReturn(new PreparedPackage("digest", Instant.EPOCH, List.of()))
                .thenThrow(new OnWorkFeedback.Refused(
                        OnWorkFeedback.Reason.NOT_PUBLISHABLE, "refused", new IllegalStateException()));

        assertThatThrownBy(() -> rules.committed(
                        request, mock(MentorAttempt.class), decided(page), MentorRequest.State.ANSWERED))
                .isInstanceOfSatisfying(
                        ReviewKindRules.PageRefused.class,
                        refused -> assertThat(refused.reason()).isEqualTo(OnWorkFeedback.Reason.NOT_PUBLISHABLE));
    }

    private static Outcome decided(List<FeedbackDraft> page) {
        return new Outcome.Reviewed(
                new ReviewDecision(
                        ReviewOutcome.HANDOFF_EXPIRED, ReviewOutcome.NOTHING_TO_SAY, ReviewOutcome.NO_CHECK_IN, null),
                List.of(),
                page);
    }

    private static List<FeedbackDraft> withheld(int count) {
        return Stream.generate(() -> new FeedbackDraft(
                        UUID.randomUUID(),
                        WORKSPACE,
                        REVIEW,
                        null,
                        ACCOUNT,
                        FeedbackDestination.PRACTICE_PAGE,
                        FeedbackState.WITHHELD,
                        FeedbackStopReason.COMPOSER_WITHHELD,
                        null,
                        List.of(),
                        List.of(),
                        Map.of(),
                        null,
                        null,
                        null))
                .limit(count)
                .toList();
    }
}
