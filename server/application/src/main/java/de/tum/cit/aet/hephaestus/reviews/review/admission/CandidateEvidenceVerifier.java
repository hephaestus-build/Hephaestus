package de.tum.cit.aet.hephaestus.reviews.review.admission;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.reviews.review.admission.ReviewOutputService.Refused;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.Candidate;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.CandidateLimits;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.CandidateProblem;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.NotMetCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.BasisToCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationToCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerifier;
import de.tum.cit.aet.hephaestus.reviews.spi.DutyBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.IntroducedBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.StateBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.WorsenedBasis;
import de.tum.cit.aet.hephaestus.work.evidence.CitationRequirement;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContract;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.io.Serial;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
public class CandidateEvidenceVerifier {
    private static final Pattern WORD = Pattern.compile("\\P{IsWhite_Space}+");
    private static final Pattern SPACES = Pattern.compile("\\p{IsWhite_Space}+");
    private static final Pattern WORD_CHARACTER = Pattern.compile("[\\p{L}\\p{N}]");
    private static final Pattern CODE_SPAN = Pattern.compile("(?<!`)(`+)([^`]+)\\1(?!`)");
    private static final Pattern LINK = Pattern.compile("!?\\[([^\\[\\]]+)]\\([^() ]+(?: \"[^\"]*\")?\\)");

    /**
     * Paired markers at the edges of words. A marker inside {@code snake_case} or in a glob such as {@code src/*.ts} is
     * part of the text.
     */
    private static final Pattern EMPHASIS = Pattern.compile("(?<![\\p{L}\\p{N}*_/\\\\])"
            + "(?:(\\*{1,3})(?![ ./])([^*]*[^* /])\\1|(_{1,3})(?![ ./])([^_]*[^_ /])\\3)"
            + "(?![\\p{L}\\p{N}*_/])");

    /** The marks of a code span are its text, so these stand in for them while the marks around it are dropped. */
    private static final Map<String, String> CODE_MARKS =
            Map.of("*", "\uE000", "_", "\uE001", "[", "\uE002", ".", "\uE003", "/", "\uE004");

    private final ClasspathSourceCatalogRegistry catalogs;
    private final Map<ItemKind, CitationVerifier> verifiers;

    public CandidateEvidenceVerifier(ClasspathSourceCatalogRegistry catalogs, List<CitationVerifier> verifiers) {
        this.catalogs = catalogs;
        var byKind = new HashMap<ItemKind, CitationVerifier>();
        for (var verifier : verifiers) {
            for (var kind : verifier.kinds()) {
                if (byKind.putIfAbsent(kind, verifier) != null)
                    throw new IllegalStateException("Multiple citation verifiers handle " + kind.value());
            }
        }
        this.verifiers = Map.copyOf(byKind);
    }

    static final class Unverified extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        private final CandidateRefusal refusal;
        private final transient @Nullable EvidenceCitation failure;
        private final transient @Nullable SourceGap gap;
        private final transient List<Refused> refusals;

        Unverified(CandidateRefusal refusal, String reason, @Nullable EvidenceCitation failure) {
            this(refusal, reason, failure, null);
        }

        Unverified(
                CandidateRefusal refusal,
                String reason,
                @Nullable EvidenceCitation failure,
                @Nullable Throwable cause) {
            super(reason, cause, false, false);
            this.refusal = refusal;
            this.failure = failure;
            this.gap = null;
            this.refusals = List.of(new Refused(refusal, reason));
        }

        /** Every refusal of one result. The first one decides, and one message names all that fail for a reason. */
        private Unverified(Unverified first, List<Refused> refusals) {
            super(refusals.getFirst().message(), first.getCause(), false, false);
            this.refusal = first.refusal;
            this.failure = first.failure;
            this.gap = first.gap;
            this.refusals = refusals;
        }

        static Unverified all(List<Unverified> found) {
            var messages = new LinkedHashMap<CandidateRefusal, Set<String>>();
            for (var one : found) {
                for (var refused : one.refusals)
                    messages.computeIfAbsent(refused.reason(), reason -> new LinkedHashSet<>())
                            .add(refused.message());
            }
            return new Unverified(
                    found.getFirst(),
                    messages.entrySet().stream()
                            .map(named -> new Refused(named.getKey(), String.join("; ", named.getValue())))
                            .toList());
        }

