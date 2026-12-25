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
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModel;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppression;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReviewMemberAiPolicyTest extends BaseUnitTest {
    @Test
    void shouldUseTheFrozenDeveloperInsteadOfTheRequester() {
        var assignments = mock(ReviewJobAssignments.class);
        var preferences = mock(MemberAiPreferences.class);
        var suppression = mock(PersonProcessingSuppression.class);
        var sources = noSourceSuppression();
        var job = RuntimeReviewTestData.job();
        when(assignments.load(job)).thenReturn(List.of(RuntimeReviewTestData.assignment(5L, null)));
        when(preferences.forDeveloper(5L)).thenReturn(new MemberAiPreferences.Decision(AiChoice.IN_HOUSE_ONLY));
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                mock(RunModelAdmission.class),
                preferences,
                suppression,
                sources,
                assignments,
                (workspaceId, reviewId) -> true);
        assertThat(policy.permitsReview(job)).isTrue();
        when(suppression.isAccountSuppressed(5)).thenReturn(true);
        assertThat(policy.permitsReview(job)).isFalse();
    }

    @Test
    void shouldApplySourceSuppressionEvenWhenNobodyIsTheDeveloper() {
        var assignments = mock(ReviewJobAssignments.class);
        var suppression = mock(PersonProcessingSuppression.class);
        var sources = noSourceSuppression();
        var job = RuntimeReviewTestData.job();
        when(assignments.load(job)).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        when(sources.cause(1, "docs.document", 20)).thenReturn(SourceSuppression.PERSON_RESTRICTED);
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                mock(RunModelAdmission.class),
                mock(MemberAiPreferences.class),
                suppression,
                sources,
                assignments,
                (workspaceId, reviewId) -> true);
        assertThat(policy.permitsReview(job)).isFalse();
    }

    /**
     * The claim records why it cancels: a restricted person's source is an erasure. A source of a kind that no owner
     * attributes is not, because nothing was erased.
     */
    @Test
    void shouldNameTheCauseOfASuppressedSourceForTheClaim() {
        var suppression = mock(PersonProcessingSuppression.class);
        var sources = noSourceSuppression();
        var job = RuntimeReviewTestData.job();
        var assigned = List.of(RuntimeReviewTestData.assignment(null, null));
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                mock(RunModelAdmission.class),
                mock(MemberAiPreferences.class),
                suppression,
                sources,
                mock(ReviewJobAssignments.class),
                (workspaceId, reviewId) -> true);

        assertThat(policy.suppressedAssignment(job, assigned)).isNull();
        when(sources.cause(1, "docs.document", 20)).thenReturn(SourceSuppression.PERSON_RESTRICTED);
        assertThat(policy.suppressedAssignment(job, assigned))
                .isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
        when(sources.cause(1, "docs.document", 20)).thenReturn(SourceSuppression.ATTRIBUTION_UNKNOWN);
        assertThat(policy.suppressedAssignment(job, assigned))
                .isEqualTo(ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN);
        assertThat(policy.permitsReview(job, assigned)).isFalse();
    }

    /**
     * One job's assignments name a source that no owner attributes and a restricted person. The job records the erasure
     * in either order, because it is the stronger cause.
     */
    @Test
    void shouldRecordTheErasureWhenTheSameJobAlsoHasAnUnattributedSource() {
        var suppression = mock(PersonProcessingSuppression.class);
        var sources = noSourceSuppression();
        var job = RuntimeReviewTestData.job();
        var unattributed = RuntimeReviewTestData.assignment(null, null);
        var restricted = RuntimeReviewTestData.assignment(5L, null);
        when(sources.cause(1, "docs.document", 20)).thenReturn(SourceSuppression.ATTRIBUTION_UNKNOWN);
        when(suppression.isAccountSuppressed(5L)).thenReturn(true);
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                mock(RunModelAdmission.class),
                mock(MemberAiPreferences.class),
                suppression,
                sources,
                mock(ReviewJobAssignments.class),
                (workspaceId, reviewId) -> true);

        assertThat(policy.suppressedAssignment(job, List.of(unattributed, restricted)))
                .isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
        assertThat(policy.suppressedAssignment(job, List.of(restricted, unattributed)))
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
        var suppression = mock(PersonProcessingSuppression.class);
        var sources = noSourceSuppression();
        var job = RuntimeReviewTestData.job();
        var selected = job.getInput().assignments();
        when(assignments.load(anyLong(), any(), any()))
                .thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        var policy = new ReviewMemberAiPolicy(
                routing,
                mock(RunModelAdmission.class),
                mock(MemberAiPreferences.class),
                suppression,
                sources,
                assignments,
                (workspaceId, reviewId) -> true);

        when(sources.cause(1, "docs.document", 20)).thenReturn(SourceSuppression.ATTRIBUTION_UNKNOWN);
        assertThatThrownBy(() -> policy.route(1, job.getReviewId(), selected))
                .isInstanceOf(ReviewMemberAiPolicy.SourceAttributionUnknown.class);
        when(sources.cause(1, "docs.document", 20)).thenReturn(SourceSuppression.PERSON_RESTRICTED);
        assertThat(policy.route(1, job.getReviewId(), selected)).isEmpty();
        verifyNoInteractions(routing);
    }

    @Test
    void shouldSuppressAJobUnderErasureBeforeItReadsItsAssignments() {
        var assignments = mock(ReviewJobAssignments.class);
        var suppression = mock(PersonProcessingSuppression.class);
        var sources = noSourceSuppression();
        var job = RuntimeReviewTestData.job();
        when(suppression.isReviewJobSuppressed(job.getId())).thenReturn(true);
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                mock(RunModelAdmission.class),
                mock(MemberAiPreferences.class),
                suppression,
                sources,
                assignments,
                (workspaceId, reviewId) -> true);

        assertThat(policy.isJobSuppressed(job)).isTrue();
        assertThat(policy.permitsReview(job)).isFalse();
        assertThat(policy.allows(RuntimeJobTestData.call(job), ModelTarget.NONE))
                .isFalse();
        // Erasure can remove the job's review before the job itself, and then its assignments cannot be read.
        verifyNoInteractions(assignments);
    }

    /** #5527 row 3: no binding, at a claim or for a scan's next file, serves team work that no team AI rule permits. */
    @Test
    void shouldBindNoModelForTeamWorkThatNoTeamAiRulePermits() {
        var routing = mock(RunModelRoutes.class);
        var assignments = mock(ReviewJobAssignments.class);
        var job = RuntimeReviewTestData.job();
        when(assignments.load(job)).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        var policy = new ReviewMemberAiPolicy(
                routing,
                mock(RunModelAdmission.class),
                mock(MemberAiPreferences.class),
                mock(PersonProcessingSuppression.class),
                noSourceSuppression(),
                assignments,
                (workspaceId, reviewId) -> false);

        assertThat(policy.route(job)).isEmpty();
        assertThat(policy.route(
                        job.getWorkspaceId(), job.getReviewId(), job.getInput().assignments()))
                .isEmpty();
        verifyNoInteractions(routing);
    }

    /**
     * P2 row 10: in a workspace whose team mentor is on, a member who declined AI does not stop team work. A team item
     * names no developer, so no member choice is read for it. The same member's choice still refuses a review of their
     * own work.
     */
    @Test
    void shouldLetAMembersNoAiStopTheirOwnWorkButNotTheTeamsWork() {
        var assignments = mock(ReviewJobAssignments.class);
        var preferences = mock(MemberAiPreferences.class);
        when(preferences.forDeveloper(anyLong())).thenReturn(new MemberAiPreferences.Decision(AiChoice.NO_AI));
        var team = RuntimeReviewTestData.job();
        when(assignments.load(team)).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        var own = RuntimeReviewTestData.job();
        when(assignments.load(own)).thenReturn(List.of(RuntimeReviewTestData.assignment(5L, null)));
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                mock(RunModelAdmission.class),
                preferences,
                mock(PersonProcessingSuppression.class),
                noSourceSuppression(),
                assignments,
                (workspaceId, reviewId) -> true);

        assertThat(policy.permitsReview(team)).isTrue();
        assertThat(policy.refusesTeamWork(team.getWorkspaceId(), team.getReviewId()))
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
                mock(PersonProcessingSuppression.class),
                noSourceSuppression(),
                mock(ReviewJobAssignments.class),
                (workspaceId, reviewId) -> {
                    throw new IllegalStateException("read failed");
                });

        assertThatThrownBy(() -> policy.route(
                        job.getWorkspaceId(), job.getReviewId(), job.getInput().assignments()))
                .isInstanceOf(ReviewMemberAiPolicy.TeamAiRuleUnreadable.class)
                .hasCauseInstanceOf(IllegalStateException.class);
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
                mock(PersonProcessingSuppression.class),
                noSourceSuppression(),
                mock(ReviewJobAssignments.class),
                (workspaceId, reviewId) -> true);

        assertThat(policy.choiceExcludesModel(job, 5L))
                .as("the model serves nobody")
                .isFalse();
        assertThat(policy.choiceExcludesModel(job, 5L)).isTrue();
        assertThat(policy.choiceExcludesModel(job, 6L)).isFalse();
    }

    /** The source question, answered with no suppression until a test says so. */
    private static SourceSuppressions noSourceSuppression() {
        var sources = mock(SourceSuppressions.class);
        lenient().when(sources.cause(anyLong(), any(), anyLong())).thenReturn(SourceSuppression.NONE);
        return sources;
    }
}
