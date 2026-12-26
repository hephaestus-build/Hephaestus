package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import java.time.Instant;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Ends an attempt whose folder a server could not rebuild while it admitted the attempt's results: the capture failure
 * that a capture-stage {@link PreparationFailure} records, with the same diagnosis on the job. The write is fenced on
 * the attempt's run and epoch, so a stale attempt writes nothing. While the provider pauses the tool, the server could
 * not fetch the folder's commit: the job then waits for the end of the pause instead.
 */
@Component
@ConditionalOnAgentRuntime
@NamedInterface(name = "jobs", propagate = false)
public class AttemptCaptureFailures {
    private final ReviewJobRepository jobs;
    private final AgentRuns runs;
    private final ReviewRunKind reviewRuns;
    private final ReviewJobTelemetry telemetry;
    private final ObjectMapper mapper;
    private final TransactionTemplate transactions;

    AttemptCaptureFailures(
            ReviewJobRepository jobs,
            AgentRuns runs,
            ReviewRunKind reviewRuns,
            ReviewJobTelemetry telemetry,
            ObjectMapper mapper,
            PlatformTransactionManager transactions) {
        this.jobs = jobs;
        this.runs = runs;
        this.reviewRuns = reviewRuns;
        this.telemetry = telemetry;
        this.mapper = mapper;
        this.transactions = new TransactionTemplate(transactions);
    }

    /** @return whether this call ended the attempt; false when its run or attempt no longer holds the job */
    @WorkspaceAgnostic("The attempt credential supplies the workspace; every write is fenced on it")
    public boolean fail(AdmissionIdentity identity, CheckoutUnverifiedException failure) {
        var preparation = PreparationFailure.of(PreparationFailure.Stage.INPUTS, failure);
        var fence =
                new AgentRunFence(identity.runId(), identity.workspaceId(), ReviewRunKind.epoch(identity.attempt()));
        var paused = jobs.findByIdAndWorkspaceId(identity.jobId(), identity.workspaceId())
                .filter(reviewRuns::toolPaused);
        if (paused.isPresent()) {
            boolean held = Boolean.TRUE.equals(transactions.execute(status -> reviewRuns.requeue(
                    identity.jobId(),
                    fence,
                    AgentRuns.Charge.FREE,
                    ReviewSourceHold.INTERVAL,
                    AgentRunHold.SOURCE_PAUSED)));
            if (held) telemetry.preparationFailed(paused.get(), preparation, "REQUEUED");
            return held;
        }
        Boolean ended = transactions.execute(status -> {
            int updated = jobs.transitionStatusOwnedBy(
                    identity.jobId(),
                    ReviewJobStatus.FAILED,
                    Instant.now(),
                    preparation.message(),
                    identity.runId(),
                    identity.attempt());
            if (updated == 0) return false;
            ReviewJobTerminal.endRun(runs, fence, ReviewJobStatus.FAILED);
            jobs.recordPreparationFailure(
                    identity.jobId(),
                    identity.workspaceId(),
                    identity.attempt(),
                    identity.runId(),
                    preparation.diagnosis(mapper, identity.attempt()));
            return true;
        });
        if (!Boolean.TRUE.equals(ended)) return false;
        jobs.findByIdAndWorkspaceId(identity.jobId(), identity.workspaceId())
                .ifPresent(job -> telemetry.preparationFailed(job, preparation, ReviewJobStatus.FAILED.name()));
        return true;
    }
}
