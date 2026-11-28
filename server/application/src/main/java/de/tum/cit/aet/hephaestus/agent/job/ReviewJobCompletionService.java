package de.tum.cit.aet.hephaestus.agent.job;

import de.tum.cit.aet.hephaestus.agent.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.agent.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.agent.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewCancellationRequested;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewService;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewWriteGuard;
import java.time.Clock;
import java.util.Objects;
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
    private final ReviewJobRepository jobs;
    private final ReviewWriteGuard writeGuard;
    private final ReviewJobAssignments assignments;
    private final ReviewAssignmentStore members;
    private final ReviewService reviews;
    private final ReviewJobLifecycleService lifecycle;
    private final TransactionTemplate transactions;
    private final Clock clock;

    @Scheduled(fixedDelay = 10, timeUnit = TimeUnit.SECONDS)
    @SchedulerLock(name = "practice-job-completion", lockAtMostFor = "PT2M", lockAtLeastFor = "PT1S")
    @WorkspaceAgnostic("Enumerates bounded terminal job identities; each settlement carries its workspace")
    public void tick() {
        for (var candidate : jobs.findTerminalForProcessing(100))
            try {
                transactions.executeWithoutResult(status -> settle(candidate));
            } catch (RuntimeException failure) {
                log.warn(
                        "Review processing could not settle: jobId={}, failure={}",
                        candidate.getId(),
                        failure.getClass().getSimpleName());
            }
    }

    // Each job cancel commits on its own, and the sandbox stop runs outside any transaction.
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void cancel(ReviewCancellationRequested event) {
        for (var job : jobs.findByReviewIdAndWorkspaceIdOrderByAvailableAtAsc(event.reviewId(), event.workspaceId()))
            if (job.getStatus() == ReviewJobStatus.QUEUED || job.getStatus() == ReviewJobStatus.RUNNING)
                lifecycle.cancel(event.workspaceId(), job.getId());
    }

    private void settle(ReviewJobRepository.CompletionCandidate candidate) {
        writeGuard.lock(candidate.getWorkspaceId(), candidate.getReviewId());
        var job = jobs.findByIdAndWorkspaceIdForUpdate(candidate.getId(), candidate.getWorkspaceId())
                .orElse(null);
        if (job == null
                || job.getStatus() == ReviewJobStatus.QUEUED
                || job.getStatus() == ReviewJobStatus.RUNNING
                || (job.getProcessingStatus() != ProcessingStatus.NONE
                        && job.getProcessingStatus() != ProcessingStatus.PENDING)) return;
        var review = assignments.review(job);
        boolean admitted = ResultAdmissionService.isAdmitted(job);
        var output = job.getOutput();
        var outcome = output == null ? "" : output.path("outcome").asString();
        // The composition claim clears the attempt clock. The measuring run's recorded outcome still proves it ran.
        boolean executionStarted = job.getExecutionStartedAt() != null
                || (admitted
                        && output != null
                        && output.path(ReviewJobTerminal.MEASURED).isObject());
        var reason = job.getStatus() == ReviewJobStatus.CANCELLED
                ? job.getCancellationReason() == ReviewJobCancellationReason.NO_SANDBOX_ROOM
                        ? ReviewStopReason.NO_SANDBOX_ROOM
                        : job.getCancellationReason() == ReviewJobCancellationReason.TEAM_AI_NOT_PERMITTED
                                ? ReviewStopReason.TEAM_AI_NOT_PERMITTED
                                : ReviewStopReason.CANCELLED
                : job.getStatus() == ReviewJobStatus.TIMED_OUT
                        ? ReviewStopReason.TIMED_OUT
                        : RefusalOutcome.PROVIDER_UNAVAILABLE.name().equals(outcome)
                                ? ReviewStopReason.PROVIDER_UNAVAILABLE
                                : RefusalOutcome.AUTHORITY_CHANGED.name().equals(outcome)
                                        ? ReviewStopReason.AUTHORITY_CHANGED
                                        : !executionStarted
                                                        || Objects.equals(
                                                                job.getExitCode(),
                                                                SandboxLayout.EXIT_WORKSPACE_UNPREPARED)
                                                ? ReviewStopReason.PREPARATION_FAILED
                                                : ReviewStopReason.EXECUTION_FAILED;
        // A cancel for room or for the team AI rule ends the practices whether or not a server claimed the job, so a
        // scan stops binding them and each practice says why it has no result.
        if (!admitted
                && (job.getStatus() != ReviewJobStatus.CANCELLED
                        || job.getStartedAt() != null
                        || reason == ReviewStopReason.NO_SANDBOX_ROOM
                        || reason == ReviewStopReason.TEAM_AI_NOT_PERMITTED
                        || assignments.hasStaged(job)))
            for (var assignment : job.getInput().assignments())
                members.fail(
                        job.getWorkspaceId(),
                        assignment,
                        job.getId(),
                        ReviewWithholdings.unmeasured(reason),
                        "The execution ended without an admitted result (" + reason.name() + ").");
        var capture = job.getCapture();
        boolean runtimeIncomplete =
                admitted && capture != null && !capture.path("nonResults").isEmpty();
        if (runtimeIncomplete) {
            var pinned = assignments.load(job);
            for (var nonResult : Objects.requireNonNull(capture).path("nonResults")) {
                var assignment = pinned.stream()
                        .filter(value -> value.practiceSlug()
                                .equals(nonResult.path("practiceSlug").asString()))
                        .findFirst()
                        .orElseThrow();
                var runtimeReason =
                        ReviewStopReason.valueOf(nonResult.path("reason").asString());
                members.fail(
                        job.getWorkspaceId(),
                        assignment.id(),
                        job.getId(),
                        ReviewWithholdings.unmeasured(runtimeReason),
                        "Runtime execution ended without a result for this practice (" + runtimeReason.name() + ").");
            }
        }
        boolean completed = job.getStatus() == ReviewJobStatus.COMPLETED;
        job.setProcessingStatus(completed ? ProcessingStatus.DONE : ProcessingStatus.FAILED);
        jobs.saveAndFlush(job);
        if (review.kind() == ReviewKind.SCAN) return;
        // A refusal before measuring has its own reason: too little evidence, or more than a sandbox holds.
        var refusal = RefusalOutcome.INSUFFICIENT_EVIDENCE.name().equals(outcome)
                ? ReviewStopReason.READINESS_REFUSED
                : RefusalOutcome.WORKSPACE_REFUSED.name().equals(outcome) ? ReviewStopReason.EVIDENCE_TOO_LARGE : null;
        boolean authorityChanged = reason == ReviewStopReason.AUTHORITY_CHANGED;
        // A composition that the team AI rule kept from its model withheld every destination; the results stay. A
        // measurement that timed out can still be composed, and the composition then keeps its measured status.
        boolean teamWithheld = admitted && job.getStatus() != ReviewJobStatus.CANCELLED && teamWithheldComposition(job);
        // A review stopped for its access before it measured anything says so, never that the review failed.
        var status = job.getStatus() == ReviewJobStatus.CANCELLED || (authorityChanged && !admitted)
                ? ReviewStatus.CANCELLED
                : refusal != null || teamWithheld
                        ? ReviewStatus.PARTIAL
                        : completed
                                ? runtimeIncomplete ? ReviewStatus.PARTIAL : ReviewStatus.COMPLETE
                                : admitted || job.getExecutionStartedAt() != null
                                        ? ReviewStatus.PARTIAL
                                        : ReviewStatus.FAILED;
        boolean unconfirmed = RefusalOutcome.COMPOSITION_UNCONFIRMED.name().equals(outcome);
        var stop = refusal != null
                ? refusal
                : teamWithheld
                        ? ReviewStopReason.TEAM_AI_NOT_PERMITTED
                        : authorityChanged
                                ? ReviewStopReason.AUTHORITY_CHANGED
                                : unconfirmed
                                        ? ReviewStopReason.COMPOSITION_UNCONFIRMED
                                        : completed
                                                ? runtimeIncomplete ? ReviewStopReason.EXECUTION_INCOMPLETE : null
                                                : job.getStatus() == ReviewJobStatus.TIMED_OUT
                                                        ? ReviewStopReason.TIMED_OUT
                                                        : reason;
        reviews.complete(
                job.getWorkspaceId(),
                review.id(),
                new ReviewCompletion(status, stop, clock.instant(), job.getAvailableAt()));
    }

    /** Whether the composition claim withheld the job's destinations for the team AI rule. */
    private static boolean teamWithheldComposition(ReviewJob job) {
        var capture = job.getCapture();
        return capture != null
                && CompositionStop.TEAM_AI_NOT_PERMITTED
                        .name()
                        .equals(capture.path("compositionClaim")
                                .path("snapshot")
                                .path("withholdOnly")
                                .asString(""));
    }
}
