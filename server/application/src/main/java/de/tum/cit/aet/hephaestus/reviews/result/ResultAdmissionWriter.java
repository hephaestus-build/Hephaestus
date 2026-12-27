package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewInvocationFence;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemCustody;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.WithheldItem;
import de.tum.cit.aet.hephaestus.work.evidence.ElementAnchor;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ResultAdmissionWriter {
    private final ReviewInvocationFence fence;
    private final ReviewPracticeRepository practices;
    private final ReviewItemRepository items;
    private final ReviewAssignmentQuery assignments;
    private final ResultAdmissionPolicy policy;
    private final ResultClaimWriter claims;
    private final FeedbackModeQuery feedbackModes;
    private final ResultRepository results;
    private final ResultProofMapper proof;
    private final JsonMapper json;
    private final ReviewItemCustody custodies;
    private final Clock clock;

    public AdmissionReceipt admitLocked(
            long ws,
            UUID reviewId,
            UUID jobId,
            int attempt,
            List<ResultCandidate> candidates,
            CapturedTextProbe captured) {
        var review = fence.lock(ws, reviewId, jobId, attempt);
        var practiceById = practices.lockAssignments(ws, reviewId).stream()
                .collect(Collectors.toMap(ReviewPractice::getPracticeId, Function.identity()));
        Map<Long, FeedbackMode> modes = feedbackModes.effectiveModes(
                ws,
                candidates.stream().map(ResultCandidate::practiceId).distinct().toList());
        var assessment = policy.assess(ws, review, jobId);
        var copyAuthority = assessment.copyAuthority();
        var admitted = new ArrayList<UUID>();
        var withheld = new ArrayList<WithheldItem>();
        var seen = new HashSet<ReviewAssignmentId>();
        for (var c : candidates.stream()
                .sorted(Comparator.comparingLong(ResultCandidate::practiceId)
                        .thenComparingLong(ResultCandidate::itemId))
                .toList()) {
            var id = new ReviewAssignmentId(reviewId, c.practiceId(), c.itemId());
            if (!seen.add(id)) throw conflict("An assignment occurs twice in this request.");
            var member = items.lockAssignment(ws, reviewId, c.practiceId(), c.itemId())
                    .orElseThrow(() -> conflict("The candidate has no frozen assignment."));
            var assignment = assignments
                    .find(ws, id)
                    .orElseThrow(() -> conflict("The assignment has no verifiable pinned facts."));
            if (!jobId.equals(member.getJobId())
                    || c.practiceVersionId() != assignment.practice().practiceVersionId()
                    || !c.itemVersion().equals(assignment.version().value())
                    || !Objects.equals(c.developerId(), assignment.developerId()))
                throw conflict("The candidate does not match its frozen assignment.");
            if (assignment.practice().checksMembers()) {
                var item = assignment.item();
                if (review.getKind() != ReviewKind.SCAN
                        || item.workspaceId() != ws
                        || item.itemId() != c.itemId()
                        || !Long.valueOf(review.getItemId()).equals(item.parentId())
                        || !assignment.practice().scans(item.kind()))
                    throw conflict("The file is outside the pinned scan.");
            }
            var currentReason = assessment.reason(c.developerId());
            if (currentReason != null) {
                if (member.getState() != ReviewItemState.LISTED && member.getState() != ReviewItemState.STAGED)
                    throw conflict("Current processing policy no longer permits this proof.");
                member.withhold(currentReason);
                member.setAttemptedAt(clock.instant());
                withheld.add(new WithheldItem(c.practiceId(), c.itemId(), currentReason));
                continue;
            }
            if (member.getState() == ReviewItemState.JUDGED) {
                if (member.getDetail() == null
                        || !member.getDetail().has("admissionAttempt")
                        || member.getDetail().path("admissionAttempt").asInt() != attempt)
                    throw conflict("Another attempt admitted this assignment.");
                var prior = results.findByIdAndWorkspaceId(Objects.requireNonNull(member.getResultId()), ws)
                        .orElseThrow();
                if (!json.valueToTree(proof.snapshot(prior).candidate()).equals(json.valueToTree(c)))
                    throw conflict("The admitted body cannot change.");
                admitted.add(prior.getId());
                continue;
            }
            if (member.getState() == ReviewItemState.TRIED) {
                if (member.getDetail() == null
                        || member.getDetail().path("admissionAttempt").asInt(-1) != attempt)
                    throw conflict("Another attempt admitted this assignment.");
                var kept = review.getReport() == null
                        ? List.<ResultCandidate>of()
                        : json.treeToValue(review.getReport(), TrialReport.class)
                                .candidates();
                if (kept.stream().noneMatch(prior -> json.valueToTree(prior).equals(json.valueToTree(c))))
                    throw conflict("The admitted body cannot change.");
                continue;
            }
            if (member.getState() == ReviewItemState.WITHHELD) {
                withheld.add(new WithheldItem(c.practiceId(), c.itemId(), Objects.requireNonNull(member.getReason())));
                continue;
            }
            if (member.getState() != ReviewItemState.LISTED && member.getState() != ReviewItemState.STAGED)
                throw conflict("This assignment is already terminal.");
            var refusal = refusal(c);
            if (refusal != null) {
                member.withhold(refusal.wireValue());
                member.setAttemptedAt(clock.instant());
                withheld.add(new WithheldItem(c.practiceId(), c.itemId(), refusal.wireValue()));
                continue;
            }
            var at = clock.instant();
            if (review.getAdmittedAt() == null) review.setAdmittedAt(at);
            if (review.getKind() == ReviewKind.TRIAL) {
                var report = review.getReport() == null
                        ? TrialReport.empty()
                        : json.treeToValue(review.getReport(), TrialReport.class);
                review.setReport(json.valueToTree(report.with(c)));
                member.tried();
                member.setAttemptedAt(at);
                member.setDetail(admissionDetail(member, attempt, copyAuthority));
                continue;
            }
            var result = claims.write(ws, review, c, at, captured, member.getEvidenceCopyId());
            // A scan admits its files one by one: the first admission fixes the mode for the review's practice.
            var reviewPractice = Objects.requireNonNull(practiceById.get(c.practiceId()));
            if (reviewPractice.getSealedFeedbackMode() == null)
                reviewPractice.setSealedFeedbackMode(modes.getOrDefault(c.practiceId(), FeedbackMode.OFF));
            member.judge(result.getId());
            member.setAttemptedAt(at);
            member.setDetail(admissionDetail(member, attempt, copyAuthority));
            admitted.add(result.getId());
        }
        return new AdmissionReceipt(admitted, withheld);
    }

    private ObjectNode admissionDetail(ReviewItem member, int attempt, HistoryCustody copyAuthority) {
        ObjectNode detail = member.getDetail() == null
                ? json.createObjectNode()
                : (ObjectNode) member.getDetail().deepCopy();
        detail.put("admissionAttempt", attempt);
        custodies.record(member, detail, copyAuthority);
        return detail;
    }

    static @Nullable CandidateRefusal refusal(ResultCandidate c) {
        if (c.summary().isBlank()
                || c.summary().length() > 160
                || c.explanation().isBlank()
                || c.explanation().length() > 10000) return CandidateRefusal.MALFORMED_CANDIDATE;
        if ((c.outcome() == ResultOutcome.NOT_MET) != !c.problems().isEmpty())
            return CandidateRefusal.OUTCOME_PROBLEM_MISMATCH;
        var keys = new HashSet<String>();
        var positions = new HashSet<Integer>();
        for (var p : c.problems()) {
            if (!positions.add(p.position())
                    || p.position() < 0
                    || p.summary().isBlank()
                    || p.summary().length() > 160
                    || p.explanation().isBlank()
                    || p.explanation().length() > 4000
                    || (p.nextStep() != null && p.nextStep().length() > 1000))
                return CandidateRefusal.MALFORMED_CANDIDATE;
            if (p.key() != null && !keys.add(p.key())) return CandidateRefusal.DUPLICATE_PROBLEM_KEY;
            if (p.citations().isEmpty()) return CandidateRefusal.RESULT_CITATIONS_REQUIRED;
            if (p.citations().stream()
                    .anyMatch(x -> x.verification() == null
                            || x.verification().status() != CitationVerificationStatus.VERIFIED))
                return CandidateRefusal.QUOTE_UNVERIFIED;
        }
        if (c.evidence().citations().stream()
                .anyMatch(x ->
                        x.verification() == null || x.verification().status() != CitationVerificationStatus.VERIFIED))
            return CandidateRefusal.QUOTE_UNVERIFIED;
        if (citations(c).anyMatch(x -> ElementAnchor.required(x.sourceKind()) && x.anchor() == null))
            return CandidateRefusal.CITATION_ELEMENT_UNRESOLVED;
        return null;
    }

    private static Stream<EvidenceCitation> citations(ResultCandidate c) {
        var example = c.example();
        return Stream.of(
                        c.problems().stream().flatMap(p -> p.citations().stream()),
                        c.evidence().citations().stream(),
                        c.evidence().openQuestions().stream()
                                .map(OpenQuestion::citation)
                                .filter(Objects::nonNull),
                        example == null ? Stream.<EvidenceCitation>empty() : Stream.of(example.citation()))
                .flatMap(stream -> stream);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
