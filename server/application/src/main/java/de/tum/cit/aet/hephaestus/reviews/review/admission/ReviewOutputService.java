package de.tum.cit.aet.hephaestus.reviews.review.admission;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.Candidate;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.work.evidence.AppliesWhenCheck;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
@ConditionalOnServerRole
public class ReviewOutputService {
    /**
     * The sources every review session reads through Git in its checkout: the change and the repository. A practice
     * may cite them without declaring them (ADR 0069). The runner names the same kinds ({@code readableKinds} in
     * {@code pi-declared-sources.ts}).
     */
    public static final Set<SourceKind> READ_THROUGH_GIT =
            Set.of(new SourceKind("scm.pull-request.diff"), new SourceKind("scm.repository.tree"));

    /** The refusals that a correction can answer: what a session can fix by citing, searching or claiming again. */
    static final Set<CandidateRefusal> CORRECTABLE = Set.of(
            CandidateRefusal.CITATION_ELEMENT_UNRESOLVED,
            CandidateRefusal.QUOTE_UNVERIFIED,
            CandidateRefusal.DUTY_QUOTE_UNVERIFIED,
            CandidateRefusal.BASIS_CITATION_OUT_OF_RANGE,
            CandidateRefusal.CONSULTED_SOURCE_UNREAD,
            CandidateRefusal.ABSENCE_NOT_SEARCHED,
            CandidateRefusal.ABSENCE_HITS_UNEXPLAINED,
            CandidateRefusal.ABSENCE_UNBOUNDED,
            CandidateRefusal.MET_ON_INCOMPLETE_CAPTURE,
            CandidateRefusal.PROBLEM_UNCONFIRMED);

    private final AnswerCheck answers;
    private final ResultStore results;
    private final ReviewAssignmentStore assignmentStore;
    private final ObjectMapper mapper;

    public ReviewOutputService(
            CandidateEvidenceVerifier verifier,
            ResultStore results,
            ObjectMapper mapper,
            ClasspathSourceCatalogRegistry catalogs,
            ReviewAssignmentStore assignmentStore,
            ItemDescriptorRegistry items) {
        this.answers = new AnswerCheck(verifier, catalogs, items);
        this.results = results;
        this.mapper = mapper;
        this.assignmentStore = assignmentStore;
    }

    /** The caller records the decision only after it has rechecked ownership of the attempt. */
    @FunctionalInterface
    public interface Prepared {
        Recorded record(long workspaceId, UUID jobId);
    }

    public record Recorded(
            JobFolderIndex manifest, List<ResultCandidate> admitted, List<WithheldAssignment> refusals) {}

    public Prepared prepareStage(
            ReviewEvidence files,
            List<ReviewAssignmentSnapshot> assignments,
            Supplier<ReviewKind> reviewKind,
            List<SubmittedResultDTO> entries,
            List<RuntimeNonResultDTO> nonResults) {
        var pinned = pinned(assignments, entries, nonResults);
        var kind = reviewKind.get();
        var questions = new AnswerCheck.Questions(pinned, () -> kind);
        var resolvedManifest =
                mapper.treeToValue(Objects.requireNonNull(files.capture()).path("manifest"), JobFolderIndex.class);
        var admitted = new ArrayList<ResultCandidate>();
        var refusals = new ArrayList<WithheldAssignment>();
        for (var entry : entries) {
            var assignment = Objects.requireNonNull(pinned.get(entry.practiceSlug()));
            var previous = resolvedManifest;
            var checked = answers.check(questions, new AnswerCheck.KeptVersion(files, () -> previous), entry);
            if (checked.registered() != null) resolvedManifest = checked.registered();
            switch (checked.decision()) {
                case AnswerCheck.Mismatch mismatch -> throw refusal(mismatch);
                case AnswerCheck.Accepted accepted -> admitted.add(result(assignment, accepted.candidate()));
                case AnswerCheck.Rejected rejected -> {
                    var first = rejected.first();
                    refusals.add(new WithheldAssignment(assignment, first.reason(), first.message(), rejected.gap()));
                }
            }
        }
        var retainedManifest = resolvedManifest;
        return (workspaceId, jobId) -> {
            for (var refusal : refusals) {
                assignmentStore.withhold(
                        workspaceId, refusal.assignment().id(), refusal.reason(), detail(refusal.message()));
            }
            for (var nonResult : nonResults) {
                var assignment = Objects.requireNonNull(pinned.get(nonResult.practiceSlug()));
                assignmentStore.fail(
                        workspaceId,
                        assignment.id(),
                        jobId,
                        ReviewWithholdings.unmeasured(nonResult.reason()),
                        "The runtime ended this practice without a result ("
                                + nonResult.reason().name() + ").");
            }
            return new Recorded(retainedManifest, List.copyOf(admitted), List.copyOf(refusals));
        };
    }

