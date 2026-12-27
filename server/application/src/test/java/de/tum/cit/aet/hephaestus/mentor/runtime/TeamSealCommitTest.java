package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPlacePosts;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPostResult;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.PreviousTeamReview;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.SealedTeamResult;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamFeedbackPort;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The checks and writes of a team seal post's commit (RV3 V24, V40, § 4 the team commit; #5617 note 3). */
@Tag("unit")
class TeamSealCommitTest {
    private static final long WORKSPACE = 41;
    private static final long PRACTICE = 3;
    private static final Instant SEALED = Instant.parse("2026-12-03T09:00:00Z");

    private final SealedReviewReads reads = mock(SealedReviewReads.class);
    private final TeamFeedbackPort feedback = mock(TeamFeedbackPort.class);
    private final TeamPlacePosts posts = mock(TeamPlacePosts.class);
    private final FeedbackModeQuery feedbackModes = mock(FeedbackModeQuery.class);
    private final StoppedPractices stoppedPractices = mock(StoppedPractices.class);
    private final TeamSealCommit commit = new TeamSealCommit(reads, feedbackModes, stoppedPractices, feedback, posts);

    private final UUID team = UUID.randomUUID();
    private final UUID review = UUID.randomUUID();
    private final UUID previous = UUID.randomUUID();
    private final UUID current = UUID.randomUUID();
    private final UUID earlier = UUID.randomUUID();
    private final Map<UUID, Results.Held> held =
            Map.of(current, new Results.Held.Stands(), earlier, new Results.Held.Stands());
    private final UUID requestId = UUID.randomUUID();
    private final MentorRequest request = mock(MentorRequest.class);
    private final MentorAttempt attempt = mock(MentorAttempt.class);

    TeamSealCommitTest() {
        when(holds.holdForTeam(eq(WORKSPACE), eq(team), any(), any(), any())).thenReturn(held);
        when(feedbackModes.effectivePlaces(anyLong(), any())).thenAnswer(call -> {
            Collection<Long> practices = call.getArgument(1);
            return practices.stream()
                    .collect(Collectors.toMap(
                            practice -> practice, practice -> FeedbackPlaces.of(FeedbackMode.AUTOMATIC)));
        });
        when(request.getId()).thenReturn(requestId);
        when(request.getReviewId()).thenReturn(review);
    }

    @Test
    void shouldRecordTheFeedbackThenThePostLast() {
        var reviewed = reviewed(requestId);
        when(posts.post(reviewed.post()))
                .thenReturn(new TeamPostResult.Written(UUID.randomUUID(), UUID.randomUUID(), 4));

        commit.committed(request, attempt, reviewed);

        var order = inOrder(feedback, posts);
        order.verify(feedback).delivered(WORKSPACE, review);
        order.verify(posts).post(reviewed.post());
    }

    /** A post that the discussion already holds is the same post: the commit stands. */
    @Test
    void shouldAcceptThePostThatTheDiscussionAlreadyHolds() {
        var reviewed = reviewed(requestId);
        when(posts.post(reviewed.post()))
                .thenReturn(new TeamPostResult.AlreadyPosted(UUID.randomUUID(), UUID.randomUUID(), 4));

        commit.committed(request, attempt, reviewed);
    }

