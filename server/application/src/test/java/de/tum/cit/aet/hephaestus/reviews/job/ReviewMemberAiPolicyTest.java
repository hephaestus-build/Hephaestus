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
import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModel;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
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
        var assignments = mock(ReviewJobAssignments.class);
        var preferences = mock(MemberAiPreferences.class);
        var removals = mock(Removals.class);
        var sources = noSourceSuppression();
        var job = RuntimeReviewTestData.job();
        when(assignments.load(job)).thenReturn(List.of(RuntimeReviewTestData.assignment(5L, null)));
        when(preferences.forDeveloper(5L)).thenReturn(new MemberAiPreferences.Decision(AiChoice.IN_HOUSE_ONLY));
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                mock(RunModelAdmission.class),
                preferences,
                removals,
                sources,
                assignments,
                (workspaceId, reviewId) -> true,
                mock(BoardReviewRequesters.class));
        assertThat(policy.permitsReview(job)).isTrue();
        when(removals.removedAccounts(Set.of(5L))).thenReturn(Set.of(5L));
        assertThat(policy.permitsReview(job)).isFalse();
    }

    @Test
    void shouldApplySourceSuppressionEvenWhenNobodyIsTheDeveloper() {
        var assignments = mock(ReviewJobAssignments.class);
        var removals = mock(Removals.class);
        var sources = noSourceSuppression();
        var job = RuntimeReviewTestData.job();
        when(assignments.load(job)).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        when(sources.document(RuntimeReviewTestData.ITEM)).thenReturn(SourceSuppression.PERSON_RESTRICTED);
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                mock(RunModelAdmission.class),
                mock(MemberAiPreferences.class),
                removals,
                sources,
                assignments,
                (workspaceId, reviewId) -> true,
                mock(BoardReviewRequesters.class));
        assertThat(policy.permitsReview(job)).isFalse();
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
                mock(RunModelAdmission.class),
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
        assertThat(policy.permitsReview(job, assigned)).isFalse();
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
                mock(RunModelAdmission.class),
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

    /**
     * A scan's next file whose source no owner attributes fails with that cause, so the scan does not record an
     * unavailable model. A file that names a restricted person still binds no model, as before.
     */
    @Test
    void shouldNameAnUnattributedSourceOfTheNextScanFile() {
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
                mock(RunModelAdmission.class),
                mock(MemberAiPreferences.class),
                removals,
                sources,
                assignments,
                (workspaceId, reviewId) -> true,
                mock(BoardReviewRequesters.class));

        when(sources.document(RuntimeReviewTestData.ITEM)).thenReturn(SourceSuppression.ATTRIBUTION_UNKNOWN);
        assertThatThrownBy(() -> policy.route(1, job.getReviewId(), selected))
                .isInstanceOf(ReviewMemberAiPolicy.SourceAttributionUnknown.class);
        when(sources.document(RuntimeReviewTestData.ITEM)).thenReturn(SourceSuppression.PERSON_RESTRICTED);
        assertThat(policy.route(1, job.getReviewId(), selected)).isEmpty();
        verifyNoInteractions(routing);
    }

    @Test
    void shouldSuppressAJobUnderErasureBeforeItReadsItsAssignments() {
        var assignments = mock(ReviewJobAssignments.class);
        var removals = mock(Removals.class);
        var sources = noSourceSuppression();
        var job = RuntimeReviewTestData.job();
        when(removals.held(Removals.Held.REVIEW_JOB, Set.of(job.getId()))).thenReturn(Set.of(job.getId()));
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                mock(RunModelAdmission.class),
                mock(MemberAiPreferences.class),
                removals,
                sources,
                assignments,
                (workspaceId, reviewId) -> true,
                mock(BoardReviewRequesters.class));

        assertThat(policy.isJobSuppressed(job)).isTrue();
        assertThat(policy.permitsReview(job)).isFalse();
        // Erasure can remove the job's review before the job itself, and then its assignments cannot be read.
        verifyNoInteractions(assignments);
    }

    /** #5527 row 3: no binding, at a claim or for a scan's next file, serves board work that the board switch refuses. */
    @Test
    void shouldBindNoModelForBoardWorkThatTheBoardSwitchRefuses() {
        var routing = mock(RunModelRoutes.class);
        var assignments = mock(ReviewJobAssignments.class);
        var job = RuntimeReviewTestData.job();
        when(assignments.load(job)).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        var policy = new ReviewMemberAiPolicy(
                routing,
                mock(RunModelAdmission.class),
                mock(MemberAiPreferences.class),
                mock(Removals.class),
                noSourceSuppression(),
                assignments,
                (workspaceId, reviewId) -> false,
                mock(BoardReviewRequesters.class));

        assertThat(policy.route(job)).isEmpty();
        assertThat(policy.route(
                        job.getWorkspaceId(), job.getReviewId(), job.getInput().assignments()))
                .isEmpty();
        verifyNoInteractions(routing);
    }

    /**
     * P2 row 10: in a workspace with board reviews on, a member who declined AI does not stop board work. A board
     * names no developer, so no member choice is read for it. The same member's choice still refuses a review of their
     * own work.
     */
    @Test
    void shouldLetAMembersNoAiStopTheirOwnWorkButNotBoardWork() {
        var assignments = mock(ReviewJobAssignments.class);
        var preferences = mock(MemberAiPreferences.class);
        when(preferences.forDeveloper(anyLong())).thenReturn(new MemberAiPreferences.Decision(AiChoice.NO_AI));
        var board = RuntimeReviewTestData.job();
        when(assignments.load(board)).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        var own = RuntimeReviewTestData.job();
        when(assignments.load(own)).thenReturn(List.of(RuntimeReviewTestData.assignment(5L, null)));
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                mock(RunModelAdmission.class),
                preferences,
                mock(Removals.class),
                noSourceSuppression(),
                assignments,
                (workspaceId, reviewId) -> true,
                mock(BoardReviewRequesters.class));

        assertThat(policy.permitsReview(board)).isTrue();
        assertThat(policy.refusesBoardReview(board.getWorkspaceId(), board.getReviewId()))
                .isFalse();
        assertThat(policy.permitsReview(own)).isFalse();
    }

    /** #5527 row 12: a rule that cannot be read inside a binding is no answer, so a scan can wait for it. */
    @Test
    void shouldNameARuleThatCannotBeReadInsideABinding() {
        var job = RuntimeReviewTestData.job();
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                mock(RunModelAdmission.class),
                mock(MemberAiPreferences.class),
                mock(Removals.class),
                noSourceSuppression(),
                mock(ReviewJobAssignments.class),
                (workspaceId, reviewId) -> {
                    throw new IllegalStateException("read failed");
                },
                mock(BoardReviewRequesters.class));

        assertThatThrownBy(() -> policy.route(
                        job.getWorkspaceId(), job.getReviewId(), job.getInput().assignments()))
                .isInstanceOf(ReviewMemberAiPolicy.BoardSwitchUnreadable.class)
                .hasCauseInstanceOf(IllegalStateException.class);
    }

    /**
     * A private review: its results name nobody, and its requester's full choice decides. The routing port answers for
     * the requester as for their conversation, and it is asked about nobody else.
     */
    @Test
    void shouldObeyTheRequestersChoiceInAPrivateReviewWhoseResultsNameNobody() {
        var model = new ModelTarget(UsageFundingSource.WORKSPACE, 3L, 4L, 1L);
        var route = new ModelRoute(1L, 2L, UsageFundingSource.WORKSPACE, DataHandlingTier.IN_HOUSE, model);
        var routing = mock(RunModelRoutes.class);
        var preferences = mock(MemberAiPreferences.class);
        var assignments = mock(ReviewJobAssignments.class);
        var job = RuntimeReviewTestData.job();
        var assigned = List.of(RuntimeReviewTestData.assignment(null, null));
        when(routing.allowsInReview(1L, null, model)).thenReturn(true);
        when(preferences.forDeveloper(REQUESTER)).thenReturn(new MemberAiPreferences.Decision(AiChoice.IN_HOUSE_ONLY));
        var policy = privateReview(routing, preferences, mock(Removals.class), assignments, true);

        assertThat(policy.route(job, assigned))
                .as("no model serves the requester")
                .isEmpty();
        assertThat(policy.modelsOfRequester(1L, job.getReviewId())).containsExactly(DataHandlingTier.IN_HOUSE);

        when(routing.route(1L, RunModelUse.PRACTICE_REVIEW, REQUESTER)).thenReturn(Optional.of(route));
        assertThat(policy.route(job, assigned)).contains(route);

        when(preferences.forDeveloper(REQUESTER)).thenReturn(new MemberAiPreferences.Decision(AiChoice.NO_AI));
        assertThat(policy.route(job, assigned)).as("No AI stops the review").isEmpty();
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
        var member = privateReview(
                mock(RunModelRoutes.class), preferences, removals, mock(ReviewJobAssignments.class), true);
        var left = privateReview(
                mock(RunModelRoutes.class), preferences, removals, mock(ReviewJobAssignments.class), false);

        assertThat(member.permitsReview(job, assigned)).isTrue();
        assertThat(member.requesterLeft(job.getWorkspaceId(), job.getReviewId()))
                .isFalse();
        assertThat(left.permitsReview(job, assigned)).isFalse();
        assertThat(left.requesterLeft(job.getWorkspaceId(), job.getReviewId())).isTrue();

        // Lenient, because the policy also asks about the developers of the work, and this work has none.
        lenient().when(removals.removedAccounts(Set.of(REQUESTER))).thenReturn(Set.of(REQUESTER));
        assertThat(member.permitsReview(job, assigned)).isFalse();
        assertThat(member.suppressedAssignment(job.getWorkspaceId(), job.getReviewId(), assigned))
                .isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
    }

    private static ReviewMemberAiPolicy privateReview(
            RunModelRoutes routing,
            MemberAiPreferences preferences,
            Removals removals,
            ReviewJobAssignments assignments,
            boolean current) {
        var requesters = mock(BoardReviewRequesters.class);
        lenient()
                .when(requesters.requesterOf(anyLong(), any()))
                .thenReturn(Optional.of(new BoardReviewRequesters.Requester(REQUESTER, current)));
        return new ReviewMemberAiPolicy(
                routing,
                mock(RunModelAdmission.class),
                preferences,
                removals,
                noSourceSuppression(),
                assignments,
                (workspaceId, reviewId) -> true,
                requesters);
    }

    /** Another ready model of the workspace does not help: the attempt calls the one that its claim froze. */
    @Test
    void shouldAskWhetherTheChoiceExcludesTheModelOfTheJobItself() {
        var job = RuntimeReviewTestData.job();
        var routing = mock(RunModelRoutes.class);
        var models = mock(RunModelAdmission.class);
        var frozen = mock(FrozenRunModel.class);
        var model = mock(ModelTarget.class);
        when(models.read(job.getConfigSnapshot())).thenReturn(frozen);
        when(frozen.target()).thenReturn(model);
        when(routing.allowsInReview(job.getWorkspaceId(), null, model)).thenReturn(false, true);
        lenient().when(routing.allowsInReview(job.getWorkspaceId(), 6L, model)).thenReturn(true);
        var policy = new ReviewMemberAiPolicy(
                routing,
                models,
                mock(MemberAiPreferences.class),
                mock(Removals.class),
                noSourceSuppression(),
                mock(ReviewJobAssignments.class),
                (workspaceId, reviewId) -> true,
                mock(BoardReviewRequesters.class));

        assertThat(policy.choiceExcludesModel(job, 5L))
                .as("the model serves nobody")
                .isFalse();
        assertThat(policy.choiceExcludesModel(job, 5L)).isTrue();
        assertThat(policy.choiceExcludesModel(job, 6L)).isFalse();
    }

    /** The source question, answered with no suppression until a test says so. */
    private static SourceSuppressions noSourceSuppression() {
        var sources = mock(SourceSuppressions.class);
        lenient().when(sources.document(RuntimeReviewTestData.ITEM)).thenReturn(SourceSuppression.NONE);
        return sources;
    }
}
