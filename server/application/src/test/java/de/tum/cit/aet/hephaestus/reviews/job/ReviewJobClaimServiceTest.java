package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModel;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Later;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.May;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Never;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Why;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.EndReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.node.JsonNodeFactory;

/** What the claim of a queued review does with each answer to whether the review may start. */
class ReviewJobClaimServiceTest extends BaseUnitTest {
    private static final May MAY = new May(EnumSet.allOf(DataHandlingTier.class));

    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final ReviewMemberAiPolicy policy = mock(ReviewMemberAiPolicy.class);
    private final ReviewPermission permission = mock(ReviewPermission.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final ReviewStart starts = mock(ReviewStart.class);
    private final RunModelBudgets budgets = mock(RunModelBudgets.class);
    private final RunModelAdmission models = mock(RunModelAdmission.class);
    private final ReviewPoolAdmission pools = mock(ReviewPoolAdmission.class);
    private final AgentRuns runs = mock(AgentRuns.class);
    private final ReviewRunKind reviewRuns = mock(ReviewRunKind.class);
    private final ReviewJob job = RuntimeReviewTestData.job();
    private final AgentRunFence fence = new AgentRunFence(job.getRunId(), job.getWorkspaceId(), 2);
    private final ReviewJobClaimService claims = new ReviewJobClaimService(
            jobs,
            policy,
            permission,
            mock(ReviewMethodVerifier.class),
            assignments,
            starts,
            budgets,
            models,
            mock(ReviewJobTelemetry.class),
            pools,
            runs,
            reviewRuns);

    @BeforeEach
    void readyToStart() {
        var capacity = mock(AgentCapacityProperties.class);
        lenient().when(capacity.reviewRetries()).thenReturn(5);
        lenient().when(runs.capacity()).thenReturn(capacity);
        lenient().when(runs.requireFacts(job.run())).thenReturn(RuntimeJobTestData.facts(job, 0));
        when(jobs.lockParentForQueuedClaim(job.getRunId())).thenReturn(Optional.of(job.getReviewId()));
        when(jobs.lockQueuedByRun(fence)).thenReturn(Optional.of(job));
        lenient().when(assignments.load(job)).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        lenient().when(policy.route(eq(job), any())).thenReturn(Optional.of(mock(ModelRoute.class)));
        lenient().when(budgets.verdict(anyLong(), any())).thenReturn(LlmBudgetBlockReason.NONE);
        var model = mock(FrozenRunModel.class);
        lenient().when(model.json()).thenReturn(job.getConfigSnapshot());
        lenient().when(models.readmit(any(), any())).thenReturn(Optional.of(model));
        lenient().when(models.withSessionLimit(any(), anyInt())).thenReturn(job.getConfigSnapshot());
        lenient().when(pools.claim(any(), any(), any())).thenReturn(new ReviewPoolAdmission.Claim(1, 1));
        lenient().when(starts.start(job.getWorkspaceId(), job.getReviewId())).thenReturn(true);
        lenient().when(permission.askBeforeClaim(job.run())).thenReturn(MAY);
        lenient().when(permission.askHeld(job.run())).thenReturn(MAY);
    }

    /** The rows of the people are held from right before the start, after the claim's place in the model pool. */
    @Test
    void shouldAskAgainRightBeforeTheStart() {
        assertThat(claims.claimLeased(fence)).isPresent();

        var order = inOrder(pools, permission, starts);
        order.verify(pools).claim(any(), any(), any());
        order.verify(permission).askHeld(job.run());
        order.verify(starts).start(job.getWorkspaceId(), job.getReviewId());
    }

    /** An admin pauses the workspace between the offer of the run and its claim. */
    @ParameterizedTest
    @EnumSource(WaitReason.class)
    void shouldPutAReviewBackWithoutASpentRetryWhileItMayNotStartYet(WaitReason reason) {
        when(permission.askBeforeClaim(job.run())).thenReturn(new Later(reason));

        assertThat(claims.claimLeased(fence)).isEmpty();

        assertWaits();
        verifyNoInteractions(budgets, pools);
    }

    @Test
    void shouldPutAReviewBackWhoseAnswerChangedDuringItsClaim() {
        when(permission.askHeld(job.run())).thenReturn(new Never(Why.AI_CHOICE, null));

        assertThat(claims.claimLeased(fence)).isEmpty();

        assertWaits();
    }

    @Test
    void shouldStartProgramsWithoutAPoolEvenWhenAModelIsNowAssigned() {
        job.setConfigSnapshot(ReviewJob.programConfig());
        when(assignments.load(job))
                .thenReturn(List.of(
                        RuntimeReviewTestData.assignment(null, null, new ReviewMethod(1, "b".repeat(64), List.of()))));
        assertThat(claims.claimLeased(fence)).isPresent();
        verifyNoInteractions(pools, models);
        verify(policy, never()).route(eq(job), any());
        verifyNoInteractions(budgets);
        assertThat(job.getConfigSnapshot().path("timeoutSeconds").asInt()).isEqualTo(10800);
        assertThat(job.getConfigSnapshot().path("reviewSessionLimit").asInt(-1)).isZero();
        verify(permission).askHeld(job.run());
        assertThat(ReviewJob.withoutModel(job.getConfigSnapshot())).isTrue();
        assertThat(ReviewJob.withoutModel(job.getConfigSnapshot())).isTrue();
    }

    @Test
    void shouldWaitWhenTheReviewNeedsAModelAndThePoolIsFull() {
        when(pools.claim(any(), any(), any())).thenReturn(new ReviewPoolAdmission.Claim(1, 0));
        assertThat(claims.claimLeased(fence)).isEmpty();
        verify(runs).deferReviewForPool(fence);
        verify(starts, never()).start(anyLong(), any());
    }

    @Test
    void shouldAskNoPoolForAReviewWithoutOpenPractices() {
        job.setCallPoolId(7L);
        when(assignments.nothingOpen(eq(job), any())).thenReturn(true);

        assertThat(claims.claimLeased(fence)).isPresent();

        verifyNoInteractions(pools);
        verify(models).withSessionLimit(any(), eq(0));
        assertThat(job.getCallPoolId())
                .as("the place of an earlier attempt is given back")
                .isNull();
    }

    @Test
    void shouldNotStartAReviewWithoutOpenPracticesWhosePermissionEndedDuringItsClaim() {
        when(assignments.nothingOpen(eq(job), any())).thenReturn(true);
        when(permission.askHeld(job.run())).thenReturn(new Never(Why.AI_CHOICE, null));

        assertThat(claims.claimLeased(fence)).isEmpty();

        assertWaits();
    }

    @Test
    void shouldSealSavedObservationsIfTheAiChoiceChangedBeforeFeedback() {
        when(assignments.readyForFeedbackOnly(eq(job), any())).thenReturn(true);
        when(permission.askBeforeClaim(job.run())).thenReturn(new Never(Why.AI_CHOICE, null));

        assertThat(claims.claimLeased(fence)).isEmpty();

        verify(reviewRuns).sealSaved(job, fence, ReviewStopReason.MODEL_UNAVAILABLE);
        verify(runs).end(fence, AgentRunStopReason.COMPLETED);
        verifyNoInteractions(budgets, pools, models);
    }

    @Test
    void shouldSealSavedObservationsIfTheBudgetWasSpentBeforeFeedback() {
        var snapshot = JsonNodeFactory.instance.objectNode();
        snapshot.putObject("model");
        job.setConfigSnapshot(snapshot);
        when(assignments.readyToSeal(eq(job), any())).thenReturn(true);
        when(assignments.readyForFeedbackOnly(eq(job), any())).thenReturn(true);
        when(assignments.hasSavedResults(job)).thenReturn(true);
        when(assignments.nothingOpen(eq(job), any())).thenReturn(true);
        when(budgets.verdict(anyLong(), any())).thenReturn(LlmBudgetBlockReason.EXHAUSTED);

        assertThat(claims.claimLeased(fence)).isEmpty();

        verify(reviewRuns).sealSaved(job, fence, ReviewStopReason.BUDGET);
        verify(runs).end(fence, AgentRunStopReason.COMPLETED);
        verifyNoInteractions(pools, models);
    }

    @Test
    void shouldGiveTheRetryLimitAsTheCauseWhenSavedObservationsCanBeSealed() {
        when(runs.requireFacts(job.run())).thenReturn(RuntimeJobTestData.facts(job, 6));
        when(assignments.hasSavedResults(job)).thenReturn(true);
        when(assignments.readyForFeedbackOnly(eq(job), any())).thenReturn(true);

        assertThat(claims.claimLeased(fence)).isEmpty();

        verify(reviewRuns).sealSaved(job, fence, ReviewStopReason.TIMED_OUT);
        verify(runs).end(fence, AgentRunStopReason.COMPLETED);
        verifyNoInteractions(budgets, pools, models);
    }

    @Test
    void shouldCancelOnErasureEvenIfTheMeasurementsWereSaved() {
        when(policy.isJobSuppressed(job)).thenReturn(true);
        lenient().when(assignments.load(job)).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        lenient().when(assignments.readyForFeedbackOnly(eq(job), any())).thenReturn(true);

        assertThat(claims.claimLeased(fence)).isEmpty();

        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(job.getCancellationReason()).isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
        verify(reviewRuns, never()).sealSaved(any(), any(), any());
        verifyNoInteractions(budgets, pools, models);
    }

    private void assertWaits() {
        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        verify(runs).defer(fence, AgentRuns.Deferral.LOCKED);
        verify(runs, never()).requeue(any(), any(), any(), any());
        verify(starts, never()).start(anyLong(), any());
    }

    @Test
    void shouldEndAReviewForAReasonThatEveryReaderMayLearn() {
        when(permission.askBeforeClaim(job.run())).thenReturn(new Never(Why.NOT_SERVED, EndReason.SWITCHED_OFF));

        assertThat(claims.claimLeased(fence)).isEmpty();

        verify(reviewRuns).refused(fence.run(), fence.epoch(), EndReason.SWITCHED_OFF);
        verify(runs).end(fence, AgentRunStopReason.AUTHORITY_CHANGED);
        verifyNoInteractions(starts);
    }

    @Test
    void shouldEndAReviewOfHiddenPeopleBeforeItSpendsAnything() {
        when(starts.endForHiddenPeople(job.getWorkspaceId(), job.getReviewId())).thenReturn(true);
        when(permission.askBeforeClaim(job.run())).thenReturn(new Never(Why.HIDDEN, EndReason.NOT_REVIEWED));

        assertThat(claims.claimLeased(fence)).isEmpty();

        verify(starts).endForHiddenPeople(job.getWorkspaceId(), job.getReviewId());
        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(job.getCancellationReason()).isEqualTo(ReviewJobCancellationReason.REVIEW_ENDED);
        verifyNoInteractions(budgets, pools);
    }

    /** A replaced review ends as replaced, so the newer review of the work answers for its practices. */
    @Test
    void shouldEndAReplacedReviewOfHiddenPeopleAsReplaced() {
        when(permission.askBeforeClaim(job.run())).thenReturn(new Never(Why.HIDDEN, EndReason.NOT_REVIEWED));
        when(starts.endIfUnwanted(job.getWorkspaceId(), job.getReviewId())).thenReturn(ReviewStopReason.REPLACED);

        assertThat(claims.claimLeased(fence)).isEmpty();

        verify(starts, never()).endForHiddenPeople(anyLong(), any());
        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(job.getCancellationReason())
                .isEqualTo(ReviewJobCancellationReason.forEndedReview(ReviewStopReason.REPLACED));
    }
}
