package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewInvocationFence;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemCustody;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.WithheldItem;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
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
    private final CandidateAssignments assignments;
    private final ResultAdmissionPolicy policy;
    private final ResultAdmission admission;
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
        var groups = candidates.stream()
                .collect(Collectors.groupingBy(
                        c -> new ReviewAssignmentId(reviewId, c.practiceId(), c.itemId()),
                        LinkedHashMap::new,
                        Collectors.toList()));
        for (var group : groups.values()) {
            var first = group.getFirst();
            var member = assignments.lock(ws, review, jobId, first);
            if (group.stream().map(ResultCandidate::about).distinct().count() != group.size())
                throw conflict("Give one result per person.");
            if (member.getState() == ReviewItemState.JUDGED || member.getState() == ReviewItemState.TRIED) {
                if (member.getDetail() == null
                        || member.getDetail().path("admissionAttempt").asInt(-1) != attempt)
                    throw conflict("Another attempt admitted this practice.");
                var rows = results.ofAssignment(ws, reviewId, first.practiceId(), first.itemId());
                var prior = member.getState() == ReviewItemState.TRIED
                        ? json
                                .treeToValue(Objects.requireNonNull(review.getReport()), TrialReport.class)
                                .candidates()
                                .stream()
                                .filter(c -> c.practiceId() == first.practiceId() && c.itemId() == first.itemId())
                                .map(ResultProofMapper::asStored)
                                .toList()
                        : rows.stream()
                                .map(row -> proof.snapshot(row).candidate())
                                .toList();
                // A stored result gives its candidate back without what only the run knew, so all are compared without
                // it.
                if (prior.size() != group.size()
                        || !prior.containsAll(
                                group.stream().map(ResultProofMapper::asStored).toList()))
                    throw conflict("The admitted body cannot change.");
                for (var candidate : group)
                    for (var row : rows) if (row.about().equals(candidate.about())) admitted.add(row.getId());
                continue;
            }
            if (member.getState() == ReviewItemState.WITHHELD) {
                withheld.add(new WithheldItem(
                        first.practiceId(), first.itemId(), Objects.requireNonNull(member.getReason())));
                continue;
            }
            for (int index = 0; index < group.size(); index++) {
                var c = group.get(index);
                if (index > 0) assignments.lock(ws, review, jobId, c);
                var reason = assessment.reason(c.about().accountId());
                var refusal = refusal(c);
                if (reason == null && refusal != null) reason = refusal.wireValue();
                if (reason != null) {
                    member.withhold(reason);
                    member.setAttemptedAt(clock.instant());
                    withheld.add(new WithheldItem(c.practiceId(), c.itemId(), reason));
                    break;
                }
            }
            if (member.getState() != ReviewItemState.LISTED) continue;
            var at = clock.instant();
            if (review.getAdmittedAt() == null) review.setAdmittedAt(at);
            if (review.getKind() == ReviewKind.TRIAL) {
                var report = review.getReport() == null
                        ? TrialReport.empty()
                        : json.treeToValue(review.getReport(), TrialReport.class);
                for (var c : group) report = report.with(c);
                review.setReport(json.valueToTree(report));
                member.tried();
            } else {
                // A listener of the admission reads the mode.
                var practice = Objects.requireNonNull(practiceById.get(first.practiceId()));
                if (practice.getSealedFeedbackMode() == null)
                    practice.setSealedFeedbackMode(modes.getOrDefault(first.practiceId(), FeedbackMode.OFF));
                for (var c : group)
                    admitted.add(admission
                            .admit(
                                    ws,
                                    review,
                                    new ResultAdmission.Closed(
                                            c, null, null, null, null, member.getEvidenceCopyId(), captured),
                                    at)
                            .result()
                            .getId());
                member.judge();
            }
            member.setAttemptedAt(at);
            member.setDetail(admissionDetail(member, attempt, copyAuthority));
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

    /** A summary of a result or of a problem is one sentence: it has this many characters at most. */
    private static final int SUMMARY = 255;

    static @Nullable CandidateRefusal refusal(ResultCandidate c) {
        if (c.summary().isBlank()
                || c.summary().length() > SUMMARY
                || c.explanation().isBlank()) return CandidateRefusal.MALFORMED_CANDIDATE;
        if ((c.outcome() == ResultOutcome.NOT_MET) != !c.problems().isEmpty())
            return CandidateRefusal.OUTCOME_PROBLEM_MISMATCH;
        var keys = new HashSet<String>();
        var positions = new HashSet<Integer>();
        for (var p : c.problems()) {
            if (!positions.add(p.position())
                    || p.position() < 0
                    || p.summary().isBlank()
                    || p.summary().length() > SUMMARY
                    || p.explanation().isBlank()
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
        return null;
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
