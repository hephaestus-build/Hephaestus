package de.tum.cit.aet.hephaestus.reviews.agent.handler;

import static de.tum.cit.aet.hephaestus.core.TransactionCallbacks.afterCommit;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.agent.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.agent.handler.spi.PreparedResults;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.agent.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.metrics.SourceGapMeters;
import de.tum.cit.aet.hephaestus.reviews.practices.review.admission.ReviewEvidence;
import de.tum.cit.aet.hephaestus.reviews.practices.review.admission.ReviewOutputService;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReadReceipt;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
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
    private final SourceGapMeters gaps;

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
                    .map(refusal -> new ResultAdmissionService.Withheld(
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
            countGaps(owned, recorded.refusals());
        };
    }

    /** A trial judges past work for the team that writes a practice, so it costs nobody feedback. */
    private void countGaps(ReviewJob job, List<ReviewOutputService.WithheldAssignment> refusals) {
        var gapped = refusals.stream().filter(refusal -> refusal.gap() != null).toList();
        if (gapped.isEmpty() || assignments.review(job).origin() == ReviewOrigin.TRIAL) return;
        afterCommit(() -> gapped.forEach(refusal -> {
            var gap = Objects.requireNonNull(refusal.gap());
            gaps.withheld(
                    refusal.assignment().item().kind().value(), gap.source().value(), gap.codes(), gap.declared());
        }));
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
