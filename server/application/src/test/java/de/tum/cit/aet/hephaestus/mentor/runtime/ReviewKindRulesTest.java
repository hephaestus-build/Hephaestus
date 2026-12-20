package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.TeamAiReviewCheck;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The personal review rules never take a team's seal post: only the team commit writes one. */
@Tag("unit")
class ReviewKindRulesTest {
    private final OnWorkFeedback onWork = mock(OnWorkFeedback.class);
    private final ReviewKindRules rules = new ReviewKindRules(
            mock(MentorReviewRepository.class),
            mock(MentorWorkPlaceRepository.class),
            mock(ReviewAuthority.class),
            mock(ReviewRouteAdmission.class),
            onWork,
            mock(TeamAiReviewCheck.class),
            mock(TeamSealCommit.class));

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
                List.of(mock(FeedbackDraft.class)));

        assertThatThrownBy(() -> rules.basisCurrent(teamRequest(), mock(MentorAttempt.class), drafted))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(onWork);
    }

    /** Panel follow-up 9: a team decision always says what became of the post, so it is never answered silently. */
    @Test
    void shouldNotRecordAnsweredForATeamDecisionWithoutAPostCode() {
        var personal = new Outcome.Reviewed(new ReviewDecision(
                ReviewOutcome.NOT_ENABLED, ReviewOutcome.NOT_ENABLED, ReviewOutcome.NOT_ENABLED, null));
        assertThatThrownBy(() -> rules.basisCurrent(teamRequest(), mock(MentorAttempt.class), personal))
                .isInstanceOf(IllegalArgumentException.class);

        var silent = new Outcome.Reviewed(
                new ReviewDecision(null, ReviewOutcome.NOT_RUN, null, ReviewOutcome.NOTHING_TO_SAY));
        assertThat(rules.basisCurrent(teamRequest(), mock(MentorAttempt.class), silent))
                .isTrue();
    }

    private static MentorRequest teamRequest() {
        var request = mock(MentorRequest.class);
        when(request.owner()).thenReturn(new ReviewScope.Team(41, UUID.randomUUID()));
        return request;
    }
}
