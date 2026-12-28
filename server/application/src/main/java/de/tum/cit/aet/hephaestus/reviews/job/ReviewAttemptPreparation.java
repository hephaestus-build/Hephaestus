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
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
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
import de.tum.cit.aet.hephaestus.work.evidence.AutomatedReviewReadinessReport;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CheckoutKey;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import java.io.IOException;
import java.io.Serial;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Prepares a review attempt's sandbox: it captures the attempt's inputs, builds the spec of the runner that measures
 * them, and records their provenance before any provider call. Each write is fenced on the attempt's run, so a claim
 * that lost its run prepares nothing more. Every caller prepares an attempt the same way.
 */
@Component
@ConditionalOnAgentRuntime
@ConditionalOnBooleanProperty(RuntimeRole.AGENT_ENABLED_PROPERTY)
public class ReviewAttemptPreparation {

    private static final Logger log = LoggerFactory.getLogger(ReviewAttemptPreparation.class);

    private final ReviewJobRepository jobRepository;
    private final DefaultReviewExecutionHandler handler;
    private final ResultAdmissionService admission;
    private final PracticePiAdapter practiceAgent;
    private final AttemptTokenIssuer attemptTokenIssuer;
    private final ReviewSandboxDefaults sandboxDefaults;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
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
            TransactionTemplate transactionTemplate,
            ObjectMapper objectMapper,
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
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper;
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

    /**
     * @param spec null when nothing is left to measure, and the attempt sealed without its sandbox
     * @param sealedStaged whether that seal admitted a result that an earlier attempt staged, whose feedback is then
     *     composed
     */
    record PreparedSandbox(@Nullable SandboxSpec spec, PreparedJobInputs stagedInputs, boolean sealedStaged) {}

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

        admission.restartAfterCopyLoss(
                new ResultAdmissionService.AdmissionIdentity(
                        jobId, fence.workspaceId(), job.getAttempt(), fence.runId()),
                false);
        var stop = job.getConfigSnapshot().get(ReviewJob.MEASUREMENT_STOP);
        if (stop != null && stop.isString()) {
            admission.finishInterrupted(
                    new ResultAdmissionService.AdmissionIdentity(
                            jobId, fence.workspaceId(), job.getAttempt(), fence.runId()),
                    ReviewStopReason.valueOf(stop.asString()));
            boolean staged = admission.admittedResults(owned(jobId, fence));
            return new PreparedSandbox(null, new PreparedJobInputs(Map.of(), List.of(), List.of(), null, null), staged);
        }
        // Keeping a result, staging one and withholding a practice commit at capture, at practice start or at staging.
        // If an earlier attempt ended every practice and then failed or was lost, this one has nothing left to capture.
        // Staging kept the inputs that a staged result's composition reads.
        if (handler.endedEveryPractice(owned(jobId, fence))) {
            boolean staged = completeWithoutExecution(owned(jobId, fence));
            return new PreparedSandbox(null, new PreparedJobInputs(Map.of(), List.of(), List.of(), null, null), staged);
        }
        int sessionLimit = model == null ? 0 : sessionLimit(job);
        var capture = jobTelemetry.stage(ReviewStageTelemetry.Stage.CAPTURE);
        PreparedJobInputs preparedInputs;
        try {
            ReviewJob current = owned(jobId, fence);
            preparedInputs = switch (evidenceFiles.preparation(current)) {
                case NEW -> handler.prepareInputs(current);
                // A resume can wait for the folder, then rebuild it from the provider: it rechecks once it holds it.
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
            if (report == null || report.decisions().stream().noneMatch(report::runs)) {
                stage.set(PreparationFailure.Stage.PROVENANCE);
                persistPreparedEvidence(jobId, fence, job.getWorkspaceId(), job.getAttempt(), preparedInputs);
                boolean staged = completeWithoutExecution(owned(jobId, fence));
                return new PreparedSandbox(null, preparedInputs, staged);
            }
            stage.set(PreparationFailure.Stage.CREDENTIAL);
            // Sandboxes access providers through the LLM proxy with an attempt-scoped credential.
            Instant started = owned(jobId, fence).getExecutionStartedAt();
            if (started == null) started = jobRepository.databaseClock();
            Instant workDeadline = workDeadline(started, model);
            Instant tokenExpiry = workDeadline.plus(SandboxLayout.RESULT_UPLOAD_GRACE);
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

            JsonNode previous = job.getCapture();
            Program published = null;
            if (previous != null
                    && previous.path("attempt").asInt(-1) == job.getAttempt()
                    && fence.runId().toString().equals(previous.path("runId").asString(null))) {
                published = objectMapper.treeToValue(previous.path("program"), Program.class);
                if (published == null
                        || !programDigest(published)
                                .equals(previous.path("programDigest").asString(null)))
                    throw new CheckoutUnverifiedException(
                            CheckoutUnverifiedException.Reason.MISMATCH,
                            "The published execution plan differs from its digest");
            }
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
                files.putAll(
                        reviewInputs.build(owned(jobId, fence), preparedInputs, workDeadline, sessionLimit, model));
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
            var program = new Program(
                    sandboxSpec.inputFiles(),
                    agentSpec.promptDigest(),
                    agentSpec.image(),
                    agentSpec.command(),
                    agentSpec.environment());
            if (published != null) {
                endedBefore(job);
            } else {
                persistProvenanceDigests(jobId, fence, job.getAttempt(), preparedInputs, program, started);
            }
            return new PreparedSandbox(sandboxSpec, preparedInputs, false);
        } catch (RuntimeException exception) {
            preparedInputs.close();
            throw exception;
        }
    }

