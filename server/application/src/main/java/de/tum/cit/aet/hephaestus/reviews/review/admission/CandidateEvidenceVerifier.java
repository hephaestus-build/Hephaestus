package de.tum.cit.aet.hephaestus.reviews.review.admission;

import de.tum.cit.aet.hephaestus.practices.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeLevel;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.Candidate;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.CandidateLimits;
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
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
    private static final Map<String, String> CODE_MARKS = Map.of("*", "\uE000", "_", "\uE001", "[", "\uE002");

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
        }

        /** A result that no citation fails: the capture left out part of a source that it speaks for. */
        Unverified(String reason, SourceGap gap) {
            super(reason, null, false, false);
            this.refusal = CandidateRefusal.SOURCE_UNAVAILABLE;
            this.failure = null;
            this.gap = gap;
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
     * The candidate with its verified citations. An example on the lines of a problem would praise what the problem
     * reports, so it is left out: the problem has its own proof and stays.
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
        for (int i = 0; i < located.size(); i++) {
            EvidenceCitation citation = located.get(i);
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
                        CandidateRefusal.MALFORMED_CANDIDATE,
                        "This source cannot support the assigned review",
                        citation);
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
                        "The quote is absent or ambiguous in the captured text",
                        citation);
            }
            // The marker stands where words were left out. It shows nothing about them, so no claim can rest on it.
            if (captured.leftWordsOut(source) && touchesLeftOutWords(text, start, start + quote.length())) {
                throw new Unverified(
                        CandidateRefusal.QUOTE_UNVERIFIED,
                        "The quote includes a message that Hephaestus may not read",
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
            verified.put(citation, annotated);
            locations.put(citation, new QuoteLocation(proof.stagedPath(), side, commit, firstLine, lastLine));
            checks.add(new CitationToCheck(i, source.value(), path, side, commit, firstLine, lastLine, quote));
        }
        if (candidate instanceof NotMetCandidate notMet && exampleOverlapsProblem(notMet, locations))
            return verifyCandidate(files, assignment, scope, notMet.withoutExample(), captured);
        var search = candidate.search();
        if (search != null) requireConsulted(search.consulted(), captured);
        var inapplicability = candidate.inapplicability();
        if (inapplicability != null) {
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
        List<BasisToCheck> bases = new ArrayList<>();
        int citationOffset = candidate.citations().size();
        for (int i = 0; i < candidate.problems().size(); i++) {
            var problem = candidate.problems().get(i);

            if (scope == ReviewKind.SCAN && !(problem.basis() instanceof StateBasis))
                throw new Unverified(CandidateRefusal.BASIS_STATE_UNSUPPORTED, "A scan requires a state basis", null);
            switch (problem.basis()) {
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
                }
                case DutyBasis duty -> {
                    if (!dutyQuoteVerified(
                            duty.criterionQuote(), assignment.practice().definition())) {
                        throw new Unverified(
                                CandidateRefusal.DUTY_QUOTE_UNVERIFIED,
                                "problems." + i
                                        + ".basis.criterionQuote is absent from the pinned criteria and questions",
                                null);
                    }
                }
                case IntroducedBasis introduced -> {
                    requireChangeVerifier(verifier);
                    bases.add(new BasisToCheck(i, "introduced", citationOffset + introduced.head(), null));
                }
                case WorsenedBasis worsened -> {
                    requireChangeVerifier(verifier);
                    bases.add(new BasisToCheck(
                            i, "worsened", citationOffset + worsened.head(), citationOffset + worsened.base()));
                }
            }
            citationOffset += problem.citations().size();
        }
        if (verifier != null) {
            var version = assignment.version();
            var verdict = verifier.verify(new CitationCheck(
                    files.workspaceId(),
                    assignment.item(),
                    version,
                    version.baseVersion() == null ? null : new ItemVersion(version.baseVersion(), null),
                    files.verificationDirectory(),
                    checks,
                    bases));
            if (!verdict.refusals().isEmpty()) {
                var refusal = verdict.refusals().getFirst();
                EvidenceCitation failure =
                        refusal.index() >= 0 && refusal.index() < located.size() ? located.get(refusal.index()) : null;
                throw new Unverified(refusal.reason(), refusal.message(), failure);
            }
            verdict.anchors().forEach((index, anchor) -> {
                var citation = located.get(index);
                verified.put(
                        citation, Objects.requireNonNull(verified.get(citation)).withAnchor(anchor));
            });
        }
        return candidate.withCitations(citation -> Objects.requireNonNull(verified.get(citation)));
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
