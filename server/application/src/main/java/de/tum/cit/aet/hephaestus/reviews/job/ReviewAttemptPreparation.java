package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.metrics.ReviewStageTelemetry;
import de.tum.cit.aet.hephaestus.agentruns.practice.PracticeAgentRequest;
import de.tum.cit.aet.hephaestus.agentruns.practice.PracticeSandboxSpec;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModel;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.ReviewSandboxDefaults;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.ResourceLimits;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.SandboxSpec;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.reviews.answers.ReviewInputFiles;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.handler.DefaultReviewExecutionHandler;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.practice.PracticePiAdapter;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.SealResultsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import java.io.Serial;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Prepares a review attempt's sandbox: it captures the attempt's inputs, builds the spec of the runner that measures
 * them, and records their provenance before any provider call. Each write is fenced on the attempt's run, so a claim
 * that lost its run prepares nothing more. Every caller prepares an attempt the same way.
 */
@Component
@ConditionalOnAgentRuntime
@ConditionalOnBooleanProperty(RuntimeRole.AGENT_ENABLED_PROPERTY)
public class ReviewAttemptPreparation {

    private final ReviewJobRepository jobRepository;
    private final DefaultReviewExecutionHandler handler;
    private final ResultAdmissionService admission;
    private final PracticePiAdapter practiceAgent;
    private final AttemptTokenIssuer attemptTokenIssuer;
    private final ReviewSandboxDefaults sandboxDefaults;
    private final AttemptProvenance provenance;
    private final ReviewJobTelemetry jobTelemetry;
    private final JobEvidenceFiles evidenceFiles;
    private final AgentRunAuthority authority;
    private final RunModelAdmission models;
    private final ReviewInputFiles reviewInputs;

    public ReviewAttemptPreparation(
            ReviewJobRepository jobRepository,
            DefaultReviewExecutionHandler handler,
            ResultAdmissionService admission,
            PracticePiAdapter practiceAgent,
            AttemptTokenIssuer attemptTokenIssuer,
            ReviewSandboxDefaults sandboxDefaults,
            AttemptProvenance provenance,
            ReviewJobTelemetry jobTelemetry,
            JobEvidenceFiles evidenceFiles,
            AgentRunAuthority authority,
            RunModelAdmission models,
            ReviewInputFiles reviewInputs) {
        this.jobRepository = jobRepository;
        this.handler = handler;
        this.admission = admission;
        this.practiceAgent = practiceAgent;
        this.attemptTokenIssuer = attemptTokenIssuer;
        this.sandboxDefaults = sandboxDefaults;
        this.provenance = provenance;
        this.jobTelemetry = jobTelemetry;
        this.evidenceFiles = evidenceFiles;
        this.authority = authority;
        this.models = models;
        this.reviewInputs = reviewInputs;
    }

    /** The attempt's job, while {@code fence} still holds it. */
    ReviewJob owned(UUID jobId, AgentRunFence fence) {
        ReviewJob row = jobRepository.findById(jobId).orElse(null);
        if (row == null || !row.isHeldBy(fence)) throw new ResultAdmissionService.StaleAttemptException();
        return row;
    }

    /** A null spec means the attempt completed without its sandbox. */
    record PreparedSandbox(@Nullable SandboxSpec spec, PreparedJobInputs stagedInputs) {}

