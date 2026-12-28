package de.tum.cit.aet.hephaestus.mentor.job;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackRepair;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody.Retained;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.job.KeptCompositionInputs;
import de.tum.cit.aet.hephaestus.reviews.job.RefusalOutcome;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasis;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasisRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import java.io.Serial;
import java.time.Instant;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Restores the original composition inputs of an admitted review without asking an item source to capture again. */
@Component
@ConditionalOnServerRole
public class ReviewCompositionContinuation implements KeptCompositionInputs {
    private final ReviewCompositionBasisRepository bases;
    private final JobEvidenceFiles files;
    private final AttemptCopyReceipts receipts;
    private final ObjectMapper mapper;
    private final ReviewAssignmentStore membership;
    private final FeedbackRepair repairs;
    private final AgentCapacityProperties capacity;
    private final AgentRuns runs;
    private final ReviewCompositionResume resume;

    public ReviewCompositionContinuation(
            ReviewCompositionBasisRepository bases,
            JobEvidenceFiles files,
            AttemptCopyReceipts receipts,
            ObjectMapper mapper,
            ReviewAssignmentStore membership,
            FeedbackRepair repairs,
            AgentCapacityProperties capacity,
            AgentRuns runs,
            ReviewCompositionResume resume) {
        this.bases = bases;
        this.files = files;
        this.receipts = receipts;
        this.mapper = mapper;
        this.membership = membership;
        this.repairs = repairs;
        this.capacity = capacity;
        this.runs = runs;
        this.resume = resume;
    }

    public boolean hasStaged(ReviewJob job) {
        return membership.hasStaged(job.getWorkspaceId(), job.getReviewId(), job.getId());
    }

    public void holdRecoveryCustody() {
        receipts.holdCopyAdmission();
    }

    /**
     * The retained composition inputs, staged as this attempt's own folder: the folder's person-copy receipt lets the
     * attempt read earlier feedback again, and the bytes are the ones the admitted citations were verified under. The
     * caller closes the staged folder. Inputs whose receipt no longer vouches for them, as after an erasure, are never
     * staged.
     *
     * @throws InputsUnavailableException when the inputs were erased, removed, expired or no longer match
     */
    public Restored restore(ReviewJob job) {
        var basis = bases.findByWorkspaceIdAndJobId(job.getWorkspaceId(), job.getId())
                .orElseThrow(() -> gone("The original inputs were removed"));
        var retained = verified(job, basis);
        var staged = retained.files();
        byte[] manifestBytes = Objects.requireNonNull(staged.get(SandboxLayout.MANIFEST_PATH));
        var manifest = mapper.readValue(manifestBytes, JobFolderIndex.class);
        files.beginPersonCapture(job);
        try {
            receipts.inheritPersonCapture(job, basis.getCopyId(), basis.getAdmissionAttempt());
            for (var copy : basis.getCopies())
                receipts.inheritPersonCapture(
                        job,
                        UUID.fromString(copy.path("copyId").asString()),
                        copy.path("attempt").asInt());
            var prepared = files.prepare(
                    job, new PreparedEvidence(new TreeMap<>(staged), Map.of(), List.of(), manifest, List.of()), null);
            return new Restored(prepared, retained);
        } catch (RuntimeException failed) {
            files.abortPersonCapture(job);
            throw failed;
        }
    }

    public Map<String, byte[]> retainedInputs(ReviewJob job) {
        return retained(job).files();
    }

    /**
     * The retained inputs, decoded and verified, with the digest that they were verified under.
     *
     * @throws InputsUnavailableException when the inputs were erased, removed, expired or no longer match
     */
    public Retained retained(ReviewJob job) {
        var basis = bases.findByWorkspaceIdAndJobId(job.getWorkspaceId(), job.getId())
                .orElseThrow(() -> gone("The original inputs were removed"));
        return verified(job, basis);
    }

    private Retained verified(ReviewJob job, ReviewCompositionBasis basis) {
        var custody = Custody.of(basis);
        requireCustody(job, custody);
        var staged = new TreeMap<String, byte[]>();
        basis.getPayload()
                .path("files")
                .properties()
                .forEach(entry -> staged.put(
                        entry.getKey(),
                        Base64.getDecoder().decode(entry.getValue().asString())));
        if (!ReviewCompositionBasis.digest(staged).equals(basis.getBasisDigest()))
            throw gone("The retained inputs do not match their digest");
        byte[] manifestBytes = staged.get(SandboxLayout.MANIFEST_PATH);
        if (manifestBytes == null) throw gone("The original manifest is unavailable");
        var manifest = mapper.readValue(manifestBytes, JobFolderIndex.class);
        for (var text : manifest.citableTexts()) {
            byte[] bytes = staged.get(text.stagedPath());
            if (bytes == null || !ProvenanceDigest.sha256Hex(bytes).equals(text.sha256())) {
                throw gone("The original citable text is unavailable");
            }
        }
        // An erasure can commit while the files decode: the receipts are checked again before anyone receives them.
        requireCustody(job, custody);
        return new Retained(basis.getBasisDigest(), Collections.unmodifiableMap(staged));
    }

