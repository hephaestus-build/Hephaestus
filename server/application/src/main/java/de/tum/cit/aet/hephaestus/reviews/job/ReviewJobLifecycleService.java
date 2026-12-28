package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@NamedInterface(name = "jobs", propagate = false)
public class ReviewJobLifecycleService {

    private static final Set<ReviewJobStatus> ACTIVE_STATUSES = Set.of(ReviewJobStatus.QUEUED, ReviewJobStatus.RUNNING);

    private final ReviewJobRepository jobRepository;
    private final TransactionTemplate transactionTemplate;
    private final ReviewJobTelemetry jobTelemetry;
    private final AgentRuns runs;

    public ReviewJobLifecycleService(
            ReviewJobRepository jobRepository,
            TransactionTemplate transactionTemplate,
            ReviewJobTelemetry jobTelemetry,
            AgentRuns runs) {
        this.jobRepository = jobRepository;
        this.runs = runs;
        this.transactionTemplate = transactionTemplate;
        this.jobTelemetry = jobTelemetry;
    }

    /**
     * Idempotent when the job is already CANCELLED; throws 409 for any other terminal state.
     *
     * <p>The run's cancellation settles the calls that are still open in the status-transition transaction, so
     * accounting and the state change stand or fall together.
     */
    public ReviewJob cancel(Long workspaceId, UUID jobId) {
        return cancel(workspaceId, jobId, ReviewJobCancellationReason.CANCELLED_BY_REQUESTER);
    }

    /** As {@link #cancel(Long, UUID)}, for a cancel that the server decides and names. */
    public ReviewJob cancel(Long workspaceId, UUID jobId, ReviewJobCancellationReason reason) {
        return transactionTemplate.execute(status -> {
            var job = cancelTransition(workspaceId, jobId, reason);
            if (job == null) throw new EntityNotFoundException("ReviewJob", jobId.toString());
            if (job.getStatus() != ReviewJobStatus.CANCELLED)
                throw new ReviewJobStateConflictException("This review already finished. You cannot cancel it.");
            return job;
        });
    }

    /** A cancellation publication has no work left for a job that disappeared or ended in the meantime. */
    public void cancelIfActive(long workspaceId, UUID jobId, ReviewJobCancellationReason reason) {
        transactionTemplate.executeWithoutResult(status -> cancelTransition(workspaceId, jobId, reason));
    }

    private @Nullable ReviewJob cancelTransition(long workspaceId, UUID jobId, ReviewJobCancellationReason reason) {
        // The job can end, disappear or move to another attempt after the listener reads it. Decide under its lock.
        var job = jobRepository
                .findByIdAndWorkspaceIdForUpdate(jobId, workspaceId)
                .orElse(null);
        if (job == null || !ACTIVE_STATUSES.contains(job.getStatus())) return job;
        if (jobRepository.transitionToCancelled(jobId, Instant.now(), null, reason, ACTIVE_STATUSES) != 1)
            throw new IllegalStateException("The locked review job could not be cancelled");
        var fresh = jobRepository.findByIdAndWorkspaceId(jobId, workspaceId).orElseThrow();
        // The run ends with its job; its holder's next fenced write then changes nothing.
        runs.cancel(fresh.run());
        jobTelemetry.countStoppedAfterCommit(jobRepository.closeCalls(workspaceId, jobId));
        jobTelemetry.terminal(fresh, ReviewJobStatus.CANCELLED, ReviewJobTelemetry.age(fresh));
        return fresh;
    }

    void recordExecution(ReviewJob job) {
        Instant start = job.getExecutionStartedAt();
        Instant end = Instant.now();
        if (start != null && !end.isBefore(start))
            jobTelemetry.record(ReviewJobTelemetry.Phase.EXECUTION, Duration.between(start, end));
    }
}