    PreparedSandbox prepare(
            UUID jobId,
            ReviewJob job,
            AgentRunFence fence,
            @Nullable FrozenRunModel model,
            AtomicReference<PreparationFailure.Stage> stage) {
        // The route's recheck can be minutes old once the preparation lock is held: every case rechecks before it
        // captures or restores anything.
        authority.check(fence, AuthorityBoundary.CONTEXT_READ);
        stage.set(PreparationFailure.Stage.INPUTS);

        var stop = job.getConfigSnapshot().get(ReviewJob.MEASUREMENT_STOP);
        if (stop != null && stop.isString()) {
            admission.finishInterrupted(
                    new ResultAdmissionService.AdmissionIdentity(
                            jobId, fence.workspaceId(), job.getAttempt(), fence.runId()),
                    ReviewStopReason.valueOf(stop.asString()));
            return new PreparedSandbox(null, new PreparedJobInputs(Map.of(), List.of(), List.of(), null, null));
        }
        var current = owned(jobId, fence);
        boolean ended = handler.endedEveryPractice(current);
        boolean feedbackOnly = ReviewSandboxBinding.feedback(current.getConfigSnapshot());
        if (ended && !feedbackOnly) {
            completeWithoutExecution(current);
            return new PreparedSandbox(null, new PreparedJobInputs(Map.of(), List.of(), List.of(), null, null));
        }
        int sessionLimit = model == null ? 0 : sessionLimit(job);
        var capture = jobTelemetry.stage(ReviewStageTelemetry.Stage.CAPTURE);
        PreparedJobInputs preparedInputs;
        try {
            preparedInputs = feedbackOnly
                    ? new PreparedJobInputs(Map.of(), List.of(), List.of(), null, null)
                    : switch (evidenceFiles.preparation(current)) {
                        case NEW -> handler.prepareInputs(current);
                        // A resume can wait for the folder, then rebuild it from the provider: it rechecks once it
                        // holds it.
                        case PUBLISHED ->
                            evidenceFiles.resume(current, () -> authority.check(fence, AuthorityBoundary.CONTEXT_READ));
                        case INTERRUPTED -> throw new FreshEpochRequired();
                        case UNAVAILABLE ->
                            throw new CheckoutUnverifiedException(
                                    CheckoutUnverifiedException.Reason.UNAVAILABLE,
                                    "The published review inputs are no longer held");
                    };
        } catch (AuthorityRefusedException refused) {
            capture.end(ReviewStageTelemetry.Outcome.AUTHORITY_CHANGED);
            throw refused;
        } catch (RuntimeException failed) {
            capture.end(ReviewStageTelemetry.Outcome.FAILED);
            throw failed;
        }
        capture.end(ReviewStageTelemetry.Outcome.OK);

        try {
            // Nothing runs when readiness refused, kept or found inapplicable every practice. Inputs without a
            // readiness report come only from a preparation that withheld every practice before capture.
            var report = preparedInputs.automatedReviewReadinessReport();
            if (report == null && !handler.endedEveryPractice(owned(jobId, fence)))
                throw new IllegalStateException("Inputs without a readiness report leave a practice open");
            if (!feedbackOnly && (report == null || report.decisions().stream().noneMatch(report::runs))) {
                stage.set(PreparationFailure.Stage.PROVENANCE);
                provenance.recordUnmeasured(owned(jobId, fence), fence, preparedInputs);
                completeWithoutExecution(owned(jobId, fence));
                return new PreparedSandbox(null, preparedInputs);
            }
            stage.set(PreparationFailure.Stage.CREDENTIAL);
            // Sandboxes access providers through the LLM proxy with an attempt-scoped credential.
            Instant started = owned(jobId, fence).getExecutionStartedAt();
            if (started == null) started = jobRepository.databaseClock();
            Instant workDeadline = workDeadline(started, model, feedbackOnly);
            Instant tokenExpiry = workDeadline.plus(SandboxLayout.GATEWAY_GRACE);
            String jobToken = attemptTokenIssuer.issueForReview(
                    jobId, job.getWorkspaceId(), fence.epoch(), fence.runId(), workDeadline, tokenExpiry);
            stage.set(PreparationFailure.Stage.SPEC);
            PracticeAgentRequest adapterRequest = model == null
                    ? new PracticeAgentRequest(null, null, null, null, null, jobToken, timeoutSeconds(null), false, 0)
                    : new PracticeAgentRequest(
                            model.protocol(),
                            model.upstreamModelId(),
                            model.contextWindow(),
                            model.maxOutputTokens(),
                            model.reasoningEffort(),
                            jobToken,
                            model.timeoutSeconds(),
                            model.forcedToolChoice(),
                            sessionLimit);

            var published = provenance.published(job, fence).orElse(null);
            PracticeSandboxSpec agentSpec = published == null
                    ? practiceAgent.buildSandboxSpec(adapterRequest)
                    : new PracticeSandboxSpec(
                            Objects.requireNonNull(published.image()),
                            published.command(),
                            published.environment(),
                            published.files(),
                            jobToken,
                            published.promptDigest());
            if (published == null) {
                var files = new HashMap<>(agentSpec.inputFiles());
                var held = owned(jobId, fence);
                files.putAll(
                        feedbackOnly
                                ? reviewInputs.feedbackOnly(held, workDeadline, sessionLimit, model)
                                : reviewInputs.build(held, preparedInputs, workDeadline, sessionLimit, model));
                agentSpec = new PracticeSandboxSpec(
                        agentSpec.image(),
                        agentSpec.command(),
                        agentSpec.environment(),
                        Map.copyOf(files),
                        agentSpec.gatewayToken(),
                        agentSpec.promptDigest());
            }
            SandboxSpec sandboxSpec = buildSandboxSpec(
                    jobId,
                    preparedInputs.filesOnDisk(),
                    preparedInputs.directories(),
                    agentSpec,
                    model,
                    workDeadline,
                    job.getAttempt());
            stage.set(PreparationFailure.Stage.PROVENANCE);
            if (published == null)
                provenance.record(
                        owned(jobId, fence),
                        fence,
                        preparedInputs,
                        new AttemptProvenance.Program(
                                sandboxSpec.inputFiles(),
                                agentSpec.promptDigest(),
                                agentSpec.image(),
                                agentSpec.command(),
                                agentSpec.environment()),
                        started);
            return new PreparedSandbox(sandboxSpec, preparedInputs);
        } catch (RuntimeException exception) {
            preparedInputs.close();
            throw exception;
        }
    }

