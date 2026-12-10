package de.tum.cit.aet.hephaestus.agent.handler;

import de.tum.cit.aet.hephaestus.agent.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.agent.context.JobFolderIndex;
import de.tum.cit.aet.hephaestus.agent.handler.candidate.Candidate;
import de.tum.cit.aet.hephaestus.agent.handler.candidate.CandidateParser;
import de.tum.cit.aet.hephaestus.agent.handler.candidate.CandidateRefusedException;
import de.tum.cit.aet.hephaestus.agent.handler.spi.PreparedResults;
import de.tum.cit.aet.hephaestus.agent.handler.spi.ResultsRefusedException;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.AdmissionResponseDTO;
import de.tum.cit.aet.hephaestus.agent.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.evidence.AppliesWhenCheck;
import de.tum.cit.aet.hephaestus.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.evidence.SourceAuthority;
import de.tum.cit.aet.hephaestus.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.practices.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.practices.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.practices.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.practices.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.practices.spi.ReadReceipt;
import de.tum.cit.aet.hephaestus.practices.spi.ReadReceiptStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.practices.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.ResultStore;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewWithholdings;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
@ConditionalOnServerRole
public class ReviewOutputService {
    /** The refusals that a correction can answer: what a session can fix by citing, searching or claiming again. */
    static final Set<CandidateRefusal> CORRECTABLE = Set.of(
            CandidateRefusal.CITATION_ELEMENT_UNRESOLVED,
            CandidateRefusal.QUOTE_UNVERIFIED,
            CandidateRefusal.BASIS_CITATION_OUT_OF_RANGE,
            CandidateRefusal.ABSENCE_NOT_SEARCHED,
            CandidateRefusal.ABSENCE_HITS_UNEXPLAINED,
            CandidateRefusal.MET_ON_INCOMPLETE_CAPTURE,
            CandidateRefusal.CLAIM_ON_UNREAD_WORDS);

    private final ReviewJobAssignments assignments;
    private final CandidateEvidenceVerifier verifier;
    private final ResultStore results;
    private final ReviewAssignmentStore assignmentStore;
    private final EvidenceFileReads files;
    private final ClasspathSourceCatalogRegistry catalogs;
    private final ObjectMapper mapper;

    public ReviewOutputService(
            ReviewJobAssignments assignments,
            CandidateEvidenceVerifier verifier,
            ResultStore results,
            ObjectMapper mapper,
            EvidenceFileReads files,
            ClasspathSourceCatalogRegistry catalogs,
            ReviewAssignmentStore assignmentStore) {
        this.assignments = assignments;
        this.verifier = verifier;
        this.results = results;
        this.mapper = mapper;
        this.files = files;
        this.catalogs = catalogs;
        this.assignmentStore = assignmentStore;
    }