    /**
     * Input publication is decided before completion; a failure here is an ordinary preparation stop.
     *
     * @return whether the seal admitted a result that an earlier attempt staged
     */
    private boolean completeWithoutExecution(ReviewJob job) {
        try {
            return admission.sealUnmeasured(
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

    public static int timeoutSeconds(@Nullable FrozenRunModel model) {
        return model == null ? Math.toIntExact(ResourceLimits.MAX_RUNTIME.toSeconds()) : model.timeoutSeconds();
    }

    static Instant workDeadline(Instant started, @Nullable FrozenRunModel model) {
        return started.plusSeconds(timeoutSeconds(model)).truncatedTo(ChronoUnit.SECONDS);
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

    /** The baseline belongs to the execution's frozen checkpoint, even after that execution made progress. */
    static int endedBefore(ReviewJob job) {
        JsonNode capture = job.getCapture();
        if (capture != null
                && capture.path("attempt").asInt(-1) == job.getAttempt()
                && job.getRunId().toString().equals(capture.path("runId").asString(null))
                && capture.path("endedBefore").asInt(-1) >= 0)
            return capture.path("endedBefore").asInt();
        throw new FreshEpochRequired();
    }

    void persistPreparedEvidence(
            UUID jobId, AgentRunFence fence, long workspaceId, int attempt, PreparedJobInputs preparedInputs) {
        if (workspaceId != fence.workspaceId())
            throw new IllegalArgumentException("The capture belongs to another workspace");
        ReviewJob current = owned(jobId, fence);
        JsonNode existing = current.getCapture();
        if (existing != null
                && existing.path("attempt").asInt(-1) == attempt
                && fence.runId().toString().equals(existing.path("runId").asString(null))) return;
        persistProvenanceDigests(
                jobId, fence, attempt, preparedInputs, new Program(Map.of(), null, null, List.of(), Map.of()), null);
    }

    private record Program(
            Map<String, byte[]> files,
            @Nullable String promptDigest,
            @Nullable String image,
            List<String> command,
            Map<String, String> environment) {}

    /**
     * The sessions that the attempt's claim reserved (ReviewJobClaimService). A claim that found no open practice
     * reserved none and asked no pool. If a practice is open after all, the run goes back without a spent retry, and
     * its next claim asks the pool.
     */
    private int sessionLimit(ReviewJob job) {
        int reserved = models.sessionLimit(job.getConfigSnapshot());
        if (reserved < 1) throw new FreshEpochRequired(AgentRuns.Charge.FREE);
        return reserved;
    }

    /** The adapter's stable execution plan. Credentials and request trace context are supplied separately. */
    private String programDigest(Program program) {
        var plan = objectMapper.createObjectNode();
        plan.put("image", program.image());
        plan.put("promptDigest", program.promptDigest());
        plan.put("filesDigest", ProvenanceDigest.rootDigestHex(program.files()));
        plan.set("command", objectMapper.valueToTree(program.command()));
        plan.set("environment", objectMapper.valueToTree(new TreeMap<>(program.environment())));
        return ProvenanceDigest.sha256Hex(objectMapper.writeValueAsBytes(plan));
    }

    // Persist provenance before provider execution; results without their original input identity cannot be admitted.
    private void persistProvenanceDigests(
            UUID jobId,
            AgentRunFence fence,
            int attempt,
            PreparedJobInputs inputs,
            Program program,
            @Nullable Instant started) {
        var inputFiles = program.files();
        var inputPaths = inputs.filesOnDisk();
        var inputDirectories = inputs.directories();
        String inputsDigest = ProvenanceDigest.inputsDigestHex(inputFiles, inputPaths, inputDirectories, jobId);
        JsonNode capture = capture(snapshotMetadata(inputFiles, inputPaths), inputs.automatedReviewReadinessReport());
        var stamp = capture instanceof ObjectNode object ? object : objectMapper.createObjectNode();
        ReviewJob current = owned(jobId, fence);
        keepAbsent(stamp, current.getCapture());
        if (inputs.unreadIssues() != null && !inputs.unreadIssues().isEmpty())
            stamp.set("unreadIssues", objectMapper.valueToTree(inputs.unreadIssues()));
        int baseline = admission.endedPractices(current);
        stamp.put("attempt", attempt);
        stamp.put("runId", fence.runId().toString());
        stamp.put("endedBefore", baseline);
        stamp.put("programDigest", programDigest(program));
        stamp.set("program", objectMapper.valueToTree(program));
        reviewInputs.retainMetadata(stamp, program.files());
        if (program.image() != null) stamp.put("image", program.image());
        if (program.promptDigest() != null) stamp.put("promptDigest", program.promptDigest());
        stamp.put("inputsDigest", inputsDigest);
        Instant expiry = inputs.copiesExpireAt();
        if (expiry != null) stamp.put(JobEvidenceFiles.COPIES_EXPIRE_AT, expiry.toString());
        stamp.set(
                "directories",
                objectMapper.valueToTree(
                        inputDirectories.stream().map(EvidenceDirectory::target).toList()));
        stamp.set(
                JobEvidenceFiles.CHECKOUTS,
                objectMapper.valueToTree(JobEvidenceFiles.checkoutDigests(inputDirectories)));
        var checkoutKeys = new TreeMap<String, CheckoutKey>();
        for (EvidenceDirectory directory : inputDirectories) {
            CheckoutKey key = directory.checkout();
            if (key != null) checkoutKeys.put(directory.target(), key);
        }
        stamp.set(JobEvidenceFiles.CHECKOUT_KEYS, objectMapper.valueToTree(checkoutKeys));
        transactionTemplate.executeWithoutResult(status -> {
            if (jobRepository.updateCapture(jobId, fence.workspaceId(), fence.runId(), attempt, stamp) != 1)
                throw new ResultAdmissionService.StaleAttemptException();
            if (started != null && jobRepository.markExecutionStarted(jobId, fence.runId(), attempt, started) != 1)
                throw new ResultAdmissionService.StaleAttemptException();
        });
        log.debug("Provenance digests: jobId={}, prompt={}, inputs={}", jobId, program.promptDigest(), inputsDigest);
    }

    /**
     * A practice that did not apply is not captured again by a later attempt. Its decision moves to the attempt's own
     * record, where the seal and {@link ReviewJobAssignments#open} read it.
     */
    private static void keepAbsent(ObjectNode stamp, @Nullable JsonNode earlier) {
        if (earlier == null) return;
        var absent = earlier.path("readiness").path("applicability").properties().stream()
                .filter(check -> check.getValue().path("absent").asBoolean(false))
                .toList();
        if (absent.isEmpty()) return;
        if (!stamp.path("readiness").isObject()) {
            stamp.set("readiness", earlier.path("readiness").deepCopy());
            return;
        }
        var applicability = stamp.withObject("readiness").withObject("applicability");
        for (var check : absent)
            if (!applicability.has(check.getKey())) applicability.set(check.getKey(), check.getValue());
    }

    private static Map<String, byte[]> snapshotMetadata(Map<String, byte[]> scaffolding, Map<String, Path> paths) {
        var metadata = new HashMap<>(scaffolding);
        for (String path : List.of(
                SandboxLayout.MANIFEST_PATH,
                SandboxLayout.PRACTICES_PREFIX + "index.json",
                SandboxLayout.CONTEXT_PREFIX + "metadata.json",
                SandboxLayout.CONTEXT_PREFIX + "issue_metadata.json")) {
            Path source = paths.get(path);
            if (source != null) {
                try {
                    metadata.put(path, Files.readAllBytes(source));
                } catch (IOException exception) {
                    throw new UncheckedIOException(exception);
                }
            }
        }
        return metadata;
    }

    private @Nullable JsonNode capture(
            Map<String, byte[]> inputFiles, @Nullable AutomatedReviewReadinessReport automatedReviewReadinessReport) {
        byte[] manifest = inputFiles.get(SandboxLayout.MANIFEST_PATH);
        byte[] practices = inputFiles.get(SandboxLayout.PRACTICES_PREFIX + "index.json");
        // Java null, not NullNode: NullNode serializes to the JSON value null, which is a non-SQL-NULL
        // jsonb and so passes every IS NOT NULL predicate a reader writes against this column.
        if (manifest == null && practices == null && automatedReviewReadinessReport == null) return null;
        if (manifest == null) {
            throw new IllegalStateException("Practice review inputs have an incomplete evidence snapshot");
        }
        ObjectNode snapshot = objectMapper.createObjectNode();
        snapshot.set("manifest", objectMapper.readTree(manifest));
        if (practices != null) {
            snapshot.set("practices", objectMapper.readTree(practices));
        }
        if (automatedReviewReadinessReport != null)
            snapshot.set("readiness", objectMapper.valueToTree(automatedReviewReadinessReport));
        return snapshot;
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