        /** A result that no citation fails: the capture left out part of a source that it speaks for. */
        Unverified(String reason, SourceGap gap) {
            super(reason, null, false, false);
            this.refusal = CandidateRefusal.SOURCE_UNAVAILABLE;
            this.failure = null;
            this.gap = gap;
            this.refusals = List.of(new Refused(refusal, reason));
        }

        CandidateRefusal refusal() {
            return refusal;
        }

        @Nullable
        EvidenceCitation failure() {
            return failure;
        }

        @Nullable
        SourceGap gap() {
            return gap;
        }

        List<Refused> refusals() {
            return refusals;
        }
    }

    /** Whether the characters from {@code start} to before {@code end} include any of a left-out message's marker. */
    private static boolean touchesLeftOutWords(String text, int start, int end) {
        for (int marker = text.indexOf(LeftOutWords.MARKER);
                marker >= 0;
                marker = text.indexOf(LeftOutWords.MARKER, marker + 1)) {
            if (marker < end && marker + LeftOutWords.MARKER.length() > start) return true;
        }
        return false;
    }

    /**
     * The candidate with each citation as it stands in the captured text. A candidate that does not hold is refused for
     * everything that this check finds wrong, so that one correction can fix it all. The first refusal is the one that
     * staging records: a citation's before a warrant's, a basis's and then the domain's.
     *
     * <p>An example on the lines of a problem would praise what the problem reports, so it is left out: the problem has
     * its own proof and stays.
     */
    Candidate verifyCandidate(
            ReviewEvidence files,
            ReviewAssignmentSnapshot assignment,
            ReviewKind scope,
            Candidate candidate,
            CapturedEvidence captured) {
        var verifier = verifiers.get(assignment.item().kind());
        List<EvidenceCitation> located = candidate.allCitations();
        Map<EvidenceCitation, EvidenceCitation> verified = new HashMap<>();
        Map<EvidenceCitation, QuoteLocation> locations = new HashMap<>();
        List<CitationToCheck> checks = new ArrayList<>();
        List<Unverified> refused = new ArrayList<>();
        for (int i = 0; i < located.size(); i++) {
            var citation = located.get(i);
            try {
                var found = locate(files, assignment, verifier, i, citation, captured);
                verified.put(citation, found.citation());
                locations.put(citation, found.location());
                checks.add(found.check());
            } catch (Unverified wrong) {
                refused.add(wrong);
            }
        }
        if (refused.isEmpty()
                && candidate instanceof NotMetCandidate notMet
                && exampleOverlapsProblem(notMet, locations))
            return verifyCandidate(files, assignment, scope, notMet.withoutExample(), captured);
        collect(refused, () -> requireWarrants(assignment, candidate, captured));
        List<BasisToCheck> bases = new ArrayList<>();
        int citationOffset = candidate.citations().size();
        for (int i = 0; i < candidate.problems().size(); i++) {
            var problem = candidate.problems().get(i);
            int index = i;
            int offset = citationOffset;
            collect(refused, () -> {
                var basis = basis(assignment, scope, verifier, problem, index, offset);
                // The domain reads a basis through its citations, so it cannot check one whose citation is refused.
                if (basis != null
                        && verified.containsKey(located.get(basis.headCitation()))
                        && (basis.baseCitation() == null || verified.containsKey(located.get(basis.baseCitation()))))
                    bases.add(basis);
            });
            citationOffset += problem.citations().size();
        }
        if (verifier != null && (refused.isEmpty() || !checks.isEmpty())) {
            var version = assignment.version();
            var verdict = verifier.verify(new CitationCheck(
                    files.workspaceId(),
                    assignment.item(),
                    version,
                    version.baseVersion() == null ? null : new ItemVersion(version.baseVersion(), null),
                    files.verificationDirectory(),
                    checks,
                    bases));
            for (var refusal : verdict.refusals()) {
                EvidenceCitation failure =
                        refusal.index() >= 0 && refusal.index() < located.size() ? located.get(refusal.index()) : null;
                refused.add(new Unverified(refusal.reason(), refusal.message(), failure));
            }
            verdict.anchors().forEach((index, anchor) -> {
                var citation = located.get(index);
                verified.put(
                        citation, Objects.requireNonNull(verified.get(citation)).withAnchor(anchor));
            });
        }
        if (!refused.isEmpty()) throw Unverified.all(refused);
        return candidate.withCitations(citation -> Objects.requireNonNull(verified.get(citation)));
    }

    private static void collect(List<Unverified> refused, Runnable check) {
        try {
            check.run();
        } catch (Unverified wrong) {
            refused.add(wrong);
        }
    }

    private record Located(EvidenceCitation citation, QuoteLocation location, CitationToCheck check) {}

    /** Finds the one place of a citation's quote in the captured text that the citation names. */
    private Located locate(
            ReviewEvidence files,
            ReviewAssignmentSnapshot assignment,
            @Nullable CitationVerifier verifier,
            int index,
            EvidenceCitation citation,
            CapturedEvidence captured) {
        SourceKind source = citation.sourceKind();
        SourceContract contract = catalogs.current()
                .source(source)
                .orElseThrow(() -> new Unverified(
                        CandidateRefusal.MALFORMED_CANDIDATE,
                        "The cited source is not in the source catalog",
                        citation));
        if (!contract.appliesTo(assignment.item().kind().value())
                || !catalogs.isSourceUsePermitted(source, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW)) {
            throw new Unverified(
                    CandidateRefusal.MALFORMED_CANDIDATE, "This source cannot support the assigned review", citation);
        }
        capability(contract.citation().side(), citation.side() != null, "side");
        capability(contract.citation().commit(), citation.commit() != null, "commit");
        if (verifier == null && (citation.side() != null || citation.commit() != null)) {
            throw new Unverified(
                    CandidateRefusal.BASIS_REVISION_UNSUPPORTED,
                    "No item verifier supports this citation reference",
                    citation);
        }
        String sourcePath = citation.sourcePath();
        try {
            captured.requireFile(source, sourcePath);
        } catch (JobDeliveryException unavailable) {
            throw new Unverified(
                    CandidateRefusal.SOURCE_UNAVAILABLE,
                    "The cited source was not captured at this path",
                    citation,
                    unavailable);
        }
        String path = citation.path();
        CitationSide side = citation.side() != null ? citation.side() : CitationSide.NEW;
        String commit = citation.commit();
        var proof = captured.resolve(source, path, side, commit);
        String quote = citation.quote();
        var text = files.readText(proof.stagedPath(), proof.sha256())
                .orElseThrow(() -> new Unverified(
                        CandidateRefusal.SOURCE_UNAVAILABLE, "Captured source text is unavailable", citation));
        int start = atCoordinates(text, quote, citation.startLine(), citation.endLine());
        if (start < 0) {
            start = quote.isEmpty() ? -1 : text.indexOf(quote);
            if (start >= 0 && text.indexOf(quote, start + 1) >= 0) start = -1;
        }
        if (start < 0) {
            throw new Unverified(
                    CandidateRefusal.QUOTE_UNVERIFIED,
                    "The quote is absent or ambiguous in the captured text at " + path + ":" + citation.startLine()
                            + "-" + citation.endLine(),
                    citation);
        }
        // The marker stands where words were left out. It shows nothing about them, so no claim can rest on it.
        if (captured.leftWordsOut(source) && touchesLeftOutWords(text, start, start + quote.length())) {
            throw new Unverified(
                    CandidateRefusal.QUOTE_UNVERIFIED,
                    "The quote at " + path + ":" + citation.startLine() + "-" + citation.endLine()
                            + " includes a message that Hephaestus may not read",
                    citation);
        }
        int firstLine = 1;
        for (int offset = 0; offset < start; offset++) if (text.charAt(offset) == '\n') firstLine++;
        int lastLine = firstLine;
        for (int offset = 0; offset < quote.length() - 1; offset++) if (quote.charAt(offset) == '\n') lastLine++;
        var annotated = new EvidenceCitation(
                source,
                captured.witness(sourcePath, proof),
                path,
                citation.side(),
                commit,
                firstLine,
                lastLine,
                quote,
                new CitationProof(
                        CitationVerificationStatus.VERIFIED, proof.sha256(), CanonicalDigest.sha256Hex(quote)),
                null);
        return new Located(
                annotated,
                new QuoteLocation(proof.stagedPath(), side, commit, firstLine, lastLine),
                new CitationToCheck(index, source.value(), path, side, commit, firstLine, lastLine, quote));
    }

    private static boolean exampleOverlapsProblem(
            NotMetCandidate candidate, Map<EvidenceCitation, QuoteLocation> locations) {
        var example = candidate.example();
        if (example == null) return false;
        var location = Objects.requireNonNull(locations.get(example.citation()));
        return candidate.problems().stream()
                .flatMap(problem -> problem.citations().stream())
                .anyMatch(citation -> location.overlaps(Objects.requireNonNull(locations.get(citation))));
    }

    private static void requireWarrants(
            ReviewAssignmentSnapshot assignment, Candidate candidate, CapturedEvidence captured) {
        var search = candidate.search();
        if (search != null) requireConsulted(search.consulted(), captured);
        var inapplicability = candidate.inapplicability();
        if (inapplicability == null) return;
        requireConsulted(inapplicability.consulted(), captured);
        // A practice that asks questions decides Does not apply from an answer that quotes its criteria.
        var definition = assignment.practice().definition();
        if (definition.questions() != null
                && !prerequisiteQuoted(inapplicability.prerequisite(), definition.criteria()))
            throw new Unverified(
                    CandidateRefusal.DUTY_QUOTE_UNVERIFIED,
                    "The prerequisite is no quote of whole words from the pinned criteria",
                    null);
    }

    /** What the domain must check of a problem's basis, or null if the basis holds without it. */
    private static @Nullable BasisToCheck basis(
            ReviewAssignmentSnapshot assignment,
            ReviewKind scope,
            @Nullable CitationVerifier verifier,
            CandidateProblem problem,
            int index,
            int citationOffset) {
        if (scope == ReviewKind.SCAN && !(problem.basis() instanceof StateBasis))
            throw new Unverified(CandidateRefusal.BASIS_STATE_UNSUPPORTED, "A scan requires a state basis", null);
        return switch (problem.basis()) {
            case StateBasis state -> {
                if (scope != ReviewKind.SCAN)
                    throw new Unverified(
                            CandidateRefusal.BASIS_STATE_UNSUPPORTED,
                            "State claims are supported only in a scan",
                            null);
                // The repository's state shows in any file of the tree that it read, a file's in the file.
                String itemPath = assignment.item().path();
                if (assignment.practice().level() == PracticeLevel.ITEM) {
                    if (problem.citations().isEmpty())
                        throw new Unverified(
                                CandidateRefusal.BASIS_WITNESS_MISSING,
                                "A state claim needs a witness from the repository",
                                null);
                } else if (itemPath == null
                        || problem.citations().stream().noneMatch(citation -> itemPath.equals(citation.path()))) {
                    throw new Unverified(
                            CandidateRefusal.BASIS_WITNESS_MISSING,
                            "A state claim needs a witness from its assigned file",
                            null);
                }
                yield null;
            }
            case DutyBasis duty -> {
                if (!dutyQuoteVerified(
                        duty.criterionQuote(), assignment.practice().definition())) {
                    throw new Unverified(
                            CandidateRefusal.DUTY_QUOTE_UNVERIFIED,
                            "problems." + index
                                    + ".basis.criterionQuote is absent from the pinned criteria and questions",
                            null);
                }
                yield null;
            }
            case IntroducedBasis introduced -> {
                requireChangeVerifier(verifier);
                yield new BasisToCheck(index, "introduced", citationOffset + introduced.head(), null);
            }
            case WorsenedBasis worsened -> {
                requireChangeVerifier(verifier);
                yield new BasisToCheck(
                        index, "worsened", citationOffset + worsened.head(), citationOffset + worsened.base());
            }
        };
    }

    private static int atCoordinates(String text, String quote, int firstLine, int lastLine) {
        if (quote.isEmpty()) return -1;
        int first = 0;
        for (int line = 1; line < firstLine; line++) {
            int newline = text.indexOf('\n', first);
            if (newline < 0) return -1;
            first = newline + 1;
        }
        int end = first;
        for (int line = firstLine; line <= lastLine; line++) {
            int newline = text.indexOf('\n', end);
            if (newline < 0) {
                end = text.length();
                break;
            }
            end = newline + 1;
        }
        int found = text.indexOf(quote, first);
        return found >= 0 && found + quote.length() <= end ? found : -1;
    }

    private record QuoteLocation(
            String stagedPath, CitationSide side, @Nullable String commit, int startLine, int endLine) {
        boolean overlaps(QuoteLocation other) {
            return stagedPath.equals(other.stagedPath)
                    && side == other.side
                    && Objects.equals(commit, other.commit)
                    && startLine <= other.endLine
                    && other.startLine <= endLine;
        }
    }

    /**
     * The pinned criteria hold a duty quote, or it is the whole text of one of the pinned questions: a guarded review
     * names the question that was not answered yes as the duty. Inline Markdown and line breaks can differ. The runtime
     * applies the same rule before it keeps a result ({@code dutyQuoted} in {@code pi-question-review.ts}), and
     * {@code duty-quote-cases.json} holds on both sides.
     */
    static boolean dutyQuoteVerified(String quote, PracticeDefinition definition) {
        if (readsAs(
                definition.criteria(),
                quote,
                (text, words) -> WORD.matcher(words).find() && text.contains(words))) return true;
        var questions = definition.questions();
        return questions != null
                && questions.stream().anyMatch(question -> readsAs(question.text(), quote, String::equals));
    }

    /**
     * Whether a practice's text and a quote of it, both as they read on one line, agree. Either can have the marks of
     * inline Markdown or lack them. Only the practice's text can lose a link target: one that the quote adds is not the
     * practice's.
     */
    private static boolean readsAs(String text, String quote, BiPredicate<String, String> agree) {
        String line = onOneLine(text);
        String quoted = onOneLine(quote);
        var quotes = List.of(quoted, withoutMarks(quoted, true));
        return Stream.of(line, withoutMarks(line, true), withoutMarks(line, false))
                .anyMatch(written -> quotes.stream().anyMatch(words -> agree.test(written, words)));
    }

    private static String onOneLine(String text) {
        return SPACES.matcher(text).replaceAll(" ").replaceAll("^ | $", "");
    }

    /** The text without the marks of inline emphasis and code, and without link targets unless it keeps links. */
    private static String withoutMarks(String line, boolean links) {
        String text = CODE_SPAN.matcher(line).replaceAll(span -> {
            String code = span.group(2);
            for (var mark : CODE_MARKS.entrySet()) code = code.replace(mark.getKey(), mark.getValue());
            return Matcher.quoteReplacement(code);
        });
        if (!links) text = LINK.matcher(text).replaceAll("$1");
        // The second pass drops the marks that the first one uncovers, as in *a **b***.
        for (int pass = 0; pass < 2; pass++) text = EMPHASIS.matcher(text).replaceAll("$2$4");
        for (var mark : CODE_MARKS.entrySet()) text = text.replace(mark.getValue(), mark.getKey());
        return text;
    }

    private static void requireChangeVerifier(@Nullable CitationVerifier verifier) {
        if (verifier == null)
            throw new Unverified(
                    CandidateRefusal.BASIS_REVISION_UNSUPPORTED,
                    "No item verifier supports change-basis references",
                    null);
    }

    private static void capability(CitationRequirement requirement, boolean present, String field) {
        if ((requirement == CitationRequirement.REQUIRED && !present)
                || (requirement == CitationRequirement.FORBIDDEN && present)) {
            throw new Unverified(
                    CandidateRefusal.MALFORMED_CANDIDATE,
                    "The source catalog does not permit this " + field + " shape",
                    null);
        }
    }

    /**
     * A prerequisite holds as a quote of the criteria when the criteria hold its whole words in their order, and it has
     * at least {@link CandidateLimits#PREREQUISITE_WORDS} words: a single word such as "the" names no subject. Inline
     * Markdown and line breaks can differ. The runtime applies the same rule before it derives Does not apply
     * ({@code prerequisiteQuoted} in {@code pi-question-review.ts}). Both read a space as Unicode White_Space and a word
     * character as a letter or a number, so that {@code prerequisite-quote-cases.json} holds on both sides.
     */
    static boolean prerequisiteQuoted(String quote, String criteria) {
        return readsAs(criteria, quote, CandidateEvidenceVerifier::holdsWholeWords);
    }

    private static boolean holdsWholeWords(String text, String quote) {
        if (WORD.matcher(quote).results().count() < CandidateLimits.PREREQUISITE_WORDS) return false;
        for (int at = text.indexOf(quote); at >= 0; at = text.indexOf(quote, at + 1)) {
            if (!wordCharacter(text, at - 1) && !wordCharacter(text, at + quote.length())) return true;
        }
        return false;
    }

    private static boolean wordCharacter(String text, int index) {
        return index >= 0
                && index < text.length()
                && WORD_CHARACTER.matcher(String.valueOf(text.charAt(index))).matches();
    }

    private static void requireConsulted(List<SourceKind> consulted, CapturedEvidence captured) {
        for (var source : consulted) {
            if (!captured.availableSources().contains(source))
                throw new Unverified(
                        CandidateRefusal.SOURCE_UNAVAILABLE, "A warrant names a source that was not captured", null);
        }
    }
}
