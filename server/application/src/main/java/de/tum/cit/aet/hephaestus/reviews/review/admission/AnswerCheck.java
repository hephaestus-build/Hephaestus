package de.tum.cit.aet.hephaestus.reviews.review.admission;

import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.reviews.review.admission.ReviewOutputService.Refused;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.Candidate;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.CandidateParser;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.CandidateRefusedException;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.DutyBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.ReadReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.ReadReceiptStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAuthority;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.UnreadContent;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemEvidence;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** Checks one answer against its assigned question and the evidence kept for it. */
final class AnswerCheck {
    private final CandidateEvidenceVerifier verifier;
    private final ClasspathSourceCatalogRegistry catalogs;
    private final ItemDescriptorRegistry items;

    AnswerCheck(
            CandidateEvidenceVerifier verifier, ClasspathSourceCatalogRegistry catalogs, ItemDescriptorRegistry items) {
        this.verifier = verifier;
        this.catalogs = catalogs;
        this.items = items;
    }

    sealed interface Decision permits Accepted, Rejected, Mismatch {}

    record Accepted(Candidate candidate) implements Decision {}

    /** Staging keeps the first reason. A correction can address several reasons at once. */
    record Rejected(List<Refused> refusals, @Nullable SourceGap gap) implements Decision {
        Rejected {
            refusals = List.copyOf(refusals);
            if (refusals.isEmpty()) throw new IllegalArgumentException("A refusal needs a reason");
        }

        Rejected(CandidateRefusal reason, String message) {
            this(List.of(new Refused(reason, message)), null);
        }

        Refused first() {
            return refusals.getFirst();
        }
    }

    /** A submission for another question stops the batch before admission reads evidence. */
    enum Mismatch implements Decision {
        PRACTICE_NOT_ADMITTED,
        WRONG_ATTRIBUTION
    }

    static @Nullable Mismatch mismatch(Map<String, ReviewAssignmentSnapshot> questions, SubmittedResultDTO answer) {
        var assigned = questions.get(answer.practiceSlug());
        if (assigned == null) return Mismatch.PRACTICE_NOT_ADMITTED;
        if (!Long.toString(assigned.item().itemId()).equals(answer.itemId())
                || !assigned.version().value().equals(answer.itemVersion())) return Mismatch.WRONG_ATTRIBUTION;
        return null;
    }

    /** If the answer fails before receipt registration, the previous manifest still applies. */
    record Checked(@Nullable JobFolderIndex registered, Decision decision) {}

    record Questions(Map<String, ReviewAssignmentSnapshot> assignments, Supplier<ReviewKind> kind) {}

    record KeptVersion(ReviewEvidence files, Supplier<JobFolderIndex> manifest) {}

    Checked check(Questions questions, KeptVersion version, SubmittedResultDTO entry) {
        var mismatch = mismatch(questions.assignments(), entry);
        if (mismatch != null) return new Checked(null, mismatch);
        var assignment = Objects.requireNonNull(questions.assignments().get(entry.practiceSlug()));
        var files = version.files();
        Candidate candidate;
        try {
            candidate = CandidateParser.parse(entry.candidate());
        } catch (CandidateRefusedException refused) {
            return new Checked(null, new Rejected(refused.refusal(), Objects.requireNonNull(refused.getMessage())));
        }
        if (candidate.coverage() instanceof HostCoverage host
                && !host.receipts().equals(entry.readReceipts())) {
            return new Checked(
                    null,
                    new Rejected(
                            CandidateRefusal.COVERAGE_INCONSISTENT,
                            "Host coverage differs from the submitted read receipts"));
        }

        JobFolderIndex resolved;
        try {
            resolved = files.registerReadReceipts(version.manifest().get(), entry.readReceipts(), catalogs);
        } catch (IllegalArgumentException | IllegalStateException refusal) {
            return new Checked(
                    null,
                    new Rejected(CandidateRefusal.COVERAGE_INCONSISTENT, Objects.requireNonNull(refusal.getMessage())));
        }
        Predicate<ReadReceipt> searchedAsCaptured = search -> files.capturedCheckoutDigest(search)
                .filter(digest -> digest.equals(search.contentDigest()))
                .isPresent();
        return new Checked(
                resolved, assess(files, assignment, questions.kind().get(), candidate, resolved, searchedAsCaptured));
    }

    /** How many searches a refusal names, and how much of a claim or a search it quotes: a stored refusal is short. */
    private static final int NAMED_SEARCHES = 3;

    private static final int QUOTED_CHARS = 100;

