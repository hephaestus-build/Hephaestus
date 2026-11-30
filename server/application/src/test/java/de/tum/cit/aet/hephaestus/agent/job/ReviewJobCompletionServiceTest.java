package de.tum.cit.aet.hephaestus.agent.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.agent.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.practices.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewCancellationRequested;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewService;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.practices.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ReviewJobCompletionServiceTest extends BaseUnitTest {
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final ReviewAssignmentStore members = mock(ReviewAssignmentStore.class);
    private final ReviewService reviews = mock(ReviewService.class);
    /** The team AI rule's answer for the job's review; a personal review by default. */
    private TeamAiReviewCheck teamAi = (workspaceId, reviewId) -> true;

    private ReviewJobCompletionService service(ReviewJob job, ReviewKind kind) {
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        var candidate = mock(ReviewJobRepository.CompletionCandidate.class);
        when(candidate.getId()).thenReturn(job.getId());
        when(candidate.getWorkspaceId()).thenReturn(1L);
        when(candidate.getReviewId()).thenReturn(job.getReviewId());
        when(jobs.findTerminalForProcessing(100)).thenReturn(List.of(candidate));
        when(jobs.findByIdAndWorkspaceIdForUpdate(job.getId(), 1)).thenReturn(Optional.of(job));
        var assignment = RuntimeReviewTestData.assignment(null, null);
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(kind, assignment));
        return new ReviewJobCompletionService(
                jobs,
                mock(ReviewWriteGuard.class),
                assignments,
                members,
                reviews,
                teamAi,
                mock(ReviewJobLifecycleService.class),
                new TransactionTemplate(manager),
                Clock.systemUTC());
    }

    @Test
    void terminalScanProcessingSettlesBeforeTheDriverClosesTheProductReview() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.COMPLETED);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("proof");
        service(job, ReviewKind.SCAN).tick();
        assertThat(job.getProcessingStatus()).isEqualTo(ProcessingStatus.DONE);
        verify(jobs).saveAndFlush(job);
        verifyNoInteractions(members, reviews);
    }

    @Test
    void aCancelledUnstartedScanDoesNotClaimItsItemsWereReviewed() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.CANCELLED);
        service(job, ReviewKind.SCAN).tick();
        assertThat(job.getProcessingStatus()).isEqualTo(ProcessingStatus.FAILED);
        verifyNoInteractions(members, reviews);
    }

    @Test
    void anActualFailedScanInvocationWithholdsItsReadyMembership() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.FAILED);
        job.setStartedAt(Instant.now());
        job.setExecutionStartedAt(Instant.now());
        var service = service(job, ReviewKind.SCAN);
        var assignment = RuntimeReviewTestData.assignment(null, null);
        service.tick();
        verify(members)
                .fail(
                        1,
                        assignment.id(),
                        job.getId(),
                        ReviewStopReason.EXECUTION_FAILED,
                        "The execution ended without an admitted result (EXECUTION_FAILED).");
        assertThat(job.getProcessingStatus()).isEqualTo(ProcessingStatus.FAILED);
        verifyNoInteractions(reviews);
    }

    /** A run that timed out before it measured anything owes its practices: they are carried, never lost. */
    @Test
    void shouldCarryEveryPracticeOfARunThatTimedOutBeforeItMeasuredOne() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.TIMED_OUT);
        job.setStartedAt(Instant.now());
        job.setExecutionStartedAt(Instant.now());
        var assignment = RuntimeReviewTestData.assignment(null, null);

        service(job, ReviewKind.ITEM).tick();

        verify(members)
                .fail(
                        1,
                        assignment.id(),
                        job.getId(),
                        ReviewStopReason.NOT_RUN,
                        "The execution ended without an admitted result (TIMED_OUT).");
    }

    @Test
    void shouldKeepTheTrueReasonOfAnAdmittedRunThatEndedAfterItComposed() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.TIMED_OUT);
        job.setStartedAt(Instant.now());
        job.setExecutionStartedAt(Instant.now());
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("proof");

        service(job, ReviewKind.ITEM).tick();

        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.PARTIAL
                                && completion.reason() == ReviewStopReason.TIMED_OUT));
    }

    @Test
    void shouldKeepTheMeasurementFailureReasonAfterComposition() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.FAILED);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("proof");
        job.setExitCode(1);
        var output = new JsonMapper().createObjectNode();
        output.putObject(ReviewJobTerminal.MEASURED).put("status", ReviewJobStatus.FAILED.name());
        job.setOutput(output);

        service(job, ReviewKind.ITEM).tick();

        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.PARTIAL
                                && completion.reason() == ReviewStopReason.EXECUTION_FAILED));
    }

    @Test
    void shouldCloseAReviewAsUnconfirmedOnlyWhenRecoveryEndedIt() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.FAILED);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("proof");
        job.setOutput(new JsonMapper().createObjectNode().put("outcome", "COMPOSITION_UNCONFIRMED"));

        service(job, ReviewKind.ITEM).tick();

        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.PARTIAL
                                && completion.reason() == ReviewStopReason.COMPOSITION_UNCONFIRMED));
    }

    @Test
    void shouldCloseAReviewWhoseWorkspaceTheSandboxCouldNotPrepareAsAPreparationFailure() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.FAILED);
        job.setStartedAt(Instant.now());
        job.setExecutionStartedAt(Instant.now());
        job.setExitCode(SandboxLayout.EXIT_WORKSPACE_UNPREPARED);

        service(job, ReviewKind.ITEM).tick();

        // A capture failure: it says nothing about the work, and it is not an execution that failed.
        verify(members)
                .fail(
                        1,
                        RuntimeReviewTestData.assignment(null, null).id(),
                        job.getId(),
                        ReviewStopReason.PREPARATION_FAILED,
                        "The execution ended without an admitted result (PREPARATION_FAILED).");
        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.reason() == ReviewStopReason.PREPARATION_FAILED));
    }

    @Test
    void shouldCloseAReviewWhoseProviderStayedUnavailableWithThatReasonForItAndEachPractice() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.FAILED);
        job.setStartedAt(Instant.now());
        job.setExecutionStartedAt(Instant.now());
        job.setOutput(new JsonMapper().createObjectNode().put("outcome", "PROVIDER_UNAVAILABLE"));

        service(job, ReviewKind.ITEM).tick();

        verify(members)
                .fail(
                        1,
                        RuntimeReviewTestData.assignment(null, null).id(),
                        job.getId(),
                        ReviewStopReason.PROVIDER_UNAVAILABLE,
                        "The execution ended without an admitted result (PROVIDER_UNAVAILABLE).");
        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.PARTIAL
                                && completion.reason() == ReviewStopReason.PROVIDER_UNAVAILABLE));
    }

    @Test
    void shouldCloseAnAdmittedReviewWhoseCompositionTheProviderStoppedAsProviderUnavailable() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.FAILED);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("proof");
        job.setOutput(new JsonMapper().createObjectNode().put("outcome", "PROVIDER_UNAVAILABLE"));

        service(job, ReviewKind.ITEM).tick();

        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.PARTIAL
                                && completion.reason() == ReviewStopReason.PROVIDER_UNAVAILABLE));
    }

    @Test
    void shouldCancelAReviewWhoseAccessNarrowedBeforeItAdmittedAndCarryEachPractice() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.FAILED);
        job.setStartedAt(Instant.now());
        job.setExecutionStartedAt(Instant.now());
        job.setOutput(new JsonMapper().createObjectNode().put("outcome", "AUTHORITY_CHANGED"));

        service(job, ReviewKind.ITEM).tick();

        verify(members)
                .fail(
                        1,
                        RuntimeReviewTestData.assignment(null, null).id(),
                        job.getId(),
                        ReviewStopReason.NOT_RUN,
                        "The execution ended without an admitted result (AUTHORITY_CHANGED).");
        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.CANCELLED
                                && completion.reason() == ReviewStopReason.AUTHORITY_CHANGED));
    }

    @Test
    void shouldCloseAnAdmittedReviewWhoseAccessNarrowedBeforeItComposedWithThatReason() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.FAILED);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("proof");
        job.setOutput(new JsonMapper().createObjectNode().put("outcome", "AUTHORITY_CHANGED"));

        service(job, ReviewKind.ITEM).tick();

        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.PARTIAL
                                && completion.reason() == ReviewStopReason.AUTHORITY_CHANGED));
    }

    @Test
    void shouldCloseAnAdmittedPartialRunWithItsRuntimeNonResultReason() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.COMPLETED);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("proof");
        var capture = new JsonMapper().createObjectNode();
        capture.putArray("nonResults")
                .addObject()
                .put("practiceSlug", "clear-names")
                .put("reason", "BUDGET");
        job.setCapture(capture);
        var service = service(job, ReviewKind.ITEM);
        var assignment = RuntimeReviewTestData.assignment(null, null);
        when(assignments.load(job)).thenReturn(List.of(assignment));
        service.tick();
        verify(members)
                .fail(
                        1,
                        assignment.id(),
                        job.getId(),
                        ReviewStopReason.BUDGET,
                        "Runtime execution ended without a result for this practice (BUDGET).");
        var completion = ArgumentCaptor.forClass(ReviewCompletion.class);
        verify(reviews).complete(ArgumentMatchers.eq(1L), ArgumentMatchers.eq(job.getReviewId()), completion.capture());
        assertThat(completion.getValue().status()).isEqualTo(ReviewStatus.PARTIAL);
        assertThat(completion.getValue().reason()).isEqualTo(ReviewStopReason.EXECUTION_INCOMPLETE);
    }

    @ParameterizedTest
    @CsvSource({"INSUFFICIENT_EVIDENCE,READINESS_REFUSED", "WORKSPACE_REFUSED,EVIDENCE_TOO_LARGE"})
    void capturedRefusalClosesAsNotReviewedWithItsOwnReason(String outcome, ReviewStopReason reason) {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.COMPLETED);
        job.setOutput(new JsonMapper().createObjectNode().put("outcome", outcome));
        service(job, ReviewKind.ITEM).tick();
        var completion = ArgumentCaptor.forClass(ReviewCompletion.class);
        verify(reviews).complete(ArgumentMatchers.eq(1L), ArgumentMatchers.eq(job.getReviewId()), completion.capture());
        assertThat(completion.getValue().status()).isEqualTo(ReviewStatus.PARTIAL);
        assertThat(completion.getValue().reason()).isEqualTo(reason);
    }

    /**
     * #5527 row 1: a claim that cancelled a team job for the team AI rule, before it started, ends every practice with
     * that reason and gives the review the same stop reason.
     */
    @Test
    void shouldWithholdEveryPracticeOfATeamJobThatItsClaimCancelledBeforeItStarted() {
        var job = RuntimeReviewTestData.job();
        job.cancel(ReviewJobCancellationReason.TEAM_AI_NOT_PERMITTED, "Team work.", Instant.now());

        service(job, ReviewKind.ITEM).tick();

        verify(members)
                .fail(
                        1,
                        RuntimeReviewTestData.assignment(null, null).id(),
                        job.getId(),
                        ReviewStopReason.TEAM_AI_NOT_PERMITTED,
                        "The execution ended without an admitted result (TEAM_AI_NOT_PERMITTED).");
        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.CANCELLED
                                && completion.reason() == ReviewStopReason.TEAM_AI_NOT_PERMITTED));
    }

    /**
     * #5527 row 2: a composition that the team AI rule withheld keeps the sealed results, and the review ends partial with
     * the team reason, not complete.
     */
    @Test
    void shouldEndAReviewWhoseCompositionTheTeamAiRuleWithheldAsPartialWithItsReason() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.COMPLETED);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("proof");
        var capture = new JsonMapper().createObjectNode();
        capture.putObject("compositionClaim").putObject("snapshot").put("withholdOnly", "TEAM_AI_NOT_PERMITTED");
        keptResult(capture);
        job.setCapture(capture);

        service(job, ReviewKind.ITEM).tick();

        verifyNoInteractions(members);
        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.PARTIAL
                                && completion.reason() == ReviewStopReason.TEAM_AI_NOT_PERMITTED));
    }

    @Test
    void shouldKeepTheTeamStopWhenAnAdmittedMeasurementTimedOutBeforeComposition() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.TIMED_OUT);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("proof");
        var output = new JsonMapper().createObjectNode();
        output.putObject(ReviewJobTerminal.MEASURED).put("status", ReviewJobStatus.TIMED_OUT.name());
        job.setOutput(output);
        var capture = new JsonMapper().createObjectNode();
        capture.putObject("compositionClaim")
                .putObject("snapshot")
                .put("withholdOnly", "TEAM_AI_NOT_PERMITTED")
                .put("withheld", true);
        keptResult(capture);
        job.setCapture(capture);

        service(job, ReviewKind.ITEM).tick();

        verifyNoInteractions(members);
        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.PARTIAL
                                && completion.reason() == ReviewStopReason.TEAM_AI_NOT_PERMITTED));
    }

    /**
     * #5527 rows 6 and 7: however a job of a review that the team AI rule refuses ended before it admitted anything, a
     * run the proxy refused, a seal of nothing, an interrupted or failed attempt, its practices are withheld with the
     * team reason and the review ends cancelled with it, never with a runtime or provider reason.
     */
    @ParameterizedTest
    @EnumSource(
            value = ReviewJobStatus.class,
            names = {"COMPLETED", "FAILED", "TIMED_OUT"})
    void shouldEndAJobOfRefusedTeamWorkThatAdmittedNothingWithTheTeamReason(ReviewJobStatus ended) {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ended);
        job.setStartedAt(Instant.now());
        job.setExecutionStartedAt(Instant.now());
        job.setOutput(new JsonMapper().createObjectNode().put("outcome", "PROVIDER_UNAVAILABLE"));
        teamAi = (workspaceId, reviewId) -> false;

        service(job, ReviewKind.ITEM).tick();

        verify(members)
                .fail(
                        1,
                        RuntimeReviewTestData.assignment(null, null).id(),
                        job.getId(),
                        ReviewStopReason.TEAM_AI_NOT_PERMITTED,
                        "The execution ended without an admitted result (TEAM_AI_NOT_PERMITTED).");
        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.CANCELLED
                                && completion.reason() == ReviewStopReason.TEAM_AI_NOT_PERMITTED));
    }

    /**
     * #5527 row 7: a job that admitted results before the rule refused, by a seal or by reuse, keeps them; the review ends
     * partial with the team reason, never complete and never with a composition or runtime reason.
     */
    @Test
    void shouldEndAnAdmittedJobOfRefusedTeamWorkAsPartialWithTheTeamReason() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.COMPLETED);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("proof");
        job.setOutput(new JsonMapper().createObjectNode().put("outcome", "COMPOSITION_UNCONFIRMED"));
        var capture = new JsonMapper().createObjectNode();
        keptResult(capture);
        job.setCapture(capture);
        teamAi = (workspaceId, reviewId) -> false;

        service(job, ReviewKind.ITEM).tick();

        verifyNoInteractions(members);
        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.PARTIAL
                                && completion.reason() == ReviewStopReason.TEAM_AI_NOT_PERMITTED));
    }

    @Test
    void shouldCancelARefusedReviewWhenItsSealAdmittedNothing() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.COMPLETED);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("empty-seal");
        var capture = new JsonMapper().createObjectNode();
        var receipt = capture.putObject("admission");
        receipt.putArray("resultIds");
        receipt.putArray("withheldItems");
        job.setCapture(capture);
        teamAi = (workspaceId, reviewId) -> false;

        service(job, ReviewKind.ITEM).tick();

        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.CANCELLED
                                && completion.reason() == ReviewStopReason.TEAM_AI_NOT_PERMITTED));
    }

    /** #5527 row 7: results that capture reused stay, so a refused review that keeps only those ends partial. */
    @Test
    void shouldEndARefusedReviewThatKeepsOnlyReusedResultsAsPartial() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.COMPLETED);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("reused-only");
        when(members.reusedPractices(1L, job.getReviewId(), job.getId())).thenReturn(Set.of(7L));
        teamAi = (workspaceId, reviewId) -> false;

        service(job, ReviewKind.ITEM).tick();

        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.PARTIAL
                                && completion.reason() == ReviewStopReason.TEAM_AI_NOT_PERMITTED));
    }

    /** The seal's receipt of one written result, as {@code ResultAdmissionService} keeps it in the capture. */
    private static void keptResult(ObjectNode capture) {
        capture.putObject("admission")
                .putArray("resultIds")
                .add(UUID.randomUUID().toString());
    }

    /** A person's cancel keeps its own reason, also for team work, and the rule is not read for it. */
    @Test
    void shouldKeepTheReasonOfACancelThatThePersonAskedForWhenTheTeamAiRuleRefuses() {
        var job = RuntimeReviewTestData.job();
        job.cancel(ReviewJobCancellationReason.CANCELLED_BY_REQUESTER, "Cancelled.", Instant.now());
        teamAi = (workspaceId, reviewId) -> {
            throw new AssertionError("A cancel does not read the team AI rule");
        };

        service(job, ReviewKind.ITEM).tick();

        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.CANCELLED
                                && completion.reason() == ReviewStopReason.CANCELLED));
    }

    /** #5527 row 12: a rule that cannot be read settles nothing and records no reason; a later tick settles the job. */
    @Test
    void shouldLeaveAJobUnsettledWhenTheTeamAiRuleCannotBeRead() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.FAILED);
        job.setProcessingStatus(ProcessingStatus.PENDING);
        teamAi = (workspaceId, reviewId) -> {
            throw new IllegalStateException("The rule cannot be read");
        };

        service(job, ReviewKind.ITEM).tick();

        assertThat(job.getProcessingStatus()).isEqualTo(ProcessingStatus.PENDING);
        verify(jobs, never()).saveAndFlush(job);
        verifyNoInteractions(members, reviews);
    }

    /** A newer occasion that replaced a queued review ends its job as replaced; a person's cancel keeps its own reason. */
    @ParameterizedTest
    @CsvSource({"REPLACED, REPLACED", "CANCELLED, CANCELLED_BY_REQUESTER"})
    void shouldCancelTheQueuedJobOfAnEndedReviewWithTheReasonItEndedFor(
            ReviewStopReason ended, ReviewJobCancellationReason expected) {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.QUEUED);
        when(jobs.findByReviewIdAndWorkspaceIdOrderByAvailableAtAsc(job.getReviewId(), 1L))
                .thenReturn(List.of(job));
        var lifecycle = mock(ReviewJobLifecycleService.class);
        var service = new ReviewJobCompletionService(
                jobs,
                mock(ReviewWriteGuard.class),
                assignments,
                members,
                reviews,
                teamAi,
                lifecycle,
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                Clock.systemUTC());

        service.cancel(new ReviewCancellationRequested(job.getReviewId(), 1L, ended));

        verify(lifecycle).cancel(1L, job.getId(), expected);
    }
}
