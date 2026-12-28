package de.tum.cit.aet.hephaestus.mentor.composer;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunKind;
import de.tum.cit.aet.hephaestus.agentruns.metrics.ReviewStageTelemetry;
import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFacts;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLease;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunState;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewCompositionClaim;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewCompositionContinuation;
import de.tum.cit.aet.hephaestus.mentor.runtime.Outcome;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.reviews.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.ProviderOutages;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobClaimService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobTerminal;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * A review's composition as a run of its review sandbox (ADR 0079, ADR 0069): the sandbox's composer loop calls the
 * model through the gateway and every composition route, and this kind claims the run, holds its inputs and ends it.
 *
 * <p>The claim records its decision in the job's capture, in the claim transaction. Every replica reads that same
 * decision. Its held input folder is a local cache of the admitted, retained capture.
 */
@Component
@ConditionalOnAgentRuntime
@ConditionalOnBooleanProperty(RuntimeRole.AGENT_ENABLED_PROPERTY)
public class ReviewComposeSandboxKind implements SandboxRunKind {
    private final ReviewJobClaimService claims;
    private final ResultAdmissionService admission;
    private final ReviewAttemptCustody custody;
    private final ReviewCompositionContinuation continuation;
    private final CompositionClosing closing;
    private final ReviewJobTerminal terminal;
    private final ProviderOutages outages;
    private final AgentRuns runs;
    private final ReviewStageTelemetry stages;
    private final ReviewCompositionClaim gateway;

    public ReviewComposeSandboxKind(
            ReviewJobClaimService claims,
            ResultAdmissionService admission,
            ReviewAttemptCustody custody,
            ReviewCompositionContinuation continuation,
            CompositionClosing closing,
            ReviewJobTerminal terminal,
            ProviderOutages outages,
            AgentRuns runs,
            ReviewCompositionClaim gateway,
            MeterRegistry meters,
            Tracer tracer) {
        this.claims = claims;
        this.admission = admission;
        this.custody = custody;
        this.continuation = continuation;
        this.closing = closing;
        this.terminal = terminal;
        this.outages = outages;
        this.runs = runs;
        this.gateway = gateway;
        this.stages = new ReviewStageTelemetry(meters, tracer);
    }

    @Override
    public AgentRunKind kind() {
        return AgentRunKind.REVIEW_COMPOSE;
    }

    @Override
    public AgentSandboxKind sandbox() {
        return AgentSandboxKind.REVIEW;
    }

    @Override
    public boolean claimed(AgentSandboxes.LiveSandbox sandbox, AgentRunLease lease) {
        var fence = lease.fence();
        return claims.claimLeased(fence)
                .map(started -> {
                    claims.startCompositionWindow(lease);
                    gateway.save(
                            new SandboxRun(sandbox, fence, lease.kind(), lease.attempt()),
                            started.job(),
                            new ReviewCompositionClaim.Decision(Instant.now(), started.withholdOnly(), false, null));
                    return true;
                })
                .orElse(false);
    }

    @Override
    public Optional<ProxyAttempt> attempt(SandboxRun run) {
        var fence = run.fence();
        var ref = new AgentRunRef(fence.runId(), fence.workspaceId());
        // Every request of the sandbox authenticates here, so it reads the claim, never the job's whole capture.
        return gateway.find(run)
                .filter(claimed -> claimed.decision().withholdOnly() == null
                        && !claimed.decision().withheld())
                .map(claimed -> new ProxyAttempt(
                        ProxyAttempt.Caller.REVIEW,
                        claimed.jobId(),
                        fence.workspaceId(),
                        fence.epoch(),
                        fence.runId(),
                        runs.facts(ref)
                                .map(AgentRunFacts::deadline)
                                .map(ReviewRunKind::compositionWorkDeadline)
                                .orElse(null)));
    }

    @Override
    public JsonNode context(SandboxRun run) {
        prepare(run);
        return JsonNodeFactory.instance.objectNode();
    }