    public PreparedResults prepareStage(
            ReviewJob job, AdmissionRequestDTO submission, BiConsumer<ReviewJob, List<ResultCandidate>> record) {
        var pinned = pinned(job, submission);
        var review = assignments.review(job);
        JsonNode originalCapture = Objects.requireNonNull(job.getCapture());
        var manifest = mapper.treeToValue(originalCapture.path("manifest"), JobFolderIndex.class);
        var receipts = submission.results().stream()
                .flatMap(entry -> entry.readReceipts().stream())
                .toList();
        var resolvedManifest = manifest;
        Predicate<ReadReceipt> searchedAsCaptured = search -> files.capturedCheckoutDigest(job, search)
                .filter(digest -> digest.equals(search.contentDigest()))
                .isPresent();
        var admitted = new ArrayList<ResultCandidate>();
        var withheld = new LinkedHashMap<String, AdmissionResponseDTO.Withheld>();
        var refusals = new ArrayList<WithheldAssignment>();
        for (var entry : submission.results()) {
            var assignment = Objects.requireNonNull(pinned.get(entry.practiceSlug()));
            Candidate candidate;
            try {
                candidate = CandidateParser.parse(entry.candidate());
            } catch (CandidateRefusedException refused) {
                refusals.add(new WithheldAssignment(
                        assignment, refused.refusal(), Objects.requireNonNull(refused.getMessage())));
                continue;
            }
            if (candidate.coverage() instanceof HostCoverage host
                    && !host.receipts().equals(entry.readReceipts())) {
                refusals.add(new WithheldAssignment(
                        assignment,
                        CandidateRefusal.COVERAGE_INCONSISTENT,
                        "Host coverage differs from the submitted read receipts"));
                continue;
            }
            try {
                resolvedManifest = files.registerReadReceipts(job, resolvedManifest, entry.readReceipts(), catalogs);
            } catch (IllegalArgumentException | IllegalStateException refusal) {
                refusals.add(new WithheldAssignment(
                        assignment,
                        CandidateRefusal.COVERAGE_INCONSISTENT,
                        Objects.requireNonNull(refusal.getMessage())));
                continue;
            }
            var assessed = assess(job, assignment, review.kind(), candidate, resolvedManifest, searchedAsCaptured);
            var verified = assessed.admitted();
            if (verified != null) admitted.add(result(assignment, verified));
            else {
                var first = assessed.refusals().getFirst();
                refusals.add(new WithheldAssignment(assignment, first.reason(), first.message()));
            }
        }
        int attempt = job.getAttempt();
        UUID runId = job.getRunId();
        JsonNode capture = Objects.requireNonNull(job.getCapture()).deepCopy();
        var retainedManifest = resolvedManifest;
        return owned -> {
            if (!job.getId().equals(owned.getId())
                    || attempt != owned.getAttempt()
                    || !runId.equals(owned.getRunId())
                    || !capture.equals(owned.getCapture())) {
                throw new ResultAdmissionService.StaleAttemptException();
            }
            for (var refusal : refusals) {
                assignmentStore.withhold(
                        owned.getWorkspaceId(), refusal.assignment().id(), refusal.reason(), refusal.message());
                var entry = new AdmissionResponseDTO.Withheld(
                        refusal.assignment().practiceSlug(),
                        Long.toString(refusal.assignment().item().itemId()),
                        refusal.reason().wireValue());
                withheld.put(entry.practiceSlug(), entry);
            }
            for (var nonResult : submission.nonResults()) {
                var assignment = Objects.requireNonNull(pinned.get(nonResult.practiceSlug()));
                assignmentStore.fail(
                        owned.getWorkspaceId(),
                        assignment.id(),
                        owned.getId(),
                        ReviewWithholdings.unmeasured(nonResult.reason()),
                        "The runtime ended this practice without a result ("
                                + nonResult.reason().name() + ").");
            }
            ObjectNode retained = (ObjectNode) capture.deepCopy();
            retained.set("manifest", mapper.valueToTree(retainedManifest));
            retained.set("readReceipts", mapper.valueToTree(receipts));
            retained.set("withheld", mapper.valueToTree(withheld.values()));
            retained.set("nonResults", mapper.valueToTree(submission.nonResults()));
            owned.setCapture(retained);
            record.accept(owned, List.copyOf(admitted));
        };
    }

