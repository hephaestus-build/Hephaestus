package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppression;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ReviewMemberAiPolicyTest extends BaseUnitTest {
    private static final long REQUESTER = 9L;

    @Test
    void shouldUseTheFrozenDeveloperInsteadOfTheRequester() {
        var preferences = mock(MemberAiPreferences.class);
        var removals = mock(Removals.class);
        var sources = noSourceSuppression();
        var job = RuntimeReviewTestData.job();
        var assigned = List.of(RuntimeReviewTestData.assignment(5L, null));
        when(preferences.forDeveloper(5L)).thenReturn(new MemberAiPreferences.Decision(AiChoice.IN_HOUSE_ONLY));
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                preferences,
                removals,
                sources,
                mock(ReviewJobAssignments.class),
                (workspaceId, reviewId) -> true,
                mock(BoardReviewRequesters.class));
        assertThat(policy.permitsAi(1L, job.getReviewId(), assigned)).isTrue();
        assertThat(policy.suppressedAssignment(1L, job.getReviewId(), assigned)).isNull();
        when(removals.removedAccounts(Set.of(5L))).thenReturn(Set.of(5L));
        assertThat(policy.suppressedAssignment(1L, job.getReviewId(), assigned))
                .isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
    }

    /**
     * The claim records why it cancels: a restricted person's source is an erasure. A source of a kind that no owner
     * attributes is not, because nothing was erased.
     */
    @Test
    void shouldNameTheCauseOfASuppressedSourceForTheClaim() {
        var removals = mock(Removals.class);
        var sources = noSourceSuppression();
        var job = RuntimeReviewTestData.job();
        var assigned = List.of(RuntimeReviewTestData.assignment(null, null));
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                mock(MemberAiPreferences.class),
                removals,
                sources,
                mock(ReviewJobAssignments.class),
                (workspaceId, reviewId) -> true,
                mock(BoardReviewRequesters.class));

        assertThat(policy.suppressedAssignment(job.getWorkspaceId(), job.getReviewId(), assigned))
                .isNull();
        when(sources.document(RuntimeReviewTestData.ITEM)).thenReturn(SourceSuppression.PERSON_RESTRICTED);
        assertThat(policy.suppressedAssignment(job.getWorkspaceId(), job.getReviewId(), assigned))
                .isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
        when(sources.document(RuntimeReviewTestData.ITEM)).thenReturn(SourceSuppression.ATTRIBUTION_UNKNOWN);
        assertThat(policy.suppressedAssignment(job.getWorkspaceId(), job.getReviewId(), assigned))
                .isEqualTo(ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN);
    }

    /**
     * One job's assignments name a source that no owner attributes and a restricted person. The job records the erasure
     * in either order, because it is the stronger cause.
     */
    @Test
    void shouldRecordTheErasureWhenTheSameJobAlsoHasAnUnattributedSource() {
        var removals = mock(Removals.class);
        var sources = noSourceSuppression();
        var job = RuntimeReviewTestData.job();
        var unattributed = RuntimeReviewTestData.assignment(null, null);
        var restricted = RuntimeReviewTestData.assignment(5L, null);
        // Lenient, because the policy asks about the people first and then reads no source.
        lenient().when(sources.document(RuntimeReviewTestData.ITEM)).thenReturn(SourceSuppression.ATTRIBUTION_UNKNOWN);
        when(removals.removedAccounts(Set.of(5L))).thenReturn(Set.of(5L));
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                mock(MemberAiPreferences.class),
                removals,
                sources,
                mock(ReviewJobAssignments.class),
                (workspaceId, reviewId) -> true,
                mock(BoardReviewRequesters.class));

        assertThat(policy.suppressedAssignment(
                        job.getWorkspaceId(), job.getReviewId(), List.of(unattributed, restricted)))
                .isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
        assertThat(policy.suppressedAssignment(
                        job.getWorkspaceId(), job.getReviewId(), List.of(restricted, unattributed)))
                .isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
    }

    @Test
    void shouldBindNoModelForAssignmentsWhoseSourceIsSuppressed() {
        var routing = mock(RunModelRoutes.class);
        var assignments = mock(ReviewJobAssignments.class);
        var removals = mock(Removals.class);
        var sources = noSourceSuppression();
        var job = RuntimeReviewTestData.job();
        var selected = job.getInput().assignments();
        when(assignments.load(anyLong(), any(), any()))
                .thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        var policy = new ReviewMemberAiPolicy(
                routing,
                mock(MemberAiPreferences.class),
                removals,
                sources,
                assignments,
                (workspaceId, reviewId) -> true,
                mock(BoardReviewRequesters.class));

        when(sources.document(RuntimeReviewTestData.ITEM)).thenReturn(SourceSuppression.ATTRIBUTION_UNKNOWN);
        assertThat(policy.route(1, job.getReviewId(), selected)).isEmpty();
        when(sources.document(RuntimeReviewTestData.ITEM)).thenReturn(SourceSuppression.PERSON_RESTRICTED);
        assertThat(policy.route(1, job.getReviewId(), selected)).isEmpty();
        verifyNoInteractions(routing);
    }

    @Test
    void shouldBindNoModelForBoardWorkThatTheBoardSwitchRefuses() {
        var routing = mock(RunModelRoutes.class);
        var assignments = mock(ReviewJobAssignments.class);
        var job = RuntimeReviewTestData.job();
        var policy = new ReviewMemberAiPolicy(
                routing,
                mock(MemberAiPreferences.class),
                mock(Removals.class),
                noSourceSuppression(),
                assignments,
                (workspaceId, reviewId) -> false,
                mock(BoardReviewRequesters.class));

        assertThat(policy.route(1, job.getReviewId(), job.getInput().assignments()))
                .isEmpty();
        verifyNoInteractions(routing, assignments);
    }

    /**
     * P2 row 10: in a workspace with board reviews on, a member who declined AI does not stop board work. A board
     * names no developer, so no member choice is read for it. The same member's choice still refuses a review of their
     * own work.
     */
    @Test
    void shouldLetAMembersNoAiStopTheirOwnWorkButNotBoardWork() {
        var preferences = mock(MemberAiPreferences.class);
        when(preferences.forDeveloper(anyLong())).thenReturn(new MemberAiPreferences.Decision(AiChoice.NO_AI));
        var review = RuntimeReviewTestData.job().getReviewId();
        var board = List.of(RuntimeReviewTestData.assignment(null, null));
        var own = List.of(RuntimeReviewTestData.assignment(5L, null));
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                preferences,
                mock(Removals.class),
                noSourceSuppression(),
                mock(ReviewJobAssignments.class),
                (workspaceId, reviewId) -> true,
                mock(BoardReviewRequesters.class));

        assertThat(policy.permitsAi(1L, review, board)).isTrue();
        assertThat(policy.permitsAi(1L, review, own)).isFalse();
    }

    @Test
    void shouldNameABoardSwitchThatCannotBeRead() {
        var job = RuntimeReviewTestData.job();
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                mock(MemberAiPreferences.class),
                mock(Removals.class),
                noSourceSuppression(),
                mock(ReviewJobAssignments.class),
                (workspaceId, reviewId) -> {
                    throw new IllegalStateException("read failed");
                },
                mock(BoardReviewRequesters.class));

        assertThatThrownBy(() -> policy.permitsSharedWork(1L, job.getReviewId()))
                .isInstanceOf(ReviewMemberAiPolicy.BoardSwitchUnreadable.class)
                .hasCauseInstanceOf(IllegalStateException.class);
    }

    /** A private review: its results name nobody, and its requester's own choice decides. */
    @Test
    void shouldObeyTheRequestersChoiceInAPrivateReviewWhoseResultsNameNobody() {
        var preferences = mock(MemberAiPreferences.class);
        var job = RuntimeReviewTestData.job();
        var assigned = List.of(RuntimeReviewTestData.assignment(null, null));
        when(preferences.forDeveloper(REQUESTER)).thenReturn(new MemberAiPreferences.Decision(AiChoice.IN_HOUSE_ONLY));
        var policy = privateReview(preferences, mock(Removals.class), true);

        assertThat(policy.modelsOfRequester(1L, job.getReviewId())).containsExactly(DataHandlingTier.IN_HOUSE);
        assertThat(policy.permitsAi(1L, job.getReviewId(), assigned)).isTrue();

        when(preferences.forDeveloper(REQUESTER)).thenReturn(new MemberAiPreferences.Decision(AiChoice.NO_AI));
        assertThat(policy.modelsOfRequester(1L, job.getReviewId())).isEmpty();
        assertThat(policy.permitsAi(1L, job.getReviewId(), assigned)).isFalse();
    }

    @Test
    void shouldStopAPrivateReviewWhoseRequesterLeftOrIsUnderErasure() {
        var preferences = mock(MemberAiPreferences.class);
        lenient()
                .when(preferences.forDeveloper(REQUESTER))
                .thenReturn(new MemberAiPreferences.Decision(AiChoice.CLOUD));
        var job = RuntimeReviewTestData.job();
        var assigned = List.of(RuntimeReviewTestData.assignment(null, null));
        var removals = mock(Removals.class);
        var member = privateReview(preferences, removals, true);
        var left = privateReview(preferences, removals, false);

        assertThat(member.permitsAi(1L, job.getReviewId(), assigned)).isTrue();
        assertThat(member.requesterLeft(job.getWorkspaceId(), job.getReviewId()))
                .isFalse();
        assertThat(left.permitsAi(1L, job.getReviewId(), assigned)).isFalse();
        assertThat(left.requesterLeft(job.getWorkspaceId(), job.getReviewId())).isTrue();

        // Lenient, because the policy also asks about the developers of the work, and this work has none.
        lenient().when(removals.removedAccounts(Set.of(REQUESTER))).thenReturn(Set.of(REQUESTER));
        assertThat(member.permitsAi(1L, job.getReviewId(), assigned)).isFalse();
        assertThat(member.suppressedAssignment(job.getWorkspaceId(), job.getReviewId(), assigned))
                .isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
    }

    private static ReviewMemberAiPolicy privateReview(
            MemberAiPreferences preferences, Removals removals, boolean current) {
        var requesters = mock(BoardReviewRequesters.class);
        lenient()
                .when(requesters.requesterOf(anyLong(), any()))
                .thenReturn(Optional.of(new BoardReviewRequesters.Requester(REQUESTER, current)));
        return new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                preferences,
                removals,
                noSourceSuppression(),
                mock(ReviewJobAssignments.class),
                (workspaceId, reviewId) -> true,
                requesters);
    }

    /** The source question, answered with no suppression until a test says so. */
    private static SourceSuppressions noSourceSuppression() {
        var sources = mock(SourceSuppressions.class);
        lenient().when(sources.document(RuntimeReviewTestData.ITEM)).thenReturn(SourceSuppression.NONE);
        return sources;
    }
}
