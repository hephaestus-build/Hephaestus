package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.reviews.answers.ReviewInputFiles;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.work.evidence.AutomatedReviewReadinessReport;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CheckoutKey;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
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
 * Records what an attempt reads and runs in the capture of its job: the digests of its inputs, its readiness and its
 * execution plan. A later attempt on the same run builds its sandbox from that plan. Each write is fenced on the
 * attempt's run.
 */
@Component
@ConditionalOnAgentRuntime
@ConditionalOnBooleanProperty(RuntimeRole.AGENT_ENABLED_PROPERTY)
@RequiredArgsConstructor
class AttemptProvenance {
    private static final Logger log = LoggerFactory.getLogger(AttemptProvenance.class);

    private final ReviewJobRepository jobRepository;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final ReviewInputFiles reviewInputs;

    record Program(
            Map<String, byte[]> files,
            @Nullable String promptDigest,
            @Nullable String image,
            List<String> command,
            Map<String, String> environment) {}

    /**
     * The plan that this attempt already published; empty when it published none.
     *
     * @throws CheckoutUnverifiedException when the plan is no longer the one that its digest names
     */
    Optional<Program> published(ReviewJob job, AgentRunFence fence) {
        var capture = job.getCapture();
        if (capture == null) return Optional.empty();
        if (ReviewSandboxBinding.feedback(job.getConfigSnapshot())) capture = capture.path(ReviewJob.FEEDBACK_ATTEMPT);
        if (!isOf(capture, job, fence)) return Optional.empty();
        var program = objectMapper.treeToValue(capture.path("program"), Program.class);
        if (program == null
                || !programDigest(program).equals(capture.path("programDigest").asString(null)))
            throw new CheckoutUnverifiedException(
                    CheckoutUnverifiedException.Reason.MISMATCH,
                    "The published execution plan differs from its digest");
        return Optional.of(program);
    }

    /** The inputs of an attempt that runs no sandbox. An attempt that already recorded its inputs keeps them. */
    void recordUnmeasured(ReviewJob job, AgentRunFence fence, PreparedJobInputs inputs) {
        var capture = job.getCapture();
        if (capture != null && isOf(capture, job, fence)) return;
        record(
                job,
                fence,
                inputs,
                inputs.directoryPaths(),
                new Program(Map.of(), null, null, List.of(), Map.of()),
                null);
    }

    private static boolean isOf(JsonNode capture, ReviewJob job, AgentRunFence fence) {
        return capture.path("attempt").asInt(-1) == job.getAttempt()
                && fence.runId().toString().equals(capture.path("runId").asString(null));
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

    /** Before any provider call: results without their original input identity cannot be admitted. */
    void record(
            ReviewJob job,
            AgentRunFence fence,
            PreparedJobInputs inputs,
            Map<String, Path> directoryPaths,
            Program program,
            @Nullable Instant started) {
        UUID jobId = job.getId();
        int attempt = job.getAttempt();
        var inputFiles = program.files();
        var inputPaths = inputs.filesOnDisk();
        var inputDirectories = inputs.directories();
        String inputsDigest = ProvenanceDigest.inputsDigestHex(inputFiles, inputPaths, directoryPaths, jobId);
        var stamp = capture(inputPaths, inputs.automatedReviewReadinessReport());
        keepAbsent(stamp, job.getCapture());
        if (inputs.unreadIssues() != null && !inputs.unreadIssues().isEmpty())
            stamp.set("unreadIssues", objectMapper.valueToTree(inputs.unreadIssues()));
        stamp.put("attempt", attempt);
        stamp.put("runId", fence.runId().toString());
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
            int recorded = ReviewSandboxBinding.feedback(job.getConfigSnapshot())
                    ? jobRepository.recordDiagnosis(
                            jobId,
                            fence.workspaceId(),
                            attempt,
                            fence.runId(),
                            ReviewJob.FEEDBACK_ATTEMPT,
                            objectMapper.writeValueAsString(stamp))
                    : jobRepository.updateCapture(jobId, fence.workspaceId(), fence.runId(), attempt, stamp);
            if (recorded != 1) throw new ResultAdmissionService.StaleAttemptException();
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

    private ObjectNode capture(Map<String, Path> files, @Nullable AutomatedReviewReadinessReport readiness) {
        var stamp = objectMapper.createObjectNode();
        var index = files.get(SandboxLayout.MANIFEST_PATH);
        var practices = files.get(SandboxLayout.PRACTICES_PREFIX + "index.json");
        if (index == null) {
            if (practices != null || readiness != null)
                throw new IllegalStateException("Practice review inputs have an incomplete evidence snapshot");
            return stamp;
        }
        try (var input = Files.newInputStream(index)) {
            var summary = objectMapper.readValue(input, JobFolderIndex.Retained.class);
            stamp.set("sourceSummary", objectMapper.valueToTree(summary));
            if (practices != null) stamp.set("practices", objectMapper.readTree(Files.readAllBytes(practices)));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        if (readiness != null) stamp.set("readiness", objectMapper.valueToTree(readiness));
        return stamp;
    }
}