    /**
     * The refusals that staging would make of the one submitted result and that one correction can answer
     * ({@link #CORRECTABLE}): a citation that names no one element or does not hold its quote, a basis that points past
     * its citations, an absence that no search names or whose matches the result does not explain, and a Met that
     * claims more than an incomplete capture shows. It reads as staging reads and writes nothing. A refusal that no
     * correction answers is left for staging to record.
     */
    public List<Refused> check(ReviewJob job, AdmissionRequestDTO submission) {
        var pinned = pinned(job, submission);
        if (submission.results().size() != 1) return List.of();
        var entry = submission.results().getFirst();
        var assignment = Objects.requireNonNull(pinned.get(entry.practiceSlug()));
        Candidate candidate;
        try {
            candidate = CandidateParser.parse(entry.candidate());
        } catch (CandidateRefusedException refused) {
            return CORRECTABLE.contains(refused.refusal())
                    ? List.of(new Refused(refused.refusal(), Objects.requireNonNull(refused.getMessage())))
                    : List.of();
        }
        if (candidate.coverage() instanceof HostCoverage host
                && !host.receipts().equals(entry.readReceipts())) return List.of();
        var capture = Objects.requireNonNull(job.getCapture());
        JobFolderIndex manifest;
        try {
            manifest = files.registerReadReceipts(
                    job,
                    mapper.treeToValue(capture.path("manifest"), JobFolderIndex.class),
                    entry.readReceipts(),
                    catalogs);
        } catch (IllegalArgumentException | IllegalStateException refusal) {
            return List.of();
        }
        Predicate<ReadReceipt> searchedAsCaptured = search -> files.capturedCheckoutDigest(job, search)
                .filter(digest -> digest.equals(search.contentDigest()))
                .isPresent();
        return assess(job, assignment, assignments.review(job).kind(), candidate, manifest, searchedAsCaptured)
                .refusals()
                .stream()
                .filter(refused -> CORRECTABLE.contains(refused.reason()))
                .toList();
    }

    /** One reason that admission refuses a result, with what a reader or a correction needs to know. */
    public record Refused(CandidateRefusal reason, String message) {}

    /** What admission makes of one parsed result: the verified result, or its refusals with the first decisive. */
    private record Assessed(@Nullable Candidate admitted, List<Refused> refusals) {}

    private Map<String, ReviewAssignmentSnapshot> pinned(ReviewJob job, AdmissionRequestDTO submission) {
        if (!job.getReviewId().equals(submission.reviewId())
                || !job.getId().equals(submission.jobId())
                || job.getAttempt() != submission.attempt()) throw new ResultAdmissionService.StaleAttemptException();
        Map<String, ReviewAssignmentSnapshot> pinned = assignments.admissible(job).stream()
                .collect(Collectors.toUnmodifiableMap(ReviewAssignmentSnapshot::practiceSlug, Function.identity()));
        var seen = new HashSet<String>();
        for (var entry : submission.results()) {
            if (!seen.add(entry.practiceSlug()))
                throw new ResultsRefusedException("ambiguous_practice_results", "A practice repeats in the submission");
            var assignment = pinned.get(entry.practiceSlug());
            if (assignment == null)
                throw new ResultsRefusedException("practice_not_admitted", "The practice is not assigned to this job");
            if (!Long.toString(assignment.item().itemId()).equals(entry.itemId())
                    || !assignment.version().value().equals(entry.itemVersion())) {
                throw new ResultsRefusedException(
                        "wrong_attribution", "The submitted item or version differs from the frozen assignment");
            }
        }
        for (var nonResult : submission.nonResults()) {
            if (!seen.add(nonResult.practiceSlug()))
                throw new ResultsRefusedException("ambiguous_practice_results", "A practice repeats in the submission");
            if (!pinned.containsKey(nonResult.practiceSlug()))
                throw new ResultsRefusedException("practice_not_admitted", "The practice is not assigned to this job");
        }
        return pinned;
    }

