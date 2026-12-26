package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCompositions;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedPackage;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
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

/** How a review request's commit submits the feedback of its practice page, and which owner may carry which outcome. */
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
            mock(MentorWorkPlaceRepository.class),
            mock(ReviewAuthority.class),
            mock(ReviewRouteAdmission.class),
            onWork,
            mock(TeamAiReviewCheck.class),
            mock(TeamSealCommit.class),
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
                        null))
                .limit(count)
                .toList();
    }

    /** The personal review rules never take a team's seal post: only the team commit writes one. */
    @Test
    void shouldRefuseATeamsSealPostOnThePersonalPath() {
        var post = new TeamPost(
                41,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                TeamMessageKind.REVIEW_FEEDBACK,
                new TeamPost.Composed("The route has no fallback.", null, List.of()),
                List.of(new TeamPost.Source(
                        0, TeamMessageSourceKind.RESULT, UUID.randomUUID(), "1", Instant.EPOCH, true, null)));
        var outcome =
                new Outcome.TeamReviewed(new ReviewDecision(null, null, null, ReviewOutcome.WRITTEN), post, List.of());

        assertThatThrownBy(() -> rules.basisCurrent(mock(MentorRequest.class), mock(MentorAttempt.class), outcome))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** Panel follow-up 9: a team review writes no work comment, so a decision with work drafts never reaches the work. */
    @Test
    void shouldRefuseWorkDraftsOnATeamRequest() {
        var drafted = new Outcome.Reviewed(
                new ReviewDecision(ReviewOutcome.SUBMITTED, null, ReviewOutcome.NO_CHECK_IN, null),
                List.of(mock(FeedbackDraft.class)),
                List.of());

        assertThatThrownBy(() -> rules.basisCurrent(teamRequest(), mock(MentorAttempt.class), drafted))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(onWork);
    }

    /** Panel follow-up 9: a team decision always says what became of the post, so it is never answered silently. */
    @Test
    void shouldNotRecordAnsweredForATeamDecisionWithoutAPostCode() {
        var personal = new Outcome.Reviewed(
                new ReviewDecision(
                        ReviewOutcome.NOT_ENABLED, ReviewOutcome.NOT_ENABLED, ReviewOutcome.NOT_ENABLED, null),
                List.of(),
                List.of());
        assertThatThrownBy(() -> rules.basisCurrent(teamRequest(), mock(MentorAttempt.class), personal))
                .isInstanceOf(IllegalArgumentException.class);

        var silent = new Outcome.Reviewed(
                new ReviewDecision(null, ReviewOutcome.NOT_RUN, null, ReviewOutcome.NOTHING_TO_SAY),
                List.of(),
                List.of());
        assertThat(rules.basisCurrent(teamRequest(), mock(MentorAttempt.class), silent))
                .isTrue();
    }

    private static MentorRequest teamRequest() {
        var request = mock(MentorRequest.class);
        when(request.owner()).thenReturn(new ReviewScope.Team(41, UUID.randomUUID()));
        return request;
    }
}