    /**
     * Admission of one parsed result whose host coverage and read receipts already hold. The first refusal is the one
     * staging records: the verifier's and the absence search's refusals come first, as they did before the completeness
     * check, and the completeness check follows them, so a correction learns of every refusal it can answer.
     */
    private Decision assess(
            ReviewEvidence files,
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
            return new Rejected(
                    CandidateRefusal.COVERAGE_INCONSISTENT,
                    "A scan MET needs complete host coverage and a complete read of its assigned" + " pinned file");
        }
        var refusals = new ArrayList<Refused>();
        // The verified candidate can lack its example, whose note then claims nothing.
        // Without a verified one, the checks below read the candidate as it was submitted.
        var kept = candidate;
        SourceGap gap = null;
        try {
            kept = verifier.verifyCandidate(files, assignment, kind, candidate, captured);
            // After the verifier, so every cited source is one the catalog knows.
            var reads = assignment.practice().definition().reads(level);
            requireDeclaredSources(reads, kept);
            // A file's search covers its assigned file, whose complete read the check above requires.
            if (level == PracticeLevel.ITEM)
                requireSearchedAbsence(
                        kept,
                        captured,
                        searchedAsCaptured,
                        items.descriptorFor(assignment.item().kind())
                                .orElseThrow(() -> new IllegalStateException("No descriptor for item kind "
                                        + assignment.item().kind().value()))
                                .evidence(),
                        reads);
        } catch (CandidateEvidenceVerifier.Unverified refusal) {
            refusals.addAll(refusal.refusals());
            gap = refusal.gap();
        }
        // The checks above compare the exact words with searches, criteria and quotes. From here on, the words are read
        // by people: the store and the refusals below keep no key that they repeat.
        var shown = kept.withWords(CredentialForm::withoutValues);
        var incomplete = incompleteCapture(shown, captured);
        if (incomplete != null) refusals.add(new Refused(CandidateRefusal.MET_ON_INCOMPLETE_CAPTURE, incomplete));
        var unconfirmed = unconfirmedProblem(shown);
        if (unconfirmed != null) refusals.add(new Refused(CandidateRefusal.PROBLEM_UNCONFIRMED, unconfirmed));
        return refusals.isEmpty() ? new Accepted(shown) : new Rejected(refusals, gap);
    }

    /**
     * Why a result claims more than its capture shows, or null. A Met whose words claim every, each, all or only of what it
     * judges, or that something is not there ({@link WholeScopeClaims}), speaks for the whole of its sources. When a
     * source it cites or consulted names what its capture left out, the capture cannot show that, so admission refuses
     * the Met: the capture limit is never read as a claim about the work. The message names the words and the kinds
     * left out, or that the capture is partial, never how many, since the capture does not count them. A source that
     * left out only {@link UnreadContent} is an exception when the Met names each unread kind ({@link UnreadBoundary}).
     * A result bounded to what its citations show, and any result on a whole capture, are unaffected.
     *
     * <p>A Not met with such words is refused only for a source that left out words whose authors refuse AI processing
     * ({@link LeftOutWords}): "no reply answers the question" may be false in the words that the review did not read.
     */
    static @Nullable String incompleteCapture(Candidate candidate, CapturedEvidence captured) {
        boolean met = candidate.outcome().isMet();
        if (!met && candidate.outcome() != ResultOutcome.NOT_MET) return null;
        var claim = WholeScopeClaims.claim(candidate);
        if (claim == null) return null;
        var sources = new LinkedHashSet<SourceKind>();
        candidate.allCitations().forEach(citation -> sources.add(citation.sourceKind()));
        var search = candidate.search();
        if (search != null) sources.addAll(search.consulted());
        var gaps = new ArrayList<String>();
        for (var source : sources) {
            if (!met && !captured.leftWordsOut(source)) continue;
            // A Met over the text, that names what the capture did not read, speaks only for the text.
            var unread = captured.unreadOnly(source);
            if (unread != null
                    && UnreadBoundary.unnamed(unread, candidate, source).isEmpty()) continue;
            var gap = captured.gap(source);
            if (gap != null) gaps.add(gap);
        }
        if (gaps.isEmpty()) return null;
        return (met ? "The Met" : "The Not met") + " says \"" + claim.marker() + "\" in \"" + claim.clause()
                + "\", which speaks for all of what it judges or says something is absent, but its capture is"
                + " incomplete: " + String.join("; ", gaps)
                + ". Claim only what the cited elements show, or answer Could not determine";
    }

    /** Why a problem is no confirmed defect, or null: {@link UnconfirmedProblems}. */
    static @Nullable String unconfirmedProblem(Candidate candidate) {
        var unconfirmed = UnconfirmedProblems.first(candidate);
        if (unconfirmed == null) return null;
        return "Problem " + (unconfirmed.problem() + 1) + " says \"" + unconfirmed.clause()
                + "\", which states a part of the work that the review did not read, not a defect that it confirmed."
                + " Read that part and confirm a defect, or retract the problem and name what the review did not read"
                + " in the result's open questions";
    }

    /**
     * A duty problem says the item lacks something. It speaks for each source it cites and each of the item's own
     * sources ({@link ItemEvidence#itemSources()}) that the capture lists, if the practice reads it, and always for the
     * record. Git exposes the diff and tree to every session. A partial record that the practice does
     * not declare withholds the result. As for an explicit search, a partial capture supports
     * absence only when a search of that source bounds the claim to its text and names all {@link UnreadContent}
     * left out ({@link UnreadBoundary}). A could-not-determine result makes no claim about the work.
     *
     * <p>The checkout has a separate rule (ADR 0064 § Absence). Naming it as searched or saying the repository lacks
     * something beyond the citations ({@link AbsenceClaims}) requires a search of the whole checkout to the end.
     * The search must name the claim and cover the complete capture at the searched commit. Sandbox commands can
     * change the checkout, so its digest must still match ({@code searchedAsCaptured}, ADR 0079 § Evidence authority).
     */
    private void requireSearchedAbsence(
            Candidate candidate,
            CapturedEvidence captured,
            Predicate<ReadReceipt> searchedAsCaptured,
            ItemEvidence evidence,
            PracticeReads reads) {
        if (candidate.outcome() == ResultOutcome.COULD_NOT_DETERMINE
                || !(candidate.coverage() instanceof HostCoverage host)) return;
        var consulted = new LinkedHashSet<SourceKind>();
        var search = candidate.search();
        if (search != null) consulted.addAll(search.consulted());
        var inapplicability = candidate.inapplicability();
        if (inapplicability != null) consulted.addAll(inapplicability.consulted());
        var cited = new LinkedHashSet<SourceKind>();
        candidate.problems().stream()
                .filter(problem -> problem.basis() instanceof DutyBasis)
                .flatMap(problem -> problem.citations().stream())
                .map(EvidenceCitation::sourceKind)
                .forEach(cited::add);
        boolean claimed = AbsenceClaims.claimed(candidate);
        if (consulted.isEmpty() && cited.isEmpty() && !claimed) return;
        var declared = new LinkedHashSet<SourceKind>();
        reads.sources().forEach(read -> declared.add(read.source()));
        var listed = captured.listedSources();
        var checkouts = listed.stream()
                .filter(kind -> catalogs.requireSource(kind).authority() == SourceAuthority.UPSTREAM_SNAPSHOT)
                .toList();
        var sources = new LinkedHashSet<>(consulted);
        if (!cited.isEmpty()) {
            sources.addAll(cited);
            // The record is part of the work even for a practice that does not declare it.
            var scope = new LinkedHashSet<SourceKind>();
            scope.add(evidence.recordSource());
            scope.addAll(declared);
            for (var kind : scope) {
                if (evidence.itemSources().contains(kind) && listed.contains(kind)) sources.add(kind);
            }
        }
        // The checkout has its own rule below: a search of it can still run to the end.
        var bounded = new LinkedHashMap<SourceKind, Set<UnreadContent>>();
        for (var kind : sources) {
            if (checkouts.contains(kind) || !captured.leftPartOut(kind)) continue;
            // Only a search can bound its claim to the text. A warrant that the practice does not apply speaks for
            // the whole work, and the content left out may be the very work it says is not there.
            boolean warranted =
                    inapplicability != null && inapplicability.consulted().contains(kind);
            // Only a declared read can bound the claim here, even if the session could read the source through Git.
            var unread = warranted || !declared.contains(kind) ? null : captured.unreadOnly(kind);
            if (unread == null) {
                var gap = new SourceGap(kind, captured.limitations(kind), declared.contains(kind));
                throw new CandidateEvidenceVerifier.Unverified(
                        restsOn(kind, consulted, cited) + ", but its capture left part of it out" + gap.named()
                                + ", so it cannot show that something is absent",
                        gap);
            }
            bounded.put(kind, unread);
        }
        for (var entry : bounded.entrySet()) {
            if (!consulted.contains(entry.getKey()))
                throw new CandidateEvidenceVerifier.Unverified(
                        CandidateRefusal.ABSENCE_UNBOUNDED,
                        restsOn(entry.getKey(), consulted, cited) + ", but its capture did not read "
                                + UnreadBoundary.words(entry.getValue()) + ", and the result names no search of it"
                                + " whose boundary names them",
                        null);
            var unnamed = UnreadBoundary.unnamed(entry.getValue(), candidate, entry.getKey());
            if (!unnamed.isEmpty())
                throw new CandidateEvidenceVerifier.Unverified(
                        CandidateRefusal.ABSENCE_UNBOUNDED,
                        restsOn(entry.getKey(), consulted, cited) + ", but its capture did not read "
                                + UnreadBoundary.words(unnamed) + ", and the result does not name them as the limit"
                                + " of what it says is absent",
                        null);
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
        if (searchable.stream().noneMatch(captured::capturedWhole)) {
            var checkout = searchable.getFirst();
            var gap = new SourceGap(checkout, captured.limitations(checkout), declared.contains(checkout));
            throw new CandidateEvidenceVerifier.Unverified(
                    claim + ", but the capture does not hold the whole checkout" + gap.named()
                            + ", so no search can show that",
                    gap);
        }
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

    private static String restsOn(SourceKind kind, Set<SourceKind> consulted, Set<SourceKind> cited) {
        if (consulted.contains(kind)) return "The result names " + kind.value() + " as consulted";
        if (cited.contains(kind))
            return "The result says that what " + kind.value() + " shows lacks what a duty of the criteria asks for";
        return "The duty applies to " + kind.value() + " because it is part of the work";
    }

    /**
     * Refuses a claim that no search names, and one that a search with matches names when the result does not say what
     * those are. A match need not refute an absence, but the result must face it. A ruled-out prerequisite accounts for
     * its search in {@code ruledOutBy}.
     */
    private static void requireSearchFor(
            Candidate candidate, List<ReadReceipt> searches, String claim, boolean consulted) {
        var patterns = searches.stream().map(ReadReceipt::pattern).toList();
        var unsearched = AbsenceClaims.unsearched(candidate, patterns, consulted);
        if (unsearched != null)
            throw new CandidateEvidenceVerifier.Unverified(
                    CandidateRefusal.ABSENCE_NOT_SEARCHED,
                    claim + ", but no search of the whole checkout names what it says is absent: " + quoted(unsearched)
                            + whyUnsearched(unsearched, patterns),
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
     * What stands between a claim and the searches that were to back it: that it names a whole category, or the first
     * {@link #NAMED_SEARCHES} searches that do not count, each with the reason. Only the session and the stored refusal hold these words, no log and no metric.
     */
    private static String whyUnsearched(String claim, List<String> patterns) {
        if (AbsenceClaims.namesCategory(claim))
            return ". That names a whole category, and no search of words can show that one is absent";
        var uncounted = patterns.stream()
                .distinct()
                .filter(pattern -> AbsenceClaims.uncounted(pattern) != null)
                .toList();
        var named = uncounted.stream()
                .limit(NAMED_SEARCHES)
                .map(pattern -> ". The search " + quoted(AbsenceClaims.withoutFlag(pattern))
                        + " does not count, because " + AbsenceClaims.uncounted(pattern))
                .collect(Collectors.joining());
        int more = uncounted.size() - NAMED_SEARCHES;
        return more > 0 ? named + ". " + more + " more do not count" : named;
    }

    /** Part of a claim or a search, for a refusal. A cut can split a key, so its value goes first. */
    private static String quoted(String exact) {
        var text = CredentialForm.withoutValues(exact);
        if (text.length() <= QUOTED_CHARS) return '"' + text + '"';
        int end = Character.isHighSurrogate(text.charAt(QUOTED_CHARS - 1)) ? QUOTED_CHARS - 1 : QUOTED_CHARS;
        return '"' + text.substring(0, end) + "…\"";
    }

    /**
     * Refuses a result that cites, or says it consulted, a source its practice does not declare: such a result rests
     * on evidence the practice never asked for. The session's opening and its read tools hold only declared sources,
     * but {@code bash} can read every captured file (ADR 0086 § Update 2026-11-14). Every session reads the sources
     * of {@link ReviewOutputService#READ_THROUGH_GIT} in its checkout. Capture-only Applies when sources do not grant runtime
     * reads. The server creates a proven Does not apply result separately, without a runtime candidate.
     */
    private void requireDeclaredSources(PracticeReads reads, Candidate candidate) {
        var declared = new HashSet<SourceKind>(ReviewOutputService.READ_THROUGH_GIT);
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
}