    /**
     * Admission of one parsed result whose host coverage and read receipts already hold. The first refusal is the one
     * staging records: the verifier's and the absence search's refusals come first, as they did before the completeness
     * check, and the completeness check follows them, so a correction learns of every refusal it can answer.
     */
    private Assessed assess(
            ReviewJob job,
            ReviewAssignmentSnapshot assignment,
            ReviewKind kind,
            Candidate candidate,
            JobFolderIndex manifest,
            Predicate<ReadReceipt> searchedAsCaptured) {
        var captured = CapturedEvidence.of(manifest);
        var level = assignment.practice().level();
        if (level == PracticeLevel.MEMBER
                && candidate.outcome().isMet()
                && !hasCompleteAssignedRead(assignment, candidate, manifest, captured)) {
            return new Assessed(
                    null,
                    List.of(new Refused(
                            CandidateRefusal.COVERAGE_INCONSISTENT,
                            "A scan MET needs complete host coverage and a complete read of its assigned"
                                    + " pinned file")));
        }
        var refusals = new ArrayList<Refused>();
        Candidate verified = null;
        try {
            verified = verifier.verifyCandidate(job, assignment, kind, candidate, captured);
            // After the verifier, so every cited source is one the catalog knows.
            requireDeclaredSources(assignment, verified);
            requireSearchedAbsence(level, candidate, captured, searchedAsCaptured, refusals);
        } catch (CandidateEvidenceVerifier.Unverified refusal) {
            refusals.add(new Refused(refusal.refusal(), Objects.requireNonNull(refusal.getMessage())));
        }
        var incomplete = incompleteCapture(candidate, captured);
        if (incomplete != null) refusals.add(new Refused(CandidateRefusal.MET_ON_INCOMPLETE_CAPTURE, incomplete));
        var unread = unreadWords(candidate, captured);
        if (unread != null) refusals.add(new Refused(CandidateRefusal.CLAIM_ON_UNREAD_WORDS, unread));
        return new Assessed(refusals.isEmpty() ? verified : null, List.copyOf(refusals));
    }

    /**
     * Why a Met claims more than its capture shows, or null. A Met whose words claim every, each, all or only of what it
     * judges, or that something is not there ({@link WholeScopeClaims}), speaks for the whole of its sources. When a
     * source it cites or consulted names what its capture left out, the capture cannot show that, so admission refuses
     * the Met: the capture limit is never read as a claim about the work. The message names the words and the kinds
     * left out, or that the capture is partial, never how many, since the capture does not count them. A source that
     * left out only words their authors refuse has no gap ({@link CapturedEvidence#gap}); {@link #unreadWords} decides
     * that case. A Not met, a Met bounded to what its citations show, and any result on a whole capture are unaffected.
     */
    static @Nullable String incompleteCapture(Candidate candidate, CapturedEvidence captured) {
        if (!candidate.outcome().isMet()) return null;
        var claim = WholeScopeClaims.claim(candidate);
        if (claim == null) return null;
        var gaps = new ArrayList<String>();
        for (var source : scope(candidate)) {
            var gap = captured.gap(source);
            if (gap != null) gaps.add(gap);
        }
        if (gaps.isEmpty()) return null;
        return "The Met says \"" + claim.marker() + "\" in \"" + claim.clause()
                + "\", which speaks for all of what it judges or says something is absent, but its capture is"
                + " incomplete: " + String.join("; ", gaps)
                + ". Claim only what the cited elements show, or answer Could not determine";
    }

    /**
     * Why a Met or a Not met speaks for words that the review did not read, or null. A source that left out only words
     * their authors refuse has no gap, but a result that speaks for the whole of it ({@link WholeScopeClaims}) also
     * speaks for those words: "every message is resolved" or "no reply answers the question" may be false there. A
     * wrong claim about someone's work costs trust either way, so the outcome does not matter. A result bounded to what
     * its citations show is unaffected. A Met whose source also has a gap gets that refusal from
     * {@link #incompleteCapture} instead.
     */
    static @Nullable String unreadWords(Candidate candidate, CapturedEvidence captured) {
        var outcome = candidate.outcome();
        if (outcome != ResultOutcome.MET && outcome != ResultOutcome.NOT_MET) return null;
        var claim = WholeScopeClaims.claim(candidate);
        if (claim == null) return null;
        var unread = scope(candidate).stream()
                .filter(source -> captured.leftWordsOut(source) && !(outcome.isMet() && captured.gap(source) != null))
                .map(SourceKind::value)
                .toList();
        if (unread.isEmpty()) return null;
        return "The result says \"" + claim.marker() + "\" in \"" + claim.clause()
                + "\", which speaks for all of what it judges or says something is absent, but the review did not read"
                + " the words left out of " + String.join(", ", unread)
                + ". Claim only what the cited elements show, or answer Could not determine";
    }

