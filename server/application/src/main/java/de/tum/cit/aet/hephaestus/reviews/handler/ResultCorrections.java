package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPasses;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.ResultCheckResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.review.admission.ReviewOutputService;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The corrections that review sessions get. A check reads one submitted result as staging would and stores none of it.
 * A check that finds a refusal that a correction can answer grants the correction and records it on the attempt, under
 * {@link #CORRECTIONS}, with the refusal codes and the digest of the checked candidate. An attempt grants a practice at
 * most one first correction per pass ({@link ReviewPasses}). Each first grant for an absence can also support one
 * follow-up. The runner names the kind of check. A check cannot spend the other kind of grant. The answer's messages can quote the session's own claim and searches; the record holds only codes. A repeat
 * check of a candidate that has a grant answers as that grant did and takes no other, so a runner that lost the answer
 * to a timeout can ask again. The corrected result is staged as any result is, and admission admits or withholds it.
 */
@Service
@ConditionalOnServerRole
@NamedInterface(name = "admission", propagate = false)
public class ResultCorrections {
    /** The capture key of the granted corrections: one entry per grant, with its practice and refusal codes. */
    public static final String CORRECTIONS = "corrections";

    private static final Set<String> ABSENCE = Set.of(
            CandidateRefusal.ABSENCE_NOT_SEARCHED.wireValue(),
            CandidateRefusal.CONSULTED_SOURCE_UNREAD.wireValue(),
            CandidateRefusal.ABSENCE_HITS_UNEXPLAINED.wireValue());

    private final ResultAdmissionService admission;
    private final PracticeResultStaging staging;
    private final ReviewJobRepository jobs;
    private final AttemptCopyReceipts receipts;
    private final ReviewSnapshotQuery reviews;
    private final ObjectMapper mapper;
    private final TransactionTemplate transactions;

    public ResultCorrections(
            ResultAdmissionService admission,
            PracticeResultStaging staging,
            ReviewJobRepository jobs,
            AttemptCopyReceipts receipts,
            ReviewSnapshotQuery reviews,
            ObjectMapper mapper,
            PlatformTransactionManager manager) {
        this.admission = admission;
        this.staging = staging;
        this.jobs = jobs;
        this.receipts = receipts;
        this.reviews = reviews;
        this.mapper = mapper;
        this.transactions = new TransactionTemplate(manager);
    }

    /** Checks one submitted result under the locks that staging takes, and grants a correction while its practice has one left. */
    public ResultCheckResponseDTO check(
            ResultAdmissionService.AdmissionIdentity identity, AdmissionRequestDTO request, boolean followUp) {
        receipts.ensureAttemptFolder(identity);
        return Objects.requireNonNull(transactions.execute(status -> {
            var open = admission.open(identity, false);
            var job = open.job();
            ResultAdmissionService.requireIdentity(job, request.reviewId(), request.jobId(), request.attempt());
            if (ResultAdmissionService.isAdmitted(job)
                    || request.results().size() != 1
                    || !request.nonResults().isEmpty()) throw new AdmissionConflictException();
            var entry = request.results().getFirst();
            String slug = entry.practiceSlug();
            // An ended version stores nothing; the seal ends the practice.
            if (open.ended()) return new ResultCheckResponseDTO(slug, false, List.of());
            var refusals = staging.check(job, request);
            if (refusals.isEmpty()) return new ResultCheckResponseDTO(slug, false, List.of());
            String digest = ProvenanceDigest.sha256Hex(mapper.writeValueAsBytes(entry.candidate()));
            var granted = granted(job, slug);
            boolean correctable = granted.stream()
                    .anyMatch(row -> isFollowUp(row) == followUp
                            && digest.equals(row.path("candidateDigest").asString()));
            if (!correctable) {
                var first = granted.stream().filter(row -> !isFollowUp(row)).toList();
                if (followUp) {
                    long eligible = first.stream()
                            .filter(row -> row.path("refusals")
                                    .valueStream()
                                    .anyMatch(code -> ABSENCE.contains(code.asString())))
                            .count();
                    correctable = eligible > granted.size() - first.size()
                            && refusals.stream()
                                    .allMatch(r -> ABSENCE.contains(r.reason().wireValue()))
                            && introducedProblems(entry.candidate());
                } else {
                    correctable = first.size() < mostCorrections(job);
                }
                if (correctable) grant(identity, slug, digest, refusals, followUp);
            }
            return new ResultCheckResponseDTO(
                    slug,
                    correctable,
                    refusals.stream()
                            .map(refused -> new ResultCheckResponseDTO.Refusal(
                                    refused.reason().wireValue(), refused.message()))
                            .toList());
        }));
    }

    /** A review whose work is gone reads as one pass. */
    private int mostCorrections(ReviewJob job) {
        return reviews.audienceFacts(job.getWorkspaceId(), job.getReviewId())
                .map(review -> ReviewPasses.most(review.item().kind()))
                .orElse(1);
    }

    private static boolean introducedProblems(JsonNode candidate) {
        var problems = candidate.path("problems");
        return "NOT_MET".equals(candidate.path("outcome").asString(""))
                && problems.isArray()
                && !problems.isEmpty()
                && problems.valueStream()
                        .allMatch(problem -> "introduced"
                                .equals(problem.path("basis").path("type").asString("")));
    }

    private static boolean isFollowUp(JsonNode row) {
        return row.path("followUp").asBoolean(false);
    }

    private static List<JsonNode> granted(ReviewJob job, String slug) {
        var capture = job.getCapture();
        if (capture == null) return List.of();
        return capture.path(CORRECTIONS)
                .valueStream()
                .filter(used -> slug.equals(used.path("practiceSlug").asString()))
                .toList();
    }

    private void grant(
            ResultAdmissionService.AdmissionIdentity identity,
            String slug,
            String digest,
            List<ReviewOutputService.Refused> refusals,
            boolean followUp) {
        var correction = mapper.createArrayNode();
        var used = correction.addObject().put("practiceSlug", slug).put("candidateDigest", digest);
        if (followUp) used.put("followUp", true);
        var reasons = used.putArray("refusals");
        refusals.stream()
                .map(refused -> refused.reason().wireValue())
                .distinct()
                .forEach(reasons::add);
        int recorded = jobs.recordCorrection(
                identity.jobId(),
                identity.workspaceId(),
                identity.attempt(),
                identity.runId(),
                mapper.writeValueAsString(correction));
        // The attempt row is locked above, so only a lost attempt matches no row.
        if (recorded != 1) throw new ResultAdmissionService.StaleAttemptException();
    }
}
