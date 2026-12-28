package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.review.admission.CapturedEvidence;
import de.tum.cit.aet.hephaestus.reviews.review.admission.CapturedQuoteProbe;
import de.tum.cit.aet.hephaestus.reviews.review.admission.ReviewEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.spi.ReadReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.work.evidence.AppliesWhenCheck;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Binds review admission to the running attempt and retains its decision only under the same fence. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewJobOutput {
    private final ReviewJobAssignments assignments;
    private final EvidenceFileReads files;
    private final ObjectMapper mapper;
    private final ResultStore results;

    public AdmissionReceipt seal(ReviewJob job, List<ResultCandidate> staged) {
        return seal(
                new AttemptEvidence(job, files),
                job.getReviewId(),
                job.getId(),
                job.getAttempt(),
                assignments.load(job),
                staged);
    }

    static String detail(String message) {
        int max = ReviewAssignmentStore.MAX_WITHHOLDING_DETAIL;
        if (message.length() <= max) return message;
        int end = max - 1;
        if (Character.isHighSurrogate(message.charAt(end - 1))) end--;
        return message.substring(0, end) + "…";
    }

    public AdmissionReceipt seal(
            ReviewEvidence files,
            UUID reviewId,
            UUID jobId,
            int attempt,
            List<ReviewAssignmentSnapshot> assigned,
            List<ResultCandidate> staged) {
        var capture = Objects.requireNonNull(files.capture());
        var admitted = new ArrayList<>(staged);
        var applicability = capture.path("readiness").path("applicability");
        for (var assignment : assigned) {
            var recorded = applicability.path(assignment.practiceSlug());
            if (!recorded.path("absent").asBoolean(false)) continue;
            var check = mapper.treeToValue(recorded, AppliesWhenCheck.class);
            admitted.add(new ResultCandidate(
                    assignment.practice().practiceId(),
                    assignment.practice().practiceVersionId(),
                    assignment.item().itemId(),
                    assignment.version().value(),
                    assignment.developerId(),
                    ResultOutcome.DOES_NOT_APPLY,
                    "This practice does not apply",
                    check.otherwise(),
                    new ResultEvidence(
                            List.of(),
                            null,
                            new InapplicabilityWarrant(
                                    check.clauses().stream()
                                            .map(AppliesWhenCheck.Clause::readFrom)
                                            .distinct()
                                            .toList(),
                                    "At least one Applies when condition must match",
                                    check.otherwise(),
                                    null),
                            List.of()),
                    null,
                    new HostCoverage(true, List.of(), 0, 0, 0, List.of()),
                    List.of()));
        }
        return results.admit(
                files.workspaceId(), reviewId, jobId, attempt, List.copyOf(admitted), quoteProbe(capture, files));
    }

    /**
     * Problem lineage asks whether an earlier problem's quoted text is still in this attempt's capture. An attempt
     * whose capture no longer reads as a whole manifest answers that it cannot say.
     */
    private CapturedTextProbe quoteProbe(JsonNode capture, ReviewEvidence files) {
        if (!capture.path("manifest").isObject()) return CapturedTextProbe.NONE;
        try {
            return new CapturedQuoteProbe(CapturedEvidence.of(capture, mapper), files);
        } catch (RuntimeException unreadable) {
            return CapturedTextProbe.NONE;
        }
    }

    public record AttemptEvidence(ReviewJob job, EvidenceFileReads files) implements ReviewEvidence {
        @Override
        public long workspaceId() {
            return job.getWorkspaceId();
        }

        @Override
        public @Nullable JsonNode capture() {
            return job.getCapture();
        }

        @Override
        public Optional<String> readText(String path, String sha256) {
            return files.readText(job, path, sha256);
        }

        @Override
        public EvidenceDirectory verificationDirectory() {
            return files.verificationDirectory(job);
        }

        @Override
        public JobFolderIndex registerReadReceipts(
                JobFolderIndex manifest, List<ReadReceipt> receipts, ClasspathSourceCatalogRegistry catalogs) {
            return files.registerReadReceipts(job, manifest, receipts, catalogs);
        }
    }
}
