package de.tum.cit.aet.hephaestus.agent.handler;

import de.tum.cit.aet.hephaestus.agent.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.agent.handler.spi.PreparedResults;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.AdmissionResponseDTO;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.practices.review.admission.ReviewEvidence;
import de.tum.cit.aet.hephaestus.practices.review.admission.ReviewOutputService;
import de.tum.cit.aet.hephaestus.practices.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.practices.spi.ReadReceipt;
import de.tum.cit.aet.hephaestus.practices.spi.ResultCandidate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Binds review admission to the running attempt and retains its decision only under the same fence. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewJobOutput {
    private final ReviewJobAssignments assignments;
    private final EvidenceFileReads files;
    private final ObjectMapper mapper;
    private final ReviewOutputService output;

    public PreparedResults prepareStage(
            ReviewJob job, AdmissionRequestDTO submission, BiConsumer<ReviewJob, List<ResultCandidate>> record) {
        requireAttempt(job, submission);
        var prepared = output.prepareStage(
                new AttemptEvidence(job, files),
                assignments.admissible(job),
                () -> assignments.review(job).kind(),
                submission.results(),
                submission.nonResults());
        int attempt = job.getAttempt();
        UUID runId = job.getRunId();
        JsonNode capture = Objects.requireNonNull(job.getCapture()).deepCopy();
        return owned -> {
            if (!job.getId().equals(owned.getId())
                    || attempt != owned.getAttempt()
                    || !runId.equals(owned.getRunId())
                    || !capture.equals(owned.getCapture())) {
                throw new ResultAdmissionService.StaleAttemptException();
            }
            var recorded = prepared.record(owned.getWorkspaceId(), owned.getId());
            var withheld = recorded.refusals().stream()
                    .map(refusal -> new AdmissionResponseDTO.Withheld(
                            refusal.assignment().practiceSlug(),
                            Long.toString(refusal.assignment().item().itemId()),
                            refusal.reason().wireValue()))
                    .toList();
            var receipts = submission.results().stream()
                    .flatMap(entry -> entry.readReceipts().stream())
                    .toList();
            ObjectNode retained = (ObjectNode) capture.deepCopy();
            retained.set("manifest", mapper.valueToTree(recorded.manifest()));
            retained.set("readReceipts", mapper.valueToTree(receipts));
            retained.set("withheld", mapper.valueToTree(withheld));
            retained.set("nonResults", mapper.valueToTree(submission.nonResults()));
            owned.setCapture(retained);
            record.accept(owned, recorded.admitted());
        };
    }

    public List<ReviewOutputService.Refused> check(ReviewJob job, AdmissionRequestDTO submission) {
        requireAttempt(job, submission);
        return output.check(
                new AttemptEvidence(job, files),
                assignments.admissible(job),
                () -> assignments.review(job).kind(),
                submission.results(),
                submission.nonResults());
    }

    public AdmissionReceipt seal(ReviewJob job, List<ResultCandidate> staged) {
        return output.seal(
                new AttemptEvidence(job, files),
                job.getReviewId(),
                job.getId(),
                job.getAttempt(),
                assignments.load(job),
                staged);
    }

    private static void requireAttempt(ReviewJob job, AdmissionRequestDTO submission) {
        ResultAdmissionService.requireIdentity(job, submission.reviewId(), submission.jobId(), submission.attempt());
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

        @Override
        public Optional<String> capturedCheckoutDigest(ReadReceipt search) {
            return files.capturedCheckoutDigest(job, search);
        }
    }
}