    /**
     * The refusals that staging would make of the one submitted result and that one correction can answer
     * ({@link #CORRECTABLE}): a citation that names no one element or does not hold its quote, a duty that does not
     * quote the criteria, a basis that points past its citations, a claim about the whole checkout without a search of
     * it, an absence that no search names or whose matches the result does not explain, a Met that claims more than an
     * incomplete capture shows, and a problem that states a part the review did not read. It reads as staging reads and
     * writes nothing. A refusal that no correction answers is left for staging to record. An example on the lines of a
     * problem is no refusal: the verifier leaves it out.
     */
    public List<Refused> check(
            ReviewEvidence files,
            List<ReviewAssignmentSnapshot> assignments,
            Supplier<ReviewKind> reviewKind,
            List<SubmittedResultDTO> entries,
            List<RuntimeNonResultDTO> nonResults) {
        var pinned = pinned(assignments, entries, nonResults);
        if (entries.size() != 1) return List.of();
        var entry = entries.getFirst();
        var checked = answers.check(
                new AnswerCheck.Questions(pinned, reviewKind),
                new AnswerCheck.KeptVersion(
                        files,
                        () -> mapper.treeToValue(
                                Objects.requireNonNull(files.capture()).path("manifest"), JobFolderIndex.class)),
                entry);
        if (checked.decision() instanceof AnswerCheck.Mismatch mismatch) throw refusal(mismatch);
        if (!(checked.decision() instanceof AnswerCheck.Rejected rejected)) return List.of();
        return rejected.refusals().stream()
                .filter(refused -> CORRECTABLE.contains(refused.reason()))
                .toList();
    }

    /**
     * The stored detail of a withheld result. A refusal can name many citations, so its message can be longer than
     * the store keeps. The check returns the whole message, so the correction sees all of it.
     */
    static String detail(String message) {
        int max = ReviewAssignmentStore.MAX_WITHHOLDING_DETAIL;
        if (message.length() <= max) return message;
        int end = max - 1;
        if (Character.isHighSurrogate(message.charAt(end - 1))) end--;
        return message.substring(0, end) + "…";
    }

    /** One reason that admission refuses a result, with what a reader or a correction needs to know. */
    public record Refused(CandidateRefusal reason, String message) {}

    private static Map<String, ReviewAssignmentSnapshot> pinned(
            List<ReviewAssignmentSnapshot> assignments,
            List<SubmittedResultDTO> entries,
            List<RuntimeNonResultDTO> nonResults) {
        Map<String, ReviewAssignmentSnapshot> pinned = assignments.stream()
                .collect(Collectors.toUnmodifiableMap(ReviewAssignmentSnapshot::practiceSlug, Function.identity()));
        var seen = new HashSet<String>();
        for (var entry : entries) {
            if (!seen.add(entry.practiceSlug()))
                throw new ResultsRefusedException("ambiguous_practice_results", "A practice repeats in the submission");
            var mismatch = AnswerCheck.mismatch(pinned, entry);
            if (mismatch != null) throw refusal(mismatch);
        }
        for (var nonResult : nonResults) {
            if (!seen.add(nonResult.practiceSlug()))
                throw new ResultsRefusedException("ambiguous_practice_results", "A practice repeats in the submission");
            if (!pinned.containsKey(nonResult.practiceSlug()))
                throw new ResultsRefusedException("practice_not_admitted", "The practice is not assigned to this job");
        }
        return pinned;
    }

    private static ResultsRefusedException refusal(AnswerCheck.Mismatch mismatch) {
        return switch (mismatch) {
            case PRACTICE_NOT_ADMITTED ->
                new ResultsRefusedException("practice_not_admitted", "The practice is not assigned to this job");
            case WRONG_ATTRIBUTION ->
                new ResultsRefusedException(
                        "wrong_attribution", "The submitted item or version differs from the frozen assignment");
        };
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

    /** One withheld result, with the source gap that withheld it when a capture left part of a source out. */
    public record WithheldAssignment(
            ReviewAssignmentSnapshot assignment,
            CandidateRefusal reason,
            String message,
            @Nullable SourceGap gap) {
        /** The message is stored and can quote the result or a search, so it repeats no key. */
        public WithheldAssignment {
            message = CredentialForm.withoutValues(message);
        }
    }

    private ResultCandidate result(ReviewAssignmentSnapshot assignment, Candidate candidate) {
        var problems = new ArrayList<ProblemCandidate>();
        for (int i = 0; i < candidate.problems().size(); i++) {
            var problem = candidate.problems().get(i);
            problems.add(new ProblemCandidate(
                    i,
                    problem.key(),
                    problem.severity(),
                    problem.summary(),
                    problem.explanation(),
                    problem.citations(),
                    problem.basis(),
                    problem.nextStep()));
        }
        var evidence = new ResultEvidence(
                candidate.citations(), candidate.search(), candidate.inapplicability(), candidate.openQuestions());
        return new ResultCandidate(
                assignment.practice().practiceId(),
                assignment.practice().practiceVersionId(),
                assignment.item().itemId(),
                assignment.version().value(),
                assignment.developerId(),
                candidate.outcome(),
                candidate.summary(),
                candidate.explanation(),
                evidence,
                candidate.example(),
                candidate.coverage(),
                problems);
    }
}
