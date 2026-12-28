package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunKind;
import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLease;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import java.time.Duration;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * The server side of a review's measurement in its own sandbox: the {@code REVIEW} run kind. Its claim starts the job;
 * the first request of the run prepares the attempt and serves the runner that
 * measures it. The attempt's inputs and its gateway session live until its run ends.
 */
@Component
@ConditionalOnAgentRuntime
@ConditionalOnBooleanProperty(RuntimeRole.AGENT_ENABLED_PROPERTY)
@Profile("!specs & !cds-training")
public class ReviewSandboxRuns implements SandboxRunKind {

    private final ReviewJobClaimService claims;
    private final ReviewAttemptCustody custody;
    private final ReviewJobRepository jobs;
    private final AttemptCopyReceipts receipts;
    private final ReviewAttemptResults results;
    private final ReviewRunKind reviewRuns;
    private final AgentRuns runs;
    private final ReviewAttemptMeasurements measurements;
    private final AgentRunAuthority authority;
    private final RunModelAdmission models;

    public ReviewSandboxRuns(
            ReviewJobClaimService claims,
            ReviewAttemptCustody custody,
            ReviewJobRepository jobs,
            ReviewAttemptResults results,
            ReviewRunKind reviewRuns,
            AgentRuns runs,
            AttemptCopyReceipts receipts,
            ReviewAttemptMeasurements measurements,
            AgentRunAuthority authority,
            RunModelAdmission models) {
        this.claims = claims;
        this.custody = custody;
        this.jobs = jobs;
        this.results = results;
        this.reviewRuns = reviewRuns;
        this.runs = runs;
        this.receipts = receipts;
        this.measurements = measurements;
        this.authority = authority;
        this.models = models;
    }

    @Override
    public AgentRunKind kind() {
        return AgentRunKind.REVIEW;
    }

    @Override
    public AgentSandboxKind sandbox() {
        return AgentSandboxKind.REVIEW;
    }

    /** An admitted review measures nothing again: its claim hands it on to the run that composes it. */
    @Override
    public boolean claimed(AgentSandboxes.LiveSandbox sandbox, AgentRunLease lease) {
        var fence = lease.fence();
        var started = claims.claimLeased(fence);
        if (started.isEmpty()
                || !ResultAdmissionService.isContinuation(started.get().job())) return started.isPresent();
        if (reviewRuns.continueToCompose(started.get().job().getId(), fence).isEmpty())
            throw new IllegalStateException("The claimed attempt lost its job under its lock");
        return false;
    }

    /** No model call before the attempt's execution started: its work deadline counts from there. */
    @Override
    public Optional<ProxyAttempt> attempt(SandboxRun run) {
        // Every request of the sandbox authenticates here, so it reads the job's attempt, never its capture.
        return jobs.findCallByRun(run.fence().runId(), run.fence().workspaceId())
                .filter(job -> job.isHeldBy(
                        run.fence().runId(), ReviewRunKind.attempt(run.fence().epoch())))
                .flatMap(job -> Optional.ofNullable(job.executionStartedAt())
                        .map(started -> new ProxyAttempt(
                                ProxyAttempt.Caller.REVIEW,
                                job.id(),
                                job.workspaceId(),
                                run.fence().epoch(),
                                job.runId(),
                                ReviewAttemptPreparation.workDeadline(
                                        started,
                                        ReviewAttemptPreparation.measurementModel(job.configSnapshot(), models)))));
    }

    /** The attempt's local archive, held while the replica serves its workspace. Its lookup ends a run whose authority narrowed while it was prepared. */
    SandboxGatewaySessions.Session session(SandboxRun run) {
        try {
            return measurements.get(run);
        } catch (AuthorityRefusedException refused) {
            authority.endRefused(run.fence(), refused);
            throw refused;
        }
    }

    @Override
    public boolean end(SandboxRun run, Outcome outcome, @Nullable String cause, @Nullable String answer) {
        var fence = run.fence();
        var job = jobs.findByRunIdAndWorkspaceId(fence.runId(), fence.workspaceId())
                .orElse(null);
        if (job == null) return true;
        var attempt = new AdmissionIdentity(
                job.getId(), job.getWorkspaceId(), ReviewRunKind.attempt(fence.epoch()), fence.runId());
        var scope = new ReviewJobLogScope(job, fence);
        try {
            if (!job.isHeldBy(fence)) return true;
            reviewRuns.recordExecution(job);
            if (outcome == Outcome.HANDED_ON && "WORKFLOW_FAILED".equals(cause))
                return requeueWorkflowFailure(job, fence, answer);
            if (answer != null) return SandboxRunKind.super.end(run, outcome, cause, answer);
            if (outcome == Outcome.HANDED_ON && "DEADLINE".equals(cause)) return results.deadline(job, fence);
            if (outcome == Outcome.HANDED_ON && "NOT_CAPTURED".equals(cause)) return results.invalidCapture(job, fence);
            if (outcome == Outcome.HANDED_ON
                    && cause != null
                    && switch (cause) {
                        case "PROVIDER_UNAVAILABLE", "SERVER_UNAVAILABLE", "BUDGET" -> true;
                        default -> false;
                    }) return results.waitForAvailability(job, fence, cause);
            var charge = reviewRuns.progressed(job) ? AgentRuns.Charge.FREE : AgentRuns.Charge.SPEND;
            return reviewRuns.requeue(job.getId(), fence, charge, Duration.ZERO, null);
        } finally {
            scope.close();
            custody.release(attempt);
        }
    }

    private boolean requeueWorkflowFailure(ReviewJob job, AgentRunFence fence, @Nullable String answer) {
        var spent = runs.requireFacts(fence.run()).spentAttempts();
        boolean progress = reviewRuns.progressed(job);
        // A seal takes the team lock before the parent and the job. Let it acquire those locks in order.
        if (!progress && reviewRuns.retriesSpent(spent) && results.finishIncomplete(job, fence)) return true;
        receipts.holdCopyAdmission();
        jobs.lockParentOfJob(job.getId());
        var diagnosis = RunnerEnd.workflowFailure(job.getAttempt(), spent, answer);
        if (jobs.recordDiagnosis(
                        job.getId(),
                        job.getWorkspaceId(),
                        job.getAttempt(),
                        fence.runId(),
                        RunnerEnd.WORKFLOW_FAILURE_KEY,
                        diagnosis)
                == 0) return false;
        var charge = progress ? AgentRuns.Charge.FREE : AgentRuns.Charge.SPEND;
        return reviewRuns.requeue(job.getId(), fence, charge, Duration.ZERO, null);
    }

    @Override
    public boolean end(SandboxRun run, Outcome outcome, @Nullable String cause) {
        return end(run, outcome, cause, null);
    }

    @Override
    public boolean end(SandboxRun run, Outcome outcome) {
        return end(run, outcome, null);
    }
}