    public record Prepared(ResultAdmissionService.Composing composing, ReviewCompositionClaim.Decision decision) {}

    /**
     * The run's job, with its inputs held: restored from what its admission retained, or staged empty when they were
     * erased or are gone. The first call of a claim that composes nothing withholds what is open, with the claim's
     * cause or the inputs' loss. The claim keeps the close result for each gateway replica.
     *
     * @throws StaleRunException when the run no longer holds its lease
     */
    public Prepared prepare(SandboxRun run) {
        var fence = run.fence();
        ResultAdmissionService.Composing composing;
        try {
            composing = admission.composing(fence);
        } catch (ResultAdmissionService.StaleAttemptException stale) {
            throw new StaleRunException(fence, stale);
        }
        var job = composing.job();
        var decision = gateway.require(run, job);
        var identity = composing.identity();
        var cause = decision.withholdOnly();
        if (decision.withheld() || cause != null) {
            custody.hold(identity, () -> continuation.stageWithoutInputs(job).staged());
            if (!decision.withheld() && cause != null)
                decision = gateway.withholdOnce(run, job, () -> closing.withholdOpen(job, identity, cause));
            return new Prepared(composing, decision);
        }
        try {
            custody.hold(identity, () -> {
                var restored = continuation.restore(job);
                // The routes of the composition render from the inputs that the restore just verified.
                var retained = restored.retained();
                if (retained != null) custody.retain(identity, retained);
                return restored.staged();
            });
        } catch (ReviewCompositionContinuation.InputsUnavailableException unavailable) {
            var stop = unavailable.erased() ? CompositionStop.INPUTS_ERASED : CompositionStop.INPUTS_GONE;
            custody.hold(identity, () -> continuation.stageWithoutInputs(job).staged());
            decision = gateway.withholdOnce(run, job, () -> closing.withholdOpen(job, identity, stop));
        }
        return new Prepared(composing, decision);
    }

    @Override
    public boolean end(SandboxRun run, Outcome outcome) {
        return end(run, outcome, null);
    }

    /** @param cause the passing cause that {@code close} answered the loop; only {@code PROVIDER} can be an outage */
    @Override
    public boolean end(SandboxRun run, Outcome outcome, @Nullable String cause) {
        var fence = run.fence();
        ResultAdmissionService.Composing composing;
        try {
            composing = admission.composing(fence);
        } catch (ResultAdmissionService.StaleAttemptException stale) {
            return endedBy(fence);
        }
        UUID jobId = composing.identity().jobId();
        var previous = MDC.getCopyOfContextMap();
        MDC.put(StructuredLogKeys.JOB_ID, jobId.toString());
        try {
            var decision = gateway.find(run, composing.job());
            boolean unrecorded = composing.job().compositionUnrecorded();
            boolean complete = unrecorded || outcome == Outcome.COMPLETED;
            boolean held = complete
                    ? terminal.completeComposed(jobId, fence)
                    : outages.handOnComposition(
                            composing.job(),
                            fence,
                            CompositionStop.PROVIDER.name().equals(cause));
            custody.release(composing.identity());
            if (held && decision.isPresent())
                stages.record(
                        ReviewStageTelemetry.Stage.COMPOSITION,
                        Duration.between(decision.get().started(), Instant.now()),
                        unrecorded
                                ? ReviewStageTelemetry.Outcome.FAILED
                                : complete ? ReviewStageTelemetry.Outcome.OK : ReviewStageTelemetry.Outcome.HANDED_ON);
            return held;
        } finally {
            if (previous == null) MDC.clear();
            else MDC.setContextMap(previous);
        }
    }

    /** Whether this claim already ended its run, as a repeated end of the same claim finds it. */
    private boolean endedBy(AgentRunFence fence) {
        return runs.facts(new AgentRunRef(fence.runId(), fence.workspaceId()))
                .filter(found -> found.state() == AgentRunState.ENDED && found.leaseEpoch() == fence.epoch())
                .isPresent();
    }
}
