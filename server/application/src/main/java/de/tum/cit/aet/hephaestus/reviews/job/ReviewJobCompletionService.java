package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOccasionPass;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCancellationRequested;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobOutputs;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;

// Terminal settlement is server maintenance, including when new submission and execution are disabled.
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewJobCompletionService {
    private static final Logger log = LoggerFactory.getLogger(ReviewJobCompletionService.class);
    private static final int BATCH = 100;

    /** A pass starts no settlement after this, so it ends well before its scheduler lock. */
    private static final Duration PASS = Duration.ofMinutes(1);

    private final ReviewOccasionPass occasions;
    private final ReviewJobRepository jobs;
    private final AgentRuns runs;
    private final ReviewWriteGuard writeGuard;
    private final ReviewJobAssignments assignments;
    private final ReviewJobOutputs outputs;
    private final ReviewAssignmentStore members;
    private final ReviewService reviews;
    private final ReviewJobLifecycleService lifecycle;
    private final ReviewJobTelemetry telemetry;
    private final TransactionTemplate transactions;
    private final Clock clock;

    // Only failed rows stay in the queue. Resume behind them if a slow failure used up the pass.
    // This is a per-server hint. Another server can remove rows, so always wrap at the end of the queue.
    private volatile int resumeOffset;

    @Scheduled(fixedDelay = 10, timeUnit = TimeUnit.SECONDS)
    @SchedulerLock(name = "practice-job-completion", lockAtMostFor = "PT2M", lockAtLeastFor = "PT1S")
    @WorkspaceAgnostic("Enumerates bounded terminal job identities; each settlement carries its workspace")
    public void tick() {
        try {
            occasions.tick();
        } catch (RuntimeException failure) {
            telemetry.occasionFailed();
            log.warn(
                    "Could not check pending review occasions, failure={}",
                    failure.getClass().getSimpleName());
        }
        var stop = clock.instant().plus(PASS);
        int skipped = resumeOffset;
        while (true) {
            var oldest = jobs.findTerminalForProcessing(BATCH, skipped);
            for (var candidate : oldest) {
                if (!clock.instant().isBefore(stop)) {
                    resumeOffset = skipped;
                    return;
                }
                try {
                    transactions.executeWithoutResult(status ->
                            settle(candidate.getWorkspaceId(), candidate.getReviewId(), candidate.getId(), false));
                } catch (RuntimeException failure) {
                    skipped++;
                    reportFailure(candidate.getId(), failure);
                }
            }
            if (oldest.size() < BATCH) {
                resumeOffset = 0;
                return;
            }
        }
    }

    // Each cancellation commits on its own. The sandbox stops at its next lease renewal.
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void cancel(ReviewCancellationRequested event) {
        var reason = ReviewJobCancellationReason.forEndedReview(event.reason());
        jobs.findActiveId(
                        event.reviewId(), event.workspaceId(), Set.of(ReviewJobStatus.QUEUED, ReviewJobStatus.RUNNING))
                .ifPresent(job -> lifecycle.cancelIfActive(event.workspaceId(), job, reason));
    }

    public void settleBeforeRemoval(long workspaceId, UUID reviewId, UUID jobId) {
        try {
            transactions.executeWithoutResult(status -> settle(workspaceId, reviewId, jobId, false));
        } catch (RuntimeException failure) {
            reportFailure(jobId, failure);
            if (TransientFailures.isTransient(failure)) throw failure;
            failBeforeRemoval(workspaceId, reviewId, jobId);
        }
    }

    private void failBeforeRemoval(long workspaceId, UUID reviewId, UUID jobId) {
        try {
            transactions.executeWithoutResult(status -> settle(workspaceId, reviewId, jobId, true));
        } catch (RuntimeException failure) {
            // A failed review must not prevent removal.
            reportFailure(jobId, failure);
            if (TransientFailures.isTransient(failure)) throw failure;
        }
    }

    private void reportFailure(UUID jobId, RuntimeException failure) {
        telemetry.settlementFailed();
        log.warn(
                "Review processing could not settle: jobId={}, failure={}",
                jobId,
                failure.getClass().getSimpleName());
    }

    private void settle(long workspaceId, UUID reviewId, UUID jobId, boolean failOnly) {
        writeGuard.lock(workspaceId, reviewId);
        var job = jobs.findByIdAndWorkspaceIdForUpdate(jobId, workspaceId).orElse(null);
        if (job == null
                || job.getStatus() == ReviewJobStatus.QUEUED
                || job.getStatus() == ReviewJobStatus.RUNNING
                || (job.getProcessingStatus() != ProcessingStatus.NONE
                        && job.getProcessingStatus() != ProcessingStatus.PENDING)) return;
        telemetry.countStoppedAfterCommit(jobs.closeCalls(workspaceId, jobId));
        // Settlement reads no item, so a review whose item was removed ends too.
        var kind = assignments.kindAndOrigin(job).kind();
        if (failOnly) {
            for (var assignment : job.getInput().assignments())
                members.fail(
                        workspaceId,
                        assignment,
                        jobId,
                        ReviewStopReason.EXECUTION_FAILED,
                        "The server could not finish processing the review job.");
            job.setProcessingStatus(ProcessingStatus.FAILED);
            jobs.saveAndFlush(job);
            if (kind == ReviewKind.ITEM)
                reviews.complete(
                        workspaceId,
                        reviewId,
                        new ReviewCompletion(
                                ReviewStatus.FAILED,
                                ReviewStopReason.EXECUTION_FAILED,
                                clock.instant(),
                                job.getSubmittedAt()));
            return;
        }
        settle(job, kind);
    }

    private void settle(ReviewJob job, ReviewKind kind) {
        var outcome = job.getOutcome();
        boolean authorityStopped =
                outcome == RefusalOutcome.AUTHORITY_CHANGED || outcome == RefusalOutcome.PRACTICES_DISABLED;
        boolean sealed = ResultAdmissionService.isAdmitted(job);
        boolean savedBeforeRefusal =
                !sealed && job.getStatus() == ReviewJobStatus.FAILED && authorityStopped && readyForFeedbackOnly(job);
        boolean admitted = sealed || savedBeforeRefusal;
        // A feedback claim clears the attempt clock. Saved measurements still prove that the review ran.
        boolean executionStarted = admitted || job.getExecutionStartedAt() != null;
        boolean completed = job.getStatus() == ReviewJobStatus.COMPLETED || savedBeforeRefusal;
        // A review that the board review switch stopped ends with its reason, taken only from what a stage recorded:
        // the cancel of its claim, its scan step or the proxy, a recheck's refusal, or a withhold that a seal or
        // composition claim recorded.
        // Settlement never reads the rule, which can change after the feedback was delivered (#5527).
        boolean boardRefused = job.getStatus() == ReviewJobStatus.CANCELLED
                ? job.getCancellationReason() == ReviewJobCancellationReason.BOARD_REVIEWS_OFF
                : outcome == RefusalOutcome.BOARD_REVIEWS_OFF || boardRefusalRecorded(job);
        var ended = job.getStatus() == ReviewJobStatus.CANCELLED
                ? job.getCancellationReason() == ReviewJobCancellationReason.NO_SANDBOX_ROOM
                        ? ReviewStopReason.NO_SANDBOX_ROOM
                        : job.getCancellationReason() == ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN
                                ? ReviewStopReason.PERSON_ATTRIBUTION_UNKNOWN
                                : ReviewStopReason.CANCELLED
                : job.getStatus() == ReviewJobStatus.TIMED_OUT
                        ? ReviewStopReason.TIMED_OUT
                        : outcome == RefusalOutcome.PROVIDER_UNAVAILABLE
                                ? ReviewStopReason.PROVIDER_UNAVAILABLE
                                : outcome == RefusalOutcome.AUTHORITY_CHANGED
                                        ? ReviewStopReason.AUTHORITY_CHANGED
                                        : outcome == RefusalOutcome.PRACTICES_DISABLED
                                                ? ReviewStopReason.PRACTICES_DISABLED
                                                : !executionStarted
                                                        ? ReviewStopReason.PREPARATION_FAILED
                                                        : ReviewStopReason.EXECUTION_FAILED;
        var prepared = job.getCapture();
        if (job.getStatus() == ReviewJobStatus.FAILED
                && prepared != null
                && "WORKSPACE"
                        .equals(prepared.path("preparationFailure")
                                .path("stage")
                                .asString(""))) ended = ReviewStopReason.PREPARATION_FAILED;
        if (job.getStatus() == ReviewJobStatus.FAILED
                && ReviewStopReason.TIMED_OUT
                        .name()
                        .equals(job.getConfigSnapshot()
                                .path(ReviewJob.MEASUREMENT_STOP)
                                .asString(""))) ended = ReviewStopReason.TIMED_OUT;
        var reason = boardRefused ? ReviewStopReason.BOARD_REVIEWS_OFF : ended;
        // A refusal before measuring has its own reason: too little evidence, or more than a sandbox holds. The review
        // and each practice that the job leaves open take it, so the next edge selects that practice again.
        var refusal = outcome == RefusalOutcome.INSUFFICIENT_EVIDENCE
                ? ReviewStopReason.READINESS_REFUSED
                : outcome == RefusalOutcome.WORKSPACE_REFUSED ? ReviewStopReason.EVIDENCE_TOO_LARGE : null;
        // A preparation that no attempt could pass gives its open practices the reason that its capture code names, as
        // when an earlier attempt's saved work is sealed (ReviewAttemptResults.keptResults). A carried one leaves them
        // owed.
        var carried = reason == ReviewStopReason.PREPARATION_FAILED
                ? PreparationFailure.carriedReason(job.getCapture())
                : null;
        var openReason = boardRefused ? reason : refusal != null ? refusal : carried != null ? carried : reason;
        // A cancel for room or for the board review switch ends the practices whether or not a server claimed the job,
        // so a
        // scan stops binding them and each practice says why it has no result.
        if (!admitted
                && (job.getStatus() != ReviewJobStatus.CANCELLED
                        || job.getStartedAt() != null
                        || reason == ReviewStopReason.NO_SANDBOX_ROOM
                        || reason == ReviewStopReason.BOARD_REVIEWS_OFF
                        || assignments.hasSavedResults(job)))
            for (var assignment : job.getInput().assignments())
                members.fail(
                        job.getWorkspaceId(),
                        assignment,
                        job.getId(),
                        ReviewWithholdings.unmeasured(openReason),
                        "The execution ended without an admitted result (" + openReason.name() + ").");
        var capture = job.getCapture();
        ReviewStopReason runtimeStop = null;
        if (admitted && capture != null && !capture.path("nonResults").isEmpty()) {
            var reasons = new HashSet<String>();
            var stopped = new HashSet<String>();
            var bySlug = assignments.bySlug(job);
            for (var nonResult : capture.path("nonResults")) {
                var assignment = Objects.requireNonNull(
                        bySlug.get(nonResult.path("practiceSlug").asString()));
                var runtimeReason =
                        ReviewStopReason.valueOf(nonResult.path("reason").asString());
                reasons.add(runtimeReason.name());
                stopped.add(nonResult.path("practiceSlug").asString());
                members.fail(
                        job.getWorkspaceId(),
                        assignment,
                        job.getId(),
                        ReviewWithholdings.unmeasured(runtimeReason),
                        "Runtime execution ended without a result for this practice (" + runtimeReason.name() + ").");
            }
            // The seal also lists practices without a result as withheld, there with the reason that the practice
            // keeps.
            for (var withheld : capture.path("withheld"))
                if (!stopped.contains(withheld.path("practiceSlug").asString()))
                    reasons.add(withheld.path("reason").asString());
            runtimeStop = reasons.size() == 1
                    ? switch (reasons.iterator().next()) {
                        case "DEADLINE" -> ReviewStopReason.DEADLINE;
                        case "EVIDENCE_TOO_LARGE" -> ReviewStopReason.EVIDENCE_TOO_LARGE;
                        case "LINKED_WORK_NOT_ACCESSIBLE" -> ReviewStopReason.LINKED_WORK_NOT_ACCESSIBLE;
                        default -> ReviewStopReason.EXECUTION_INCOMPLETE;
                    }
                    : ReviewStopReason.EXECUTION_INCOMPLETE;
        }
        job.setProcessingStatus(completed ? ProcessingStatus.DONE : ProcessingStatus.FAILED);
        jobs.saveAndFlush(job);
        clearIfCancelled(job);
        if (kind == ReviewKind.SCAN) return;
        boolean refused = reason == ReviewStopReason.AUTHORITY_CHANGED || reason == ReviewStopReason.PRACTICES_DISABLED;
        // A review that a recheck stopped before it admitted anything says so, never that it failed. A review that the
        // board review switch stopped ends partial only when it keeps a result: one its seal wrote, or one that capture
        // reused, also when its claim cancelled a later attempt. A seal that withheld every candidate still marks the
        // job admitted.
        var status = boardRefused
                ? keptResults(job) ? ReviewStatus.PARTIAL : ReviewStatus.CANCELLED
                : job.getStatus() == ReviewJobStatus.CANCELLED || (refused && !admitted)
                        ? ReviewStatus.CANCELLED
                        : refusal != null
                                ? ReviewStatus.PARTIAL
                                : completed
                                        ? runtimeStop != null ? ReviewStatus.PARTIAL : ReviewStatus.COMPLETE
                                        : executionStarted ? ReviewStatus.PARTIAL : ReviewStatus.FAILED;
        boolean unconfirmed = outcome == RefusalOutcome.COMPOSITION_UNCONFIRMED;
        var stop = boardRefused
                ? ReviewStopReason.BOARD_REVIEWS_OFF
                : refusal != null
                        ? refusal
                        : refused
                                ? reason
                                : unconfirmed
                                        ? ReviewStopReason.COMPOSITION_UNCONFIRMED
                                        : completed
                                                ? runtimeStop
                                                : job.getStatus() == ReviewJobStatus.TIMED_OUT
                                                        ? ReviewStopReason.TIMED_OUT
                                                        : reason;
        reviews.complete(
                job.getWorkspaceId(),
                job.getReviewId(),
                new ReviewCompletion(
                        status,
                        stop,
                        clock.instant(),
                        runs.requireFacts(job.run()).availableAt(),
                        completed && admitted));
    }

    /**
     * A cancelled review stores no result, so nothing reads the output of its job or the copy of the work after this
     * settlement. An erasure cancels the reviews of the work that it removes, and it cannot clear what an active job
     * still writes.
     */
    private void clearIfCancelled(ReviewJob job) {
        // Also a claim, a scan or the proxy cancels a job, for a reason that the review does not record as a request.
        if (job.getStatus() == ReviewJobStatus.CANCELLED)
            jobs.clearStepsWithoutResult(job.getWorkspaceId(), job.getId());
        if (jobs.isReviewCancelled(job.getWorkspaceId(), job.getReviewId()))
            outputs.clearSettled(job.getWorkspaceId(), List.of(job.getReviewId()));
    }

    private boolean keptResults(ReviewJob job) {
        return assignments.hasSavedResults(job);
    }

    private boolean readyForFeedbackOnly(ReviewJob job) {
        try {
            return assignments.readyForFeedbackOnly(job, assignments.load(job));
        } catch (JobPreparationException missingAssignment) {
            return false;
        }
    }

    /**
     * Whether a stage of the job recorded a stop for the board review switch: the composition claim withheld the destinations,
     * or staging or the seal withheld a practice.
     */
    private static boolean boardRefusalRecorded(ReviewJob job) {
        var capture = job.getCapture();
        if (capture == null || !ResultAdmissionService.isAdmitted(job)) return false;
        String off = ReviewStopReason.BOARD_REVIEWS_OFF.name();
        if (off.equals(capture.path("compositionClaim")
                .path("snapshot")
                .path("withholdOnly")
                .asString(""))) return true;
        for (var withheld : capture.path("withheld"))
            if (off.equals(withheld.path("reason").asString(""))) return true;
        return false;
    }
}