    @Test
    void shouldTreatOtherFeedbackInTheDiscussionAsADefect() {
        var reviewed = reviewed(requestId);
        when(posts.post(reviewed.post())).thenReturn(new TeamPostResult.Conflict());

        assertThatThrownBy(() -> commit.committed(request, attempt, reviewed))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldRefuseAPostOfAnotherRequestBeforeItWritesAnything() {
        var reviewed = reviewed(UUID.randomUUID());

        assertThatThrownBy(() -> commit.committed(request, attempt, reviewed))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(feedback, posts);
    }

    /** The commit holds the reviews behind the post at its position 4: the current one and the earlier one. */
    @Test
    void shouldNameTheReviewsThatThePostRestsOn() {
        assertThat(commit.reviews(reviewed(requestId))).containsExactly(review, previous);
    }

    @Test
    void shouldHoldWhileEveryResultIsReadAsTheCallReadIt() {
        var currentRows = List.of(row(current));
        when(reads.forTeam(WORKSPACE, team, review)).thenReturn(currentRows);
        var earlierRead = new PreviousTeamReview(previous, SEALED.minusSeconds(60), List.of(row(earlier)));
        when(reads.previousForTeam(WORKSPACE, team, review)).thenReturn(Optional.of(earlierRead));

        assertThat(commit.basisCurrent(attempt, reviewed(requestId))).isTrue();
    }

    /** V40: an erasure froze a result, or a version ended, so the review reads nothing. */
    @Test
    void shouldNotHoldWhenTheReviewNoLongerReads() {
        when(reads.forTeam(WORKSPACE, team, review)).thenReturn(List.of());

        assertThat(commit.basisCurrent(attempt, reviewed(requestId))).isFalse();
    }

    /** #5617 note 3: a result that is missing from the reread counts like a frozen one. */
    @Test
    void shouldNotHoldWhenAResultIsMissingFromTheReread() {
        var replaced = List.of(row(UUID.randomUUID()));
        when(reads.forTeam(WORKSPACE, team, review)).thenReturn(replaced);
        var earlierRead = new PreviousTeamReview(previous, SEALED.minusSeconds(60), List.of(row(earlier)));
        when(reads.previousForTeam(WORKSPACE, team, review)).thenReturn(Optional.of(earlierRead));

        assertThat(commit.basisCurrent(attempt, reviewed(requestId))).isFalse();
    }

    @Test
    void shouldNotHoldWhenThePreviousReviewIsNoLongerTheOneTheCallRead() {
        var currentRows = List.of(row(current));
        when(reads.forTeam(WORKSPACE, team, review)).thenReturn(currentRows);
        when(reads.previousForTeam(WORKSPACE, team, review)).thenReturn(Optional.empty());

        assertThat(commit.basisCurrent(attempt, reviewed(requestId))).isFalse();
    }

    @Test
    void shouldRefuseAReviewThatStillDependsOnAnEarlierTeamConversation() {
        when(reads.forTeam(WORKSPACE, team, review)).thenReturn(List.of(row(current)));
        when(reads.previousForTeam(WORKSPACE, team, review))
                .thenReturn(Optional.of(new PreviousTeamReview(previous, SEALED, List.of(row(earlier)))));
        assertThat(commit.basisCurrent(attempt, reviewed(requestId))).isTrue();
        for (var kind :
                List.of(TeamMessageSourceKind.ADVICE, TeamMessageSourceKind.DECISION, TeamMessageSourceKind.MESSAGE)) {
            assertThat(commit.basisCurrent(attempt, reviewed(requestId, source(4, kind, UUID.randomUUID(), false))))
                    .isFalse();
        }
    }

    /**
     * Sonnet 3: a practice that the post cites, turned to ON_REQUEST or OFF during the call, ends the attempt with a
     * changed basis, so the post never shows what a message of Hephaestus may not.
     */
    @Test
    void shouldNotHoldWhenACitedPracticeNoLongerShowsItsFeedbackUnasked() {
        var currentRows = List.of(row(current));
        when(reads.forTeam(WORKSPACE, team, review)).thenReturn(currentRows);
        var earlierRead = new PreviousTeamReview(previous, SEALED.minusSeconds(60), List.of(row(earlier)));
        when(reads.previousForTeam(WORKSPACE, team, review)).thenReturn(Optional.of(earlierRead));
        assertThat(commit.basisCurrent(attempt, reviewed(requestId)))
                .as("still shown")
                .isTrue();

        when(stoppedPractices.ofReview(WORKSPACE, review)).thenReturn(Set.of(PRACTICE));
        assertThat(commit.basisCurrent(attempt, reviewed(requestId)))
                .as("stopped and resumed since the review was asked for")
                .isFalse();
        when(stoppedPractices.ofReview(WORKSPACE, review)).thenReturn(Set.of());

        doReturn(Map.of(PRACTICE, FeedbackPlaces.of(FeedbackMode.ON_REQUEST)))
                .when(feedbackModes)
                .effectivePlaces(anyLong(), any());
        assertThat(commit.basisCurrent(attempt, reviewed(requestId)))
                .as("on request")
                .isFalse();

        doReturn(Map.of(PRACTICE, FeedbackPlaces.of(FeedbackMode.OFF)))
                .when(feedbackModes)
                .effectivePlaces(anyLong(), any());
        assertThat(commit.basisCurrent(attempt, reviewed(requestId))).as("off").isFalse();

        doReturn(Map.of(PRACTICE, FeedbackPlaces.stopped(FeedbackMode.AUTOMATIC)))
                .when(feedbackModes)
                .effectivePlaces(anyLong(), any());
        assertThat(commit.basisCurrent(attempt, reviewed(requestId)))
                .as("stopped")
                .isFalse();
    }

    private Outcome.TeamReviewed reviewed(UUID requestId, TeamPost.Source... more) {
        var sources = new ArrayList<>(List.of(
                source(0, TeamMessageSourceKind.REVIEW, review, false),
                source(1, TeamMessageSourceKind.RESULT, current, true),
                source(2, TeamMessageSourceKind.REVIEW, previous, false),
                source(3, TeamMessageSourceKind.RESULT, earlier, false)));
        sources.addAll(List.of(more));
        var post = new TeamPost(
                WORKSPACE,
                team,
                review,
                requestId,
                TeamMessageKind.REVIEW_FEEDBACK,
                new TeamPost.Composed("The route has no fallback."),
                sources);
        return new Outcome.TeamReviewed(
                new ReviewDecision(ReviewOutcome.NOT_RUN, ReviewOutcome.NOTHING_TO_SAY), post);
    }

    private static TeamPost.Source source(int ordinal, TeamMessageSourceKind kind, UUID id, boolean cited) {
        return new TeamPost.Source(ordinal, kind, id, "1", SEALED, cited, null);
    }

    private static SealedTeamResult row(UUID result) {
        var snapshot = mock(AdmittedResultSnapshot.class);
        when(snapshot.id()).thenReturn(result);
        var candidate = mock(ResultCandidate.class);
        when(candidate.practiceId()).thenReturn(PRACTICE);
        when(snapshot.candidate()).thenReturn(candidate);
        return new SealedTeamResult(snapshot, null, 70, UUID.randomUUID(), SEALED, Map.of(), List.of());
    }
}
