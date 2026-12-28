package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOccasionPass;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCancellationRequested;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobOutputs;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery.KindAndOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ReviewJobCompletionServiceTest extends BaseUnitTest {
    private final ReviewOccasionPass occasions = mock(ReviewOccasionPass.class);
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final AgentRuns runs = mock(AgentRuns.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final ReviewJobOutputs outputs = mock(ReviewJobOutputs.class);
    private final ReviewAssignmentStore members = mock(ReviewAssignmentStore.class);
    private final ReviewService reviews = mock(ReviewService.class);

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    /** A service whose queue holds only {@code job}. */
    private ReviewJobCompletionService service(ReviewJob job, ReviewKind kind) {
        var candidate = candidate(job.getId(), job.getReviewId());
        when(jobs.findTerminalForProcessing(100, 0)).thenReturn(List.of(candidate));
        return settling(job, kind);
    }

    /** A service that can settle {@code job}. The test stubs the queue itself. */
    private ReviewJobCompletionService settling(ReviewJob job, ReviewKind kind) {
        when(jobs.findByIdAndWorkspaceIdForUpdate(job.getId(), 1)).thenReturn(Optional.of(job));
        when(assignments.kindAndOrigin(job)).thenReturn(new KindAndOrigin(kind, ReviewOrigin.REQUEST));
        return service(Clock.systemUTC());
    }

    private static ReviewJobRepository.CompletionCandidate candidate(UUID jobId, UUID reviewId) {
        var candidate = mock(ReviewJobRepository.CompletionCandidate.class);
        when(candidate.getId()).thenReturn(jobId);
        when(candidate.getWorkspaceId()).thenReturn(1L);
        when(candidate.getReviewId()).thenReturn(reviewId);
        return candidate;
    }

    private ReviewJobCompletionService service(Clock clock) {
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(runs.requireFacts(any())).thenReturn(RuntimeJobTestData.facts(RuntimeReviewTestData.job(), 0));
        return new ReviewJobCompletionService(
                occasions,
                jobs,
                runs,
                mock(ReviewWriteGuard.class),
                assignments,
                outputs,
                members,
                reviews,
                mock(ReviewJobLifecycleService.class),
                new ReviewJobTelemetry(meters, Tracer.NOOP),
                new TransactionTemplate(manager),
                clock);
    }

    @ParameterizedTest
    @CsvSource({"1", "2"})
    void shouldPropagateALockFailureOnEitherAttempt(int attempt) {
        var job = RuntimeReviewTestData.job();
        var service = service(Clock.systemUTC());
        var timeout = new CannotAcquireLockException("busy");
        var read = when(jobs.findByIdAndWorkspaceIdForUpdate(job.getId(), 1));
        if (attempt == 2) read = read.thenThrow(new IllegalStateException("unavailable"));
        read.thenThrow(timeout);

        assertThatThrownBy(() -> service.settleBeforeRemoval(1, job.getReviewId(), job.getId()))
                .isSameAs(timeout);
        verify(jobs, times(attempt)).findByIdAndWorkspaceIdForUpdate(job.getId(), 1);
        verifyNoInteractions(reviews, members);
    }

    @Test
    void shouldContinueRemovalWhenBothAttemptsFail() {
        var job = RuntimeReviewTestData.job();
        var service = service(Clock.systemUTC());
        when(jobs.findByIdAndWorkspaceIdForUpdate(job.getId(), 1)).thenThrow(new IllegalStateException("unavailable"));
        service.settleBeforeRemoval(1, job.getReviewId(), job.getId());
        assertThat(meters.get(AgentMetrics.AGENT_REVIEW_SETTLEMENT_FAILURES)
                        .counter()
                        .count())
                .isEqualTo(2);
    }

    @Test
    void shouldEndOnlyTheFileAssignmentsWhenScanSettlementFails() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.CANCELLED);
        var service = settling(job, ReviewKind.SCAN);
        when(assignments.hasSavedResults(job)).thenThrow(new IllegalStateException("unavailable"));
        service.settleBeforeRemoval(1, job.getReviewId(), job.getId());
        assertThat(job.getProcessingStatus()).isEqualTo(ProcessingStatus.FAILED);
        verify(members)
                .fail(
                        eq(1L),
                        eq(job.getInput().assignments().getFirst()),
                        eq(job.getId()),
                        eq(ReviewStopReason.EXECUTION_FAILED),
                        any());
        verifyNoInteractions(reviews);
    }

    /** A full batch of jobs that cannot settle, all older than the healthy one, must not keep its review open. */
    @Test
    void shouldSettleAJobBehindABatchOfJobsThatCannotSettle() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.CANCELLED);
        var service = settling(job, ReviewKind.ITEM);
        var ended = new ArrayList<ReviewJobRepository.CompletionCandidate>();
        for (int i = 0; i < 250; i++) {
            var broken = candidate(UUID.randomUUID(), UUID.randomUUID());
            when(jobs.findByIdAndWorkspaceIdForUpdate(broken.getId(), 1))
                    .thenThrow(new IllegalStateException("broken"));
            ended.add(broken);
        }
        ended.add(candidate(job.getId(), job.getReviewId()));
        when(jobs.findTerminalForProcessing(anyInt(), anyInt()))
                .thenAnswer(call -> ended.stream()
                        .filter(candidate -> !candidate.getId().equals(job.getId())
                                || job.getProcessingStatus() != ProcessingStatus.FAILED)
                        .skip(call.getArgument(1, Integer.class))
                        .limit(call.getArgument(0, Integer.class))
                        .toList());

        service.tick();

        assertThat(job.getProcessingStatus()).isEqualTo(ProcessingStatus.FAILED);
        verify(reviews).complete(anyLong(), any(), any());
        assertThat(meters.get(AgentMetrics.AGENT_REVIEW_SETTLEMENT_FAILURES)
                        .counter()
                        .count())
                .as("each job that cannot settle counts once in a pass")
                .isEqualTo(250);
    }

    @Test
    void shouldResumeBehindASlowFailureWhenTheNextPassStartsAndThenRetryIt() {
        var clock = mock(Clock.class);
        var start = Instant.parse("2026-12-19T10:00:00Z");
        when(clock.instant()).thenReturn(start, start.plusSeconds(59), start.plusSeconds(61));
        var broken = List.of(
                candidate(UUID.randomUUID(), UUID.randomUUID()), candidate(UUID.randomUUID(), UUID.randomUUID()));
        when(jobs.findTerminalForProcessing(100, 0)).thenReturn(broken);
        when(jobs.findTerminalForProcessing(100, 1)).thenReturn(List.of(broken.getLast()));
        when(jobs.findByIdAndWorkspaceIdForUpdate(any(), anyLong())).thenThrow(new IllegalStateException("broken"));

        var service = service(clock);
        service.tick();
        verify(jobs).findByIdAndWorkspaceIdForUpdate(broken.getFirst().getId(), 1);
        verify(jobs, never()).findByIdAndWorkspaceIdForUpdate(broken.getLast().getId(), 1);

        service.tick();
        verify(jobs).findByIdAndWorkspaceIdForUpdate(broken.getLast().getId(), 1);

        service.tick();
        verify(jobs, times(2)).findByIdAndWorkspaceIdForUpdate(broken.getFirst().getId(), 1);
    }

    @Test
    void shouldSettleFinishedScanEvenIfCheckingDueOccasionsFails() {
        doThrow(new IllegalStateException()).when(occasions).tick();
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.COMPLETED);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("proof");
        service(job, ReviewKind.SCAN).tick();
        assertThat(meters.get(PracticeMetrics.REVIEW_OCCASION_FAILURES)
                        .counter()
                        .count())
                .isEqualTo(1);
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
                                && completion.reason() == ReviewStopReason.TIMED_OUT
                                && !completion.completedAndSealed()));
    }

    @Test
    void shouldKeepTheMeasurementFailureReasonAfterComposition() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.FAILED);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("proof");
        job.setExitCode(1);
        job.keepReport(new JsonMapper().createObjectNode(), MeasuredStatus.FAILED, null);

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
        job.dropReport(RefusalOutcome.COMPOSITION_UNCONFIRMED);

        service(job, ReviewKind.ITEM).tick();

        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.PARTIAL
                                && completion.reason() == ReviewStopReason.COMPOSITION_UNCONFIRMED));
    }

    /**
     * A preparation that no attempt could pass, with nothing staged, leaves each open practice owed when its capture code
     * gives a carried reason: a version that can no longer be read never ran it, a source over its capture limit is more
     * than a sandbox holds, and a kind of file that Hephaestus cannot read leaves the practice not ready. Any other cause,
     * such as an invalid stored record, keeps the preparation failure. The review keeps its own reason.
     */
    @ParameterizedTest
    @CsvSource({
        "VERSION_UNAVAILABLE, NOT_RUN",
        "SOURCE_TOO_LARGE, EVIDENCE_TOO_LARGE",
        "UNREADABLE_FILE_KIND, READINESS_REFUSED",
        "STORED_RECORD_INVALID, PREPARATION_FAILED",
        "CAPTURE_FAILED, PREPARATION_FAILED",
        "'', PREPARATION_FAILED"
    })
    void shouldGiveTheOpenPracticesOfAFailedPreparationTheReasonItsCaptureCodeCarries(
            String captureCode, ReviewStopReason expected) {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.FAILED);
        var capture = new JsonMapper().createObjectNode();
        var diagnosis = capture.putObject("preparationFailure").put("stage", "INPUTS");
        if (!captureCode.isEmpty()) diagnosis.put("captureCode", captureCode);
        job.setCapture(capture);

        service(job, ReviewKind.ITEM).tick();

        verify(members)
                .fail(
                        1,
                        RuntimeReviewTestData.assignment(null, null).id(),
                        job.getId(),
                        expected,
                        "The execution ended without an admitted result (" + expected.name() + ").");
        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.reason() == ReviewStopReason.PREPARATION_FAILED));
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
        job.dropReport(RefusalOutcome.PROVIDER_UNAVAILABLE);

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
        job.dropReport(RefusalOutcome.PROVIDER_UNAVAILABLE);

        service(job, ReviewKind.ITEM).tick();

        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.PARTIAL
                                && completion.reason() == ReviewStopReason.PROVIDER_UNAVAILABLE));
    }

    @ParameterizedTest
    @CsvSource({
        "AUTHORITY_CHANGED, NOT_RUN",
        "PRACTICES_DISABLED, NOT_RUN",
        "TEAM_AI_NOT_PERMITTED, TEAM_AI_NOT_PERMITTED"
    })
    void shouldCancelARefusedReviewBeforeItAdmittedAndSayWhatItsPracticesWaitFor(
            ReviewStopReason refused, ReviewStopReason practice) {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.FAILED);
        job.setStartedAt(Instant.now());
        job.setExecutionStartedAt(Instant.now());
        job.dropReport(RefusalOutcome.valueOf(refused.name()));

        service(job, ReviewKind.ITEM).tick();

        verify(members)
                .fail(
                        1,
                        RuntimeReviewTestData.assignment(null, null).id(),
                        job.getId(),
                        practice,
                        "The execution ended without an admitted result (" + refused + ").");
        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion ->
                                completion.status() == ReviewStatus.CANCELLED && completion.reason() == refused));
    }

    @ParameterizedTest
    @EnumSource(names = {"AUTHORITY_CHANGED", "PRACTICES_DISABLED"})
    void shouldCloseARefusedReviewAfterItAdmittedWithThatReason(ReviewStopReason refused) {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.FAILED);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("proof");
        job.dropReport(RefusalOutcome.valueOf(refused.name()));

        service(job, ReviewKind.ITEM).tick();

        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion ->
                                completion.status() == ReviewStatus.PARTIAL && completion.reason() == refused));
    }

    @ParameterizedTest
    @CsvSource({
        "DEADLINE,NOT_RUN,false,DEADLINE",
        "DEADLINE,NOT_RUN,true,EXECUTION_INCOMPLETE",
        "EXECUTION_FAILED,EXECUTION_FAILED,false,EXECUTION_INCOMPLETE",
        "EXECUTION_INCOMPLETE,NOT_RUN,false,EXECUTION_INCOMPLETE",
        "BUDGET,BUDGET,false,EXECUTION_INCOMPLETE",
        "WORKFLOW_FAILED,WORKFLOW_FAILED,false,EXECUTION_INCOMPLETE",
        "EVIDENCE_NOT_READ,EVIDENCE_NOT_READ,false,EXECUTION_INCOMPLETE",
        "LINKED_WORK_NOT_ACCESSIBLE,LINKED_WORK_NOT_ACCESSIBLE,false,LINKED_WORK_NOT_ACCESSIBLE",
        "LINKED_WORK_NOT_ACCESSIBLE,LINKED_WORK_NOT_ACCESSIBLE,true,EXECUTION_INCOMPLETE",
        "EVIDENCE_TOO_LARGE,EVIDENCE_TOO_LARGE,false,EVIDENCE_TOO_LARGE",
        "EVIDENCE_TOO_LARGE,EVIDENCE_TOO_LARGE,true,EXECUTION_INCOMPLETE"
    })
    void shouldCloseAnAdmittedPartialRunWithItsRuntimeNonResultReason(
            ReviewStopReason reason, ReviewStopReason practice, boolean separateRefusal, ReviewStopReason expected) {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.COMPLETED);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("proof");
        var capture = new JsonMapper().createObjectNode();
        capture.putArray("nonResults")
                .addObject()
                .put("practiceSlug", "clear-names")
                .put("reason", reason.name());
        var withheld = capture.putArray("withheld");
        withheld.addObject().put("practiceSlug", "clear-names").put("reason", practice.name());
        if (separateRefusal) withheld.addObject().put("practiceSlug", "other").put("reason", "malformed_candidate");
        job.setCapture(capture);
        var service = service(job, ReviewKind.ITEM);
        var assignment = RuntimeReviewTestData.assignment(null, null);
        when(assignments.bySlug(job)).thenReturn(Map.of("clear-names", assignment.id()));
        service.tick();
        verify(members)
                .fail(
                        1,
                        assignment.id(),
                        job.getId(),
                        practice,
                        "Runtime execution ended without a result for this practice (" + reason.name() + ").");
        var completion = ArgumentCaptor.forClass(ReviewCompletion.class);
        verify(reviews).complete(ArgumentMatchers.eq(1L), ArgumentMatchers.eq(job.getReviewId()), completion.capture());
        assertThat(completion.getValue().status()).isEqualTo(ReviewStatus.PARTIAL);
        assertThat(completion.getValue().reason()).isEqualTo(expected);
        assertThat(completion.getValue().completedAndSealed()).isTrue();
    }

    /**
     * A refusal before measuring gives the review and each practice that the job leaves open the same reason. Both
     * reasons are carried, so the next edge selects the practice again; a preparation failure would not be.
     */
    @ParameterizedTest
    @CsvSource({"INSUFFICIENT_EVIDENCE,READINESS_REFUSED", "WORKSPACE_REFUSED,EVIDENCE_TOO_LARGE"})
    void capturedRefusalClosesAsNotReviewedWithItsOwnReason(RefusalOutcome outcome, ReviewStopReason reason) {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.COMPLETED);
        job.dropReport(outcome);
        service(job, ReviewKind.ITEM).tick();
        verify(members)
                .fail(
                        1,
                        RuntimeReviewTestData.assignment(null, null).id(),
                        job.getId(),
                        reason,
                        "The execution ended without an admitted result (" + reason.name() + ").");
        assertThat(ReviewWithholdings.CARRIED).contains(reason.name());
        var completion = ArgumentCaptor.forClass(ReviewCompletion.class);
        verify(reviews).complete(ArgumentMatchers.eq(1L), ArgumentMatchers.eq(job.getReviewId()), completion.capture());
        assertThat(completion.getValue().status()).isEqualTo(ReviewStatus.PARTIAL);
        assertThat(completion.getValue().reason()).isEqualTo(reason);
        assertThat(completion.getValue().completedAndSealed()).isFalse();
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
        job.keepReport(new JsonMapper().createObjectNode(), MeasuredStatus.TIMED_OUT, null);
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
     * #5527 rows 6 and 7, #5772: a running job whose model call the proxy refused for the team AI rule is cancelled with
     * the rule's reason, so its practices are withheld with it and the review ends cancelled with it, never with a runtime
     * or provider reason, whatever the setting says by the time it settles.
     */
    @Test
    void shouldEndAJobThatTheProxyCancelledForTheTeamRuleWithTheTeamReason() {
        var job = RuntimeReviewTestData.job();
        job.setStartedAt(Instant.now());
        job.setExecutionStartedAt(Instant.now());
        job.dropReport(RefusalOutcome.PROVIDER_UNAVAILABLE);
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
     * #5527 row 7: a job whose seal withheld a practice for the team rule keeps the results it wrote before; the review
     * ends partial with the team reason, never complete and never with a composition or runtime reason.
     */
    @Test
    void shouldEndAnAdmittedJobOfRefusedTeamWorkAsPartialWithTheTeamReason() {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.COMPLETED);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("proof");
        var capture = new JsonMapper().createObjectNode();
        keptResult(capture);
        teamWithheld(capture);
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
     * A team review's seal hands it off and completes the job. A practice that staging or the seal withheld for the team
     * rule names the review, from the seal's record and with no read of the rule, which may have changed since.
     */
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
        teamWithheld(capture);
        job.setCapture(capture);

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
        var capture = new JsonMapper().createObjectNode();
        teamWithheld(capture);
        job.setCapture(capture);
        when(members.reusedPractices(1L, job.getReviewId(), job.getId())).thenReturn(Set.of(7L));

        service(job, ReviewKind.ITEM).tick();

        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.PARTIAL
                                && completion.reason() == ReviewStopReason.TEAM_AI_NOT_PERMITTED));
    }

    /**
     * P2 row 9: a result that capture reused stays when the claim of a later attempt cancels the job for the team rule,
     * so the review ends partial with the team reason, not cancelled.
     */
    @Test
    void shouldEndAReviewThatKeepsAReusedResultAsPartialWhenItsClaimCancelledItForTheTeamRule() {
        var job = RuntimeReviewTestData.job();
        job.setStartedAt(Instant.now());
        job.cancel(ReviewJobCancellationReason.TEAM_AI_NOT_PERMITTED, "Team work.", Instant.now());
        when(members.reusedPractices(1L, job.getReviewId(), job.getId())).thenReturn(Set.of(7L));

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
                        argThat(completion -> completion.status() == ReviewStatus.PARTIAL
                                && completion.reason() == ReviewStopReason.TEAM_AI_NOT_PERMITTED));
    }

    /**
     * P2 row 7: an admin can turn the team mentor off after a review delivered its feedback. A job that completed, or that
     * admitted and then failed, records no team stop, so settlement keeps its own outcome and does not read the rule.
     */
    @ParameterizedTest
    @CsvSource({"COMPLETED,,COMPLETE,", "FAILED,COMPOSITION_UNCONFIRMED,PARTIAL,COMPOSITION_UNCONFIRMED"})
    void shouldNotRelabelADeliveredReviewWhenTheTeamAiRuleChangesAfterwards(
            ReviewJobStatus ended,
            @Nullable RefusalOutcome outcome,
            ReviewStatus status,
            @Nullable ReviewStopReason reason) {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ended);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("delivered");
        if (outcome != null) job.dropReport(outcome);
        var capture = new JsonMapper().createObjectNode();
        keptResult(capture);
        job.setCapture(capture);

        service(job, ReviewKind.ITEM).tick();

        verifyNoInteractions(members);
        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == status && completion.reason() == reason));
    }

    /** The seal's receipt of one written result, as {@code ResultAdmissionService} keeps it in the capture. */
    private static void keptResult(ObjectNode capture) {
        capture.putObject("admission")
                .putArray("resultIds")
                .add(UUID.randomUUID().toString());
    }

    /** A practice that staging or the seal withheld for the team rule, as the seal records it in the capture. */
    private static void teamWithheld(ObjectNode capture) {
        capture.putArray("withheld")
                .addObject()
                .put("practiceSlug", "team-practice")
                .put("itemId", "7")
                .put("reason", ReviewStopReason.TEAM_AI_NOT_PERMITTED.name());
    }

    /** A person's cancel keeps its own reason, also for team work. */
    @Test
    void shouldKeepTheReasonOfACancelThatThePersonAskedForWhenTheTeamAiRuleRefuses() {
        var job = RuntimeReviewTestData.job();
        job.cancel(ReviewJobCancellationReason.CANCELLED_BY_REQUESTER, "Cancelled.", Instant.now());

        service(job, ReviewKind.ITEM).tick();

        verify(reviews)
                .complete(
                        anyLong(),
                        any(),
                        argThat(completion -> completion.status() == ReviewStatus.CANCELLED
                                && completion.reason() == ReviewStopReason.CANCELLED));
    }

    /**
     * A newer occasion that replaced a queued review ends its job as replaced, or as sources moved when every practice
     * waits for a milestone; a person's cancel keeps its own reason.
     */
    @ParameterizedTest
    @CsvSource({"REPLACED, REPLACED", "SOURCES_MOVED, SOURCES_MOVED", "CANCELLED, CANCELLED_BY_REQUESTER"})
    void shouldCancelTheQueuedJobOfAnEndedReviewWithTheReasonItEndedFor(
            ReviewStopReason ended, ReviewJobCancellationReason expected) {
        var job = RuntimeReviewTestData.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.QUEUED);
        when(jobs.findActiveId(eq(job.getReviewId()), eq(1L), anyCollection())).thenReturn(Optional.of(job.getId()));
        var lifecycle = mock(ReviewJobLifecycleService.class);
        var service = new ReviewJobCompletionService(
                occasions,
                jobs,
                runs,
                mock(ReviewWriteGuard.class),
                assignments,
                outputs,
                members,
                reviews,
                lifecycle,
                new ReviewJobTelemetry(meters, Tracer.NOOP),
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                Clock.systemUTC());

        service.cancel(new ReviewCancellationRequested(job.getReviewId(), 1L, ended));

        verify(lifecycle).cancelIfActive(1L, job.getId(), expected);
    }
}