    /** The sources that a result cites or consulted. */
    private static Set<SourceKind> scope(Candidate candidate) {
        var sources = new LinkedHashSet<SourceKind>();
        candidate.allCitations().forEach(citation -> sources.add(citation.sourceKind()));
        var search = candidate.search();
        if (search != null) sources.addAll(search.consulted());
        return sources;
    }

    public AdmissionReceipt seal(ReviewJob job, List<ResultCandidate> staged) {
        var admitted = new ArrayList<>(staged);
        var assigned = assignments.load(job);
        var applicability =
                Objects.requireNonNull(job.getCapture()).path("readiness").path("applicability");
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
                job.getWorkspaceId(),
                job.getReviewId(),
                job.getId(),
                job.getAttempt(),
                List.copyOf(admitted),
                quoteProbe(job));
    }

    /**
     * Problem lineage asks whether an earlier problem's quoted text is still in this attempt's capture. An attempt
     * whose capture no longer reads as a whole manifest answers that it cannot say.
     */
    private CapturedTextProbe quoteProbe(ReviewJob job) {
        var capture = job.getCapture();
        if (capture == null || !capture.path("manifest").isObject()) return CapturedTextProbe.NONE;
        try {
            return new CapturedQuoteProbe(job, CapturedEvidence.of(job, mapper), files);
        } catch (RuntimeException unreadable) {
            return CapturedTextProbe.NONE;
        }
    }

    /**
     * Refuses a result whose consulted sources were not read whole, at every practice level and for every outcome but
     * Could not determine. A result names as consulted ({@code search.consulted}, {@code inapplicability.consulted})
     * the sources that it says something is absent from, so it speaks for all of each. A source that is staged as
     * captured and names a gap cannot show an absence ({@code SOURCE_UNAVAILABLE}), and that refusal is final. One that
     * left out words their authors refuse cannot either, because the review did not read those words. That refusal
     * ({@code CLAIM_ON_UNREAD_WORDS}) is added to {@code refusals} and the checks after it go on, so the correction
     * also answers their correctable refusals. The result's wording does not decide this, only the sources that it
     * names. A checkout is judged by the rules below, not by its staged capture.
     *
     * <p>In an item review, it also refuses a result that says a checkout lacks something: it names the checkout as
     * searched, or its words say the repository beyond its citations lacks something ({@link AbsenceClaims}), and its
     * receipts hold no search of the whole checkout that ran to the end, captured complete at the searched commit, or
     * none that names what it says is absent. A complete read of one file is a complete source of that file, not of the
     * checkout (ADR 0064 § Absence). A checkout that the capture did not hold whole is a capture limit, so no search
     * could support the claim. A scan has no checkout search to judge, and its checkout holds only the paths that the
     * scan was given. So a scan result that names the checkout as consulted needs each of those paths. A
     * could-not-determine result says nothing about the work. A command in the sandbox can change the sandbox's
     * checkout, so a search counts only when the digest of the bytes it searched equals the digest of the captured
     * checkout ({@code searchedAsCaptured}, ADR 0079 § Evidence authority).
     */
    private void requireSearchedAbsence(
            PracticeLevel level,
            Candidate candidate,
            CapturedEvidence captured,
            Predicate<ReadReceipt> searchedAsCaptured,
            List<Refused> refusals) {
        if (candidate.outcome() == ResultOutcome.COULD_NOT_DETERMINE
                || !(candidate.coverage() instanceof HostCoverage host)) return;
        var consulted = new ArrayList<SourceKind>();
        var search = candidate.search();
        if (search != null) consulted.addAll(search.consulted());
        var inapplicability = candidate.inapplicability();
        if (inapplicability != null) consulted.addAll(inapplicability.consulted());
        boolean claimed = AbsenceClaims.claimed(candidate);
        if (consulted.isEmpty() && !claimed) return;
        var checkouts = captured.listedSources().stream()
                .filter(kind -> catalogs.requireSource(kind).authority() == SourceAuthority.UPSTREAM_SNAPSHOT)
                .toList();
        // A checkout is not judged by its staged capture: the sandbox searches the checkout itself, and that search
        // can still run to the end when the staged diff or tree left files out. The rules below decide it.
        var staged =
                consulted.stream().filter(kind -> !checkouts.contains(kind)).toList();
        var cut = staged.stream().filter(captured::leftPartOut).findFirst();
        if (cut.isPresent())
            throw new CandidateEvidenceVerifier.Unverified(
                    CandidateRefusal.SOURCE_UNAVAILABLE,
                    "The result names " + cut.get().value() + " as consulted, but its capture left part of it out, "
                            + "so it cannot show that something is absent",
                    null);
        staged.stream()
                .filter(captured::leftWordsOut)
                .findFirst()
                .ifPresent(unread -> refusals.add(new Refused(
                        CandidateRefusal.CLAIM_ON_UNREAD_WORDS,
                        "The result names " + unread.value() + " as consulted, but the review did not read the words"
                                + " left out of it, so it cannot show that something is absent. Claim nothing absent"
                                + " from it, or answer Could not determine")));
        if (level != PracticeLevel.ITEM) {
            var partial = consulted.stream()
                    .filter(kind -> checkouts.contains(kind) && !captured.capturedWhole(kind))
                    .findFirst();
            if (partial.isPresent())
                throw new CandidateEvidenceVerifier.Unverified(
                        CandidateRefusal.SOURCE_UNAVAILABLE,
                        "The result names " + partial.get().value() + " as consulted, but the capture does not hold"
                                + " it whole, so it cannot show that something is absent",
                        null);
            return;
        }
        var named = consulted.stream().filter(checkouts::contains).findFirst().orElse(null);
        if (named == null && (checkouts.isEmpty() || !claimed)) return;
        var searchable = named == null ? checkouts : List.of(named);
        var searches = host.receipts().stream()
                .filter(receipt -> receipt.status() == ReadReceiptStatus.SEARCHED
                        && ".".equals(receipt.path())
                        && searchable.contains(receipt.sourceKind())
                        && captured.completeAt(receipt.sourceKind(), receipt.version()))
                .toList();
        var asCaptured = searches.stream()
                .filter(searchedAsCaptured)
                .filter(receipt -> receipt.pattern() != null)
                .toList();
        String claim = named != null
                ? "The result names " + named.value() + " as searched"
                : "The result says the repository lacks something beyond its citations";
        if (!asCaptured.isEmpty()) {
            requireSearchFor(candidate, asCaptured, claim, named != null);
            return;
        }
        if (searchable.stream().noneMatch(captured::capturedWhole))
            throw new CandidateEvidenceVerifier.Unverified(
                    CandidateRefusal.SOURCE_UNAVAILABLE,
                    claim + ", but the capture does not hold the whole checkout, so no search can show that",
                    null);
        if (!searches.isEmpty())
            throw new CandidateEvidenceVerifier.Unverified(
                    CandidateRefusal.COVERAGE_INCONSISTENT,
                    claim + ", but its search did not read the checkout as it was captured",
                    null);
        throw new CandidateEvidenceVerifier.Unverified(
                CandidateRefusal.CONSULTED_SOURCE_UNREAD,
                claim + ", but its receipts hold no search of the whole checkout to the end",
                null);
    }

    /**
     * Refuses a claim that no search names, and one that a search with matches names when the result does not say what
     * those are. A match need not refute an absence, but the result must face it. A ruled-out prerequisite accounts for
     * its search in {@code ruledOutBy}.
     */
    private static void requireSearchFor(
            Candidate candidate, List<ReadReceipt> searches, String claim, boolean consulted) {
        var patterns = searches.stream().map(ReadReceipt::pattern).toList();
        if (!AbsenceClaims.searchedFor(candidate, patterns, consulted))
            throw new CandidateEvidenceVerifier.Unverified(
                    CandidateRefusal.ABSENCE_NOT_SEARCHED,
                    claim + ", but no search of the whole checkout names what it says is absent",
                    null);
        var search = candidate.search();
        var inapplicability = candidate.inapplicability();
        var hits = search != null ? search.hits() : inapplicability != null ? inapplicability.hits() : null;
        if (hits != null && !hits.isBlank()) return;
        var withMatches = searches.stream()
                .filter(receipt -> !Objects.equals(receipt.matches(), 0))
                .map(ReadReceipt::pattern)
                .toList();
        if (AbsenceClaims.hitsOwed(candidate, withMatches, consulted))
            throw new CandidateEvidenceVerifier.Unverified(
                    CandidateRefusal.ABSENCE_HITS_UNEXPLAINED,
                    claim + ", but a search that names it found matches, and the result does not say what they are",
                    null);
    }

    /**
     * Refuses a result that cites, or says it consulted, a source its practice does not declare: such a result rests
     * on evidence the practice never asked for. The session's opening and its read tools hold only declared sources,
     * but {@code bash} can read every captured file (ADR 0086 § Update 2026-11-14). Every session reads the sources
     * of {@link SandboxLayout#READ_THROUGH_GIT} in its checkout. Capture-only Applies when sources do not grant runtime
     * reads. The server creates a proven Does not apply result separately, without a runtime candidate.
     */
    private void requireDeclaredSources(ReviewAssignmentSnapshot assignment, Candidate candidate) {
        var reads =
                assignment.practice().definition().reads(assignment.practice().level());
        var declared = new HashSet<SourceKind>(SandboxLayout.READ_THROUGH_GIT);
        reads.sources().forEach(read -> declared.add(read.source()));
        var cited = new ArrayList<SourceKind>();
        candidate.allCitations().forEach(citation -> cited.add(citation.sourceKind()));
        var search = candidate.search();
        if (search != null) cited.addAll(search.consulted());
        var inapplicability = candidate.inapplicability();
        if (inapplicability != null) cited.addAll(inapplicability.consulted());
        var undeclared = cited.stream()
                .filter(source -> !declared.contains(source))
                .map(SourceKind::value)
                .distinct()
                .sorted()
                .toList();
        if (undeclared.isEmpty()) return;
        throw new CandidateEvidenceVerifier.Unverified(
                CandidateRefusal.UNDECLARED_SOURCE_CITED,
                "The result cites " + String.join(", ", undeclared) + ", which the practice does not declare",
                null);
    }

    private static boolean hasCompleteAssignedRead(
            ReviewAssignmentSnapshot assignment,
            Candidate candidate,
            JobFolderIndex manifest,
            CapturedEvidence captured) {
        if (!(candidate.coverage() instanceof HostCoverage host) || !host.complete()) return false;
        String path = assignment.item().path();
        String commit = assignment.version().baseVersion();
        if (path == null || commit == null) return false;
        return host.receipts().stream()
                .anyMatch(receipt -> receipt.status() == ReadReceiptStatus.COMPLETE
                        && path.equals(receipt.path())
                        && commit.equals(receipt.version())
                        && receipt.contentDigest() != null
                        && receipt.contentDigest().matches("[0-9a-f]{64}")
                        && captured.availableSources().contains(receipt.sourceKind())
                        && manifest.citableTexts().stream()
                                .anyMatch(text -> text.source()
                                                .equals(receipt.sourceKind().value())
                                        && text.path().equals(path)
                                        && text.side() == CitationSide.NEW
                                        && commit.equals(text.commit())
                                        && text.sha256().equals(receipt.contentDigest())));
    }

    private record WithheldAssignment(ReviewAssignmentSnapshot assignment, CandidateRefusal reason, String message) {}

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