    /**
     * Checks that the retained inputs still permit composition, without reading their files: a caller that holds the
     * inputs it read earlier asks this before each use, so an erasure, an expiry or a new admission stops it. So does
     * the AI choice of somebody who wrote what the inputs hold ({@link #requireCustody}).
     *
     * @return the digest of the retained files, which changes only when a new admission retains other inputs
     * @throws InputsUnavailableException as {@link #retainedInputs} does
     */
    public String requireRetained(ReviewJob job) {
        var custody = bases.findCustody(job.getWorkspaceId(), job.getId())
                .map(row -> new Custody(
                        row.getCopyId(),
                        row.getAdmissionAttempt(),
                        row.getAdmissionDigest(),
                        row.getBasisVersion(),
                        row.getBasisDigest(),
                        row.getExpiresAt(),
                        mapper.readTree(row.getCopies())))
                .orElseThrow(() -> gone("The original inputs were removed"));
        requireCustody(job, custody);
        return custody.basisDigest();
    }

    /** What vouches for a job's retained inputs: the basis row without its files. */
    record Custody(
            UUID copyId,
            int admissionAttempt,
            @Nullable String admissionDigest,
            int basisVersion,
            String basisDigest,
            Instant expiresAt,
            JsonNode copies) {
        static Custody of(ReviewCompositionBasis basis) {
            return new Custody(
                    basis.getCopyId(),
                    basis.getAdmissionAttempt(),
                    basis.getAdmissionDigest(),
                    basis.getBasisVersion(),
                    basis.getBasisDigest(),
                    basis.getExpiresAt(),
                    basis.getCopies());
        }
    }

    /** One custody check for restoration and for the exact trace of the same retained inputs. */
    void requireCustody(ReviewJob job, Custody basis) {
        requireVouching(job, basis.copyId(), basis.admissionAttempt(), "The original capture");
        String admitted = basis.admissionDigest();
        if (!ResultAdmissionService.isAdmitted(job)
                || admitted == null
                || basis.basisVersion() != ReviewCompositionBasis.VERSION
                || !basis.expiresAt().isAfter(Instant.now())
                || !admitted.equals(job.getAdmissionDigest())
                || basis.admissionAttempt() > ResultAdmissionService.citationAttempt(job)) {
            throw gone("The original capture no longer permits composition");
        }
        for (var copy : basis.copies())
            requireVouching(
                    job,
                    UUID.fromString(copy.path("copyId").asString()),
                    copy.path("attempt").asInt(),
                    "A staged capture");
        if (receipts.writerRefusesAi(job)) throw gone("The original capture can no longer be used");
    }

    /** A receipt that no longer vouches reports an erasure only when an erasure took it. */
    private void requireVouching(ReviewJob job, UUID copyId, int attempt, String capture) {
        switch (receipts.originalCopy(copyId, job.getId(), job.getWorkspaceId(), attempt)) {
            case VOUCHES -> {}
            case ERASED -> throw new InputsUnavailableException(capture + " was erased", true);
            case GONE -> throw gone(capture + " no longer vouches for the retained inputs");
        }
    }

    /**
     * An empty folder for an attempt whose inputs are gone: its person-copy receipt still lets the attempt read and
     * prepare what it records instead, a withholding per destination.
     */
    public Restored stageWithoutInputs(ReviewJob job) {
        files.beginPersonCapture(job);
        try {
            return new Restored(files.prepare(job, new PreparedEvidence(Map.of(), null), null), null);
        } catch (RuntimeException failed) {
            files.abortPersonCapture(job);
            throw failed;
        }
    }

    /**
     * The retained inputs of a review, staged for the attempt that composes from them.
     *
     * @param retained the verified inputs that the folder holds; null for a folder staged without them
     */
    public record Restored(
            PreparedJobInputs staged, @Nullable Retained retained) implements AutoCloseable {
        @Override
        public void close() {
            staged.close();
        }
    }

    /**
     * Releases what an ended attempt kept for its composition. An unconfirmed or provider-unavailable composition
     * cannot resume. After other outcomes a pending repair may resume, and a readable tool trace retains the inputs.
     */
    @Transactional
    @Override
    public void forget(ReviewJob job) {
        if (job.compositionUnrecorded() || job.getOutcome() == RefusalOutcome.PROVIDER_UNAVAILABLE) {
            bases.deleteForJob(job.getWorkspaceId(), job.getId());
            return;
        }
        // A stopped repair is not pending; reading it again here would see the row from before the stop's update.
        if (ReviewRunKind.spentOnComposition(runs, job) > capacity.reviewRetries())
            repairs.stop(job.getWorkspaceId(), job.getReviewId(), "RETRIES_EXHAUSTED");
        else if (repairs.pending(job.getWorkspaceId(), job.getReviewId())) {
            resume.resumeComposition(job.getWorkspaceId(), job.getReviewId());
            return;
        }
        if (bases.findTrace(job.getWorkspaceId(), job.getId())
                .filter(trace -> mapper.readTree(trace).valueStream().anyMatch(entry -> entry.hasNonNull("callId")))
                .isPresent()) return;
        bases.deleteForJob(job.getWorkspaceId(), job.getId());
    }

    /** The retained inputs cannot be composed from. */
    public static final class InputsUnavailableException extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        private final boolean erased;

        public InputsUnavailableException(String message, boolean erased) {
            super(message);
            this.erased = erased;
        }

        /** Whether the inputs were erased, as opposed to removed, expired or changed. */
        public boolean erased() {
            return erased;
        }
    }

    private static InputsUnavailableException gone(String message) {
        return new InputsUnavailableException(message, false);
    }
}