    private void completeWithoutExecution(ReviewJob job) {
        try {
            admission.sealUnmeasured(
                    new ResultAdmissionService.AdmissionIdentity(
                            job.getId(), job.getWorkspaceId(), job.getAttempt(), job.getRunId()),
                    SealResultsRequestDTO.ofServer(job.getReviewId(), job.getId(), job.getAttempt()));
        } catch (AuthorityRefusedException refused) {
            // The evidence folder's recheck refused: authority narrowed, and the preparation did not fail.
            throw refused;
        } catch (RuntimeException failure) {
            throw new JobPreparationException("Could not complete the prepared review inputs", failure);
        }
    }

    public static @Nullable FrozenRunModel measurementModel(JsonNode snapshot, RunModelAdmission models) {
        return ReviewJob.withoutModel(snapshot) ? null : models.read(snapshot);
    }

    static @Nullable FrozenRunModel sandboxModel(JsonNode snapshot, RunModelAdmission models) {
        var config = ReviewSandboxBinding.activeModelConfig(snapshot);
        return config == null ? null : models.read(config);
    }

    public static int timeoutSeconds(@Nullable FrozenRunModel model) {
        return model == null ? Math.toIntExact(ResourceLimits.MAX_RUNTIME.toSeconds()) : model.timeoutSeconds();
    }

    static Instant workDeadline(Instant started, @Nullable FrozenRunModel model) {
        return started.plusSeconds(timeoutSeconds(model)).truncatedTo(ChronoUnit.SECONDS);
    }

    static Instant workDeadline(Instant started, @Nullable FrozenRunModel model, boolean feedbackOnly) {
        return feedbackOnly
                ? started.plusSeconds(Math.min(180, timeoutSeconds(model))).truncatedTo(ChronoUnit.SECONDS)
                : workDeadline(started, model);
    }

    /**
     * A database read, not the persistence context: the publication reply can be lost after commit. Empty when the
     * attempt does not hold the job; whether its lease is live is the caller's question to Agent Runs.
     */
    Optional<Boolean> published(UUID jobId, AgentRunFence fence) {
        return jobRepository.hasPublishedPreparation(
                jobId, fence.workspaceId(), fence.runId(), ReviewRunKind.attempt(fence.epoch()));
    }

    /** Only the next fenced epoch can go on: it replaces an incomplete publication, or its claim reserves sessions. */
    static final class FreshEpochRequired extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        private final AgentRuns.Charge charge;

        FreshEpochRequired() {
            this(AgentRuns.Charge.SPEND);
        }

        private FreshEpochRequired(AgentRuns.Charge charge) {
            this.charge = charge;
        }

        AgentRuns.Charge charge() {
            return charge;
        }
    }

    /**
     * The sessions that the attempt's claim reserved (ReviewJobClaimService). A claim that found no open practice
     * reserved none and asked no pool. If a practice is open after all, the run goes back without a spent retry, and
     * its next claim asks the pool.
     */
    private int sessionLimit(ReviewJob job) {
        int reserved = models.sessionLimit(
                Objects.requireNonNull(ReviewSandboxBinding.activeModelConfig(job.getConfigSnapshot())));
        if (reserved < 1) throw new FreshEpochRequired(AgentRuns.Charge.FREE);
        return reserved;
    }

    private SandboxSpec buildSandboxSpec(
            UUID jobId,
            Map<String, Path> handlerFilesOnDisk,
            List<EvidenceDirectory> handlerDirectories,
            PracticeSandboxSpec agentSpec,
            @Nullable FrozenRunModel model,
            Instant workDeadline,
            int attempt) {
        ResourceLimits limits = sandboxDefaults.forAttempt(Duration.ofSeconds(timeoutSeconds(model)));

        return new SandboxSpec(
                jobId,
                attempt,
                agentSpec.image(),
                agentSpec.command(),
                agentSpec.environment(),
                agentSpec.gatewayToken(),
                limits,
                workDeadline,
                agentSpec.inputFiles(),
                handlerFilesOnDisk,
                handlerDirectories);
    }
}
