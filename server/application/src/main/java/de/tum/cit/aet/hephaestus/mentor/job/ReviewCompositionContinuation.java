package de.tum.cit.aet.hephaestus.mentor.job;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody.Retained;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.KeptCompositionInputs;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasis;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasisRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import java.io.Serial;
import java.time.Instant;
import java.util.Base64;
import java.util.Collections;
import java.util.Map;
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
    private final AttemptCopyReceipts receipts;
    private final ObjectMapper mapper;

    public ReviewCompositionContinuation(
            ReviewCompositionBasisRepository bases, AttemptCopyReceipts receipts, ObjectMapper mapper) {
        this.bases = bases;
        this.receipts = receipts;
        this.mapper = mapper;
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
    }

    /** A receipt that no longer vouches reports an erasure only when an erasure took it. */
    private void requireVouching(ReviewJob job, UUID copyId, int attempt, String capture) {
        switch (receipts.originalCopy(copyId, job.getId(), job.getWorkspaceId(), attempt)) {
            case VOUCHES -> {}
            case ERASED -> throw new InputsUnavailableException(capture + " was erased", true);
            case GONE -> throw gone(capture + " no longer vouches for the retained inputs");
        }
    }

    @Transactional
    @Override
    public void forget(ReviewJob job) {
        if (bases.findTrace(job.getWorkspaceId(), job.getId())
                .filter(trace -> !mapper.readTree(trace).isEmpty())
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
