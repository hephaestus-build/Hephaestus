package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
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
import de.tum.cit.aet.hephaestus.reviews.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

/**
 * Why a claim refuses its job, or starts it only to withhold what is open. {@link ReviewJobPolicyIntegrationTest} shows
 * the claim on the job's and the run's rows, with one refusal and one withholding claim.
 */
class ReviewJobClaimServiceTest extends BaseUnitTest {

    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final ReviewMemberAiPolicy policy = mock(ReviewMemberAiPolicy.class);
    private final ReviewMethodVerifier methods = mock(ReviewMethodVerifier.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final ReviewStart reviewStart = mock(ReviewStart.class);
    private final RunModelBudgets budgets = mock(RunModelBudgets.class);
    private final RunModelAdmission models = mock(RunModelAdmission.class);
    private final ReviewPoolAdmission poolAdmission = mock(ReviewPoolAdmission.class);
    private final AgentRuns runs = mock(AgentRuns.class);
    private final ReviewRunKind reviewRuns = mock(ReviewRunKind.class);
    private final AgentCapacityProperties capacity = mock(AgentCapacityProperties.class);
    private final FrozenRunModel frozen = mock(FrozenRunModel.class);
    private final ModelRoute route = mock(ModelRoute.class);
    private final ReviewJob job = RuntimeReviewTestData.job();
    private final AgentRunFence fence =
            new AgentRunFence(job.getRunId(), job.getWorkspaceId(), ReviewRunKind.epoch(job.getAttempt()));

    /** A job that nothing refuses: each test takes one permission away. */
    @BeforeEach
    void setUp() {
        when(jobs.lockParentForQueuedClaim(fence.runId())).thenReturn(Optional.of(job.getReviewId()));
        when(jobs.lockQueuedByRun(fence.runId(), fence.workspaceId())).thenReturn(Optional.of(job));
        when(assignments.load(job)).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        when(policy.permitsReview(eq(job), any())).thenReturn(true);
        when(policy.route(eq(job), any())).thenReturn(Optional.of(route));
        when(budgets.verdict(anyLong(), any())).thenReturn(LlmBudgetBlockReason.NONE);
        when(models.readmit(eq(route), any())).thenReturn(Optional.of(frozen));
        when(models.read(any())).thenReturn(frozen);
        when(models.withSessionLimit(any(), anyInt())).thenReturn(job.getConfigSnapshot());
        when(poolAdmission.claim(any(), eq(job), eq(fence))).thenReturn(new ReviewPoolAdmission.Claim(1, 1));
        when(poolAdmission.poolLabel(1)).thenReturn("shared");
        when(reviewStart.start(job.getWorkspaceId(), job.getReviewId())).thenReturn(true);
        when(reviewStart.compose(job.getWorkspaceId(), job.getReviewId())).thenReturn(true);
        when(reviewRuns.composes(job)).thenReturn(true);
        when(runs.capacity()).thenReturn(capacity);
        when(runs.end(eq(fence), any())).thenReturn(AgentRuns.EndOutcome.ENDED);
        when(frozen.json()).thenReturn(job.getConfigSnapshot());
    }

    @Test
    void shouldStartAJobThatNothingRefuses() {
        assertThat(claim())
                .hasValueSatisfying(
                        claimed -> assertThat(claimed.withholdOnly()).isNull());
        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
    }

    @ParameterizedTest
    @CsvSource({
        "CANCELLED, CANCELLED_BY_REQUESTER",
        "REPLACED, REPLACED",
        "SOURCES_MOVED, SOURCES_MOVED",
        "STALE_ROLLOUT_REVISION, STALE_ROLLOUT_REVISION",
        "CANCELLED_BY_ADMIN, REVIEW_ENDED"
    })
    void shouldCancelTheJobWithItsParentsStopWhenItsParentEndedBeforeTheClaim(
            ReviewStopReason stop, ReviewJobCancellationReason expected) {
        when(reviewStart.start(job.getWorkspaceId(), job.getReviewId())).thenReturn(false);
        when(reviewStart.stopReason(job.getWorkspaceId(), job.getReviewId())).thenReturn(stop);

        assertCancelled(expected);
    }

    /** Nothing was erased: a source of a kind that no owner attributes cancels the claim with its own reason. */
    @Test
    void shouldCancelAClaimAsAttributionUnknownWhenNoOwnerAttributesASourceKind() {
        when(policy.suppressedAssignment(eq(job), any()))
                .thenReturn(ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN);

        assertCancelled(ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN);
    }

    /**
     * No model is bound to the job. The AI choice of a person of the job names itself when it keeps every ready model from
     * the job; otherwise the model is unavailable.
     */
    @ParameterizedTest
    @CsvSource({"true, MEMBER_AI_DECLINED", "false, MODEL_UNAVAILABLE"})
    void shouldCancelAQueuedJobWithoutAModelForTheChoiceOnlyWhenTheChoiceExplainsIt(
            boolean choiceExcludes, ReviewJobCancellationReason expected) {
        if (choiceExcludes) {
            when(policy.choiceExcludesEveryReadyModel(eq(job), any())).thenReturn(true);
        } else {
            when(policy.route(eq(job), any())).thenReturn(Optional.empty());
        }

        assertCancelled(expected);
        if (choiceExcludes)
            assertThat(job.getErrorMessage()).isEqualTo("The AI choice of a person of this review does not allow it.");
    }

    @Test
    void shouldCancelAQueuedJobAsModelUnavailableWhenItsPinnedMethodNoLongerMatchesItsModel() {
        doThrow(new ReviewJobStateConflictException(
                        "The configured model or judgment options changed after the review was pinned"))
                .when(methods)
                .require(any(), eq("review"), eq(route));

        assertCancelled(ReviewJobCancellationReason.MODEL_UNAVAILABLE);
    }

    /**
     * An admitted composition, and a job with staged results, start only to withhold what is open, with the cause that
     * stopped them. Team work names the team rule, never one member's choice.
     */
    @ParameterizedTest
    @CsvSource({
        "true,  TEAM_RULE,         TEAM_AI_NOT_PERMITTED",
        "true,  CHOICE,            NO_AI",
        "true,  CHOICE_OF_MODELS,  NO_AI",
        "true,  NO_MODEL,          MODEL_UNAVAILABLE",
        "false, NO_MODEL,          MODEL_UNAVAILABLE"
    })
    void shouldWithholdOnlyWithTheCauseThatStoppedAdmittedOrStagedWork(
            boolean composing, String cause, CompositionStop expected) {
        if (composing) {
            RuntimeJobTestData.attempt(job, 1);
            job.setAdmissionAttempt(0);
            job.setAdmissionDigest("a".repeat(64));
        } else {
            when(assignments.hasStaged(job)).thenReturn(true);
        }
        switch (cause) {
            case "TEAM_RULE" ->
                when(policy.refusesTeamWork(job.getWorkspaceId(), job.getReviewId()))
                        .thenReturn(true);
            case "CHOICE" -> when(policy.permitsReview(eq(job), any())).thenReturn(false);
            case "CHOICE_OF_MODELS" ->
                when(policy.choiceExcludesEveryReadyModel(eq(job), any())).thenReturn(true);
            default -> when(policy.route(eq(job), any())).thenReturn(Optional.empty());
        }

        assertThat(claim())
                .hasValueSatisfying(
                        claimed -> assertThat(claimed.withholdOnly()).isEqualTo(expected));
        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
    }

    /** As a job with staged results ends for No AI, so that its state does not tell which choice it was. */
    @Test
    void shouldCancelAJobWithStagedResultsWhoseAiChoiceKeepsEveryReadyModelFromIt() {
        when(assignments.hasStaged(job)).thenReturn(true);
        when(policy.choiceExcludesEveryReadyModel(eq(job), any())).thenReturn(true);

        assertCancelled(ReviewJobCancellationReason.MEMBER_AI_DECLINED);
    }

    private void assertCancelled(ReviewJobCancellationReason expected) {
        assertThat(claim()).isEmpty();
        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(job.getCancellationReason()).isEqualTo(expected);
        assertThat(job.getStartedAt()).isNull();
        verify(jobs).save(job);
        verify(runs).end(fence, AgentRunStopReason.CANCELLED);
    }

    private Optional<ReviewJobClaimService.ClaimResult> claim() {
        return new ReviewJobClaimService(
                        jobs,
                        policy,
                        methods,
                        assignments,
                        new JsonMapper(),
                        reviewStart,
                        budgets,
                        models,
                        new ReviewJobTelemetry(new SimpleMeterRegistry(), Tracer.NOOP),
                        poolAdmission,
                        runs,
                        reviewRuns)
                .claimLeased(fence);
    }
}
