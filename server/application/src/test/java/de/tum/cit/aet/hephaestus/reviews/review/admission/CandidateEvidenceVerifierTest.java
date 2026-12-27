package de.tum.cit.aet.hephaestus.reviews.review.admission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeQuestion;
import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.Candidate;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.CandidateParser;
import de.tum.cit.aet.hephaestus.reviews.spi.BasisToCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationToCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerdict;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerifier;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedSource;
import de.tum.cit.aet.hephaestus.work.evidence.CitationCapabilities;
import de.tum.cit.aet.hephaestus.work.evidence.CitationRequirement;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.ElementAnchor;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCapture;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureFacts;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCatalog;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContract;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContractVersion;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.evidence.capture.FolderSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class CandidateEvidenceVerifierTest extends BaseUnitTest {
    private static final JsonMapper MAPPER = new JsonMapper();
    private static final SourceKind SOURCE = new SourceKind("docs.document.core");
    private static final ItemKind KIND = new ItemKind("docs.document");
    private static final String TEXT = "Before\nExact quote\nAfter\n";
    private static final String STATE =
            "{\"type\":\"state\",\"explanation\":\"The current file contains these words\"}";
    private final ReviewEvidence files = mock(ReviewEvidence.class);
    private final ClasspathSourceCatalogRegistry catalogs = mock(ClasspathSourceCatalogRegistry.class);
    private final CitationVerifier domain = mock(CitationVerifier.class);

    private CandidateEvidenceVerifier verifier() {
        lenient().when(files.workspaceId()).thenReturn(1L);
        var policy = mock(SourceContract.class);
        var catalog = mock(SourceCatalog.class);
        when(catalogs.current()).thenReturn(catalog);
        when(catalog.source(SOURCE)).thenReturn(Optional.of(policy));
        when(policy.appliesTo(KIND.value())).thenReturn(true);
        when(policy.citation())
                .thenReturn(new CitationCapabilities(CitationRequirement.FORBIDDEN, CitationRequirement.FORBIDDEN));
        when(catalogs.isSourceUsePermitted(SOURCE, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .thenReturn(true);
        when(domain.kinds()).thenReturn(Set.of(KIND));
        lenient().when(domain.verify(any())).thenReturn(CitationVerdict.refused(List.of()));
        return new CandidateEvidenceVerifier(catalogs, List.of(domain));
    }

    private CandidateEvidenceVerifier verifier(String text) {
        var verifier = verifier();
        when(files.readText(eq("context/body.txt"), any())).thenReturn(Optional.of(text));
        return verifier;
    }

    private ReviewAssignmentSnapshot assignment() {
        return assignment(KIND);
    }

    private ReviewAssignmentSnapshot assignment(ItemKind kind) {
        var item = new ItemRef(1, 2, kind, 20L, null, null);
        var practice = RuntimeReviewTestData.assignment(null, null).practice();
        return new ReviewAssignmentSnapshot(
                new ReviewAssignmentId(UUID.randomUUID(), 31, 2),
                item,
                new ItemVersion("docs:one", null),
                null,
                "one",
                practice);
    }

    /** An assignment of one file of a scanned item, at {@code path}. */
    private ReviewAssignmentSnapshot fileAssignment(String path) {
        var item = new ItemRef(1, 2, KIND, null, 3L, path);
        var practice = RuntimeReviewTestData.atLevel(RuntimeReviewTestData.assignment(null, null), PracticeLevel.MEMBER)
                .practice();
        return new ReviewAssignmentSnapshot(
                new ReviewAssignmentId(UUID.randomUUID(), 31, 2),
                item,
                new ItemVersion("docs:one", null),
                null,
                "one",
                practice);
    }

    private CapturedEvidence captured(boolean registered) {
        return captured(TEXT, registered);
    }

    /** One readable document, captured with whatever else the attempt listed. */
    private CapturedEvidence captured(String text, boolean registered, SourceCapture... also) {
        return captured(text, registered, List.of(), also);
    }

    /** The same document, partial in the ways that {@code limitations} name. */
    private CapturedEvidence captured(
            String text, boolean registered, List<String> limitations, SourceCapture... also) {
        String digest = ProvenanceDigest.sha256Hex(text.getBytes(StandardCharsets.UTF_8));
        var file = new CapturedSource(
                "context/body.txt", "text/plain", digest, text.getBytes(StandardCharsets.UTF_8).length);
        var now = Instant.now();
        var state = new SourceCaptureState.Available(
                SourceContentState.NON_EMPTY,
                limitations.isEmpty() ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL,
                new SourceCaptureFacts(now, null, null, "docs:one"),
                limitations);
        return CapturedEvidence.of(new JobFolderIndex(
                new SourceContractVersion("3.2.0"),
                "a".repeat(64),
                KIND.value(),
                now,
                Stream.concat(
                                Stream.of(new SourceCapture(
                                        SOURCE, state, EvidenceSnapshotFixtures.citation(SOURCE), List.of(file))),
                                Stream.of(also))
                        .toList(),
                List.of(),
                List.of(new FolderSource(SOURCE, file)),
                registered
                        ? List.of(new CitableText(
                                SOURCE.value(), "document/body", CitationSide.NEW, null, "context/body.txt", digest))
                        : List.of()));
    }

    private Candidate candidate() {
        return CandidateParser.parse(MAPPER.readTree("""
            {"outcome":"MET","summary":"The practice is met","explanation":"The captured body supports the criterion",
             "citations":[{"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body",
             "startLine":999,"endLine":999,"quote":"Exact quote"}],
             "evidence":{},"coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """));
    }

    private static final SourceKind DIFF = new SourceKind("scm.pull-request.diff");
    private static final String README = "# Retry\nBoth inputs must be positive whole numbers.\n";
    private static final String SMOKE = "final class RetryPolicySmokeTest {}\n";
    private static final String CHANGE = "{\"diff\":\"+Both inputs must be positive whole numbers.\"}";
    private static final String RANGE = "+Both inputs must be positive whole numbers.";
    private static final String README_TEXT = "context/citable/new/README.md";
    private static final String SMOKE_TEXT = "context/citable/new/src/test/RetryPolicySmokeTest.java";
    private static final String CHANGE_RECORD = "context/change.json";
    private static final String RANGE_TEXT = "context/citable-records/scm.pull-request.diff/1111.txt";

    private static String digest(String text) {
        return ProvenanceDigest.sha256Hex(text.getBytes(StandardCharsets.UTF_8));
    }

    private CandidateEvidenceVerifier diffVerifier() {
        lenient().when(files.workspaceId()).thenReturn(1L);
        var policy = mock(SourceContract.class);
        var catalog = mock(SourceCatalog.class);
        when(catalogs.current()).thenReturn(catalog);
        when(catalog.source(DIFF)).thenReturn(Optional.of(policy));
        when(policy.appliesTo(KIND.value())).thenReturn(true);
        when(policy.citation())
                .thenReturn(new CitationCapabilities(CitationRequirement.OPTIONAL, CitationRequirement.OPTIONAL));
        when(catalogs.isSourceUsePermitted(DIFF, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .thenReturn(true);
        when(domain.kinds()).thenReturn(Set.of(KIND));
        lenient().when(domain.verify(any())).thenReturn(CitationVerdict.refused(List.of()));
        when(files.readText(README_TEXT, digest(README))).thenReturn(Optional.of(README));
        when(files.readText(SMOKE_TEXT, digest(SMOKE))).thenReturn(Optional.of(SMOKE));
        when(files.readText(RANGE_TEXT, digest(RANGE))).thenReturn(Optional.of(RANGE));
        return new CandidateEvidenceVerifier(catalogs, List.of(domain));
    }

    /** A change capture as the server stages it: the change record and several diff texts of one kind. */
    private CapturedEvidence changeCapture(boolean smokeFirst, String readmeDigest, CitableText... extra) {
        return changeCapture(smokeFirst, readmeDigest, List.of(), extra);
    }

    private CapturedEvidence changeCapture(
            boolean smokeFirst, String readmeDigest, List<CapturedSource> extraFiles, CitableText... extra) {
        var now = Instant.now();
        var state = new SourceCaptureState.Available(
                SourceContentState.NON_EMPTY,
                SourceCompleteness.COMPLETE,
                new SourceCaptureFacts(now, null, null, "docs:one"),
                List.of());
        var smoke = new CapturedSource(SMOKE_TEXT, "text/plain", digest(SMOKE), SMOKE.length());
        var readme = new CapturedSource(README_TEXT, "text/plain", readmeDigest, README.length());
        var change = new CapturedSource(CHANGE_RECORD, "application/json", digest(CHANGE), CHANGE.length());
        var range = new CapturedSource(RANGE_TEXT, "text/plain", digest(RANGE), RANGE.length());
        var witness = new CapturedSource("context/diff-witness.json", "application/json", digest("{}"), 2);
        var captured = new ArrayList<>(extraFiles);
        captured.addAll(
                smokeFirst
                        ? List.of(smoke, readme, change, range, witness)
                        : List.of(witness, range, change, readme, smoke));
        var texts = new ArrayList<>(List.of(
                new CitableText(
                        DIFF.value(),
                        "src/test/RetryPolicySmokeTest.java",
                        CitationSide.NEW,
                        null,
                        SMOKE_TEXT,
                        digest(SMOKE)),
                new CitableText(DIFF.value(), "README.md", CitationSide.NEW, null, README_TEXT, readmeDigest),
                new CitableText(DIFF.value(), CHANGE_RECORD, CitationSide.NEW, null, CHANGE_RECORD, digest(CHANGE)),
                new CitableText(
                        DIFF.value(), CHANGE_RECORD + "#/diff", CitationSide.NEW, null, RANGE_TEXT, digest(RANGE))));
        texts.addAll(List.of(extra));
        return CapturedEvidence.of(new JobFolderIndex(
                new SourceContractVersion("3.2.0"),
                "a".repeat(64),
                KIND.value(),
                now,
                List.of(new SourceCapture(DIFF, state, EvidenceSnapshotFixtures.citation(DIFF), captured)),
                List.of(),
                captured.stream().map(file -> new FolderSource(DIFF, file)).toList(),
                List.copyOf(texts)));
    }

    private Candidate diffCandidate(String sourcePath, String path, String side, String quote) {
        return diffCandidate(sourcePath, path, side, quote, "");
    }

    private Candidate diffCandidate(String sourcePath, String path, String side, String quote, String commit) {
        return CandidateParser.parse(MAPPER.readTree("""
            {"outcome":"MET","summary":"The practice is met","explanation":"The captured change supports the criterion",
             "citations":[{"sourceKind":"scm.pull-request.diff","sourcePath":"%s","path":"%s","side":"%s",%s
             "startLine":2,"endLine":2,"quote":"%s"}],
             "evidence":{},"coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """.formatted(
                        sourcePath, path, side, commit.isEmpty() ? "" : "\"commit\":\"" + commit + "\",", quote)));
    }

    private EvidenceCitation verifiedDiff(Candidate candidate, CapturedEvidence captured) {
        return diffVerifier()
                .verifyCandidate(files, assignment(), ReviewKind.ITEM, candidate, captured)
                .citations()
                .getFirst();
    }

    private CandidateRefusal diffRefusal(Candidate candidate, CapturedEvidence captured) {
        var verifier = diffVerifier();
        try {
            verifier.verifyCandidate(files, assignment(), ReviewKind.ITEM, candidate, captured);
        } catch (CandidateEvidenceVerifier.Unverified failure) {
            return failure.refusal();
        }
        throw new AssertionError("The citation was verified");
    }

    @Test
    void shouldStoreTheVerifiedTextWhenADiffCitationNamesAnotherTextOfItsKind() {
        for (boolean smokeFirst : new boolean[] {true, false}) {
            var stored = verifiedDiff(
                    diffCandidate(SMOKE_TEXT, "README.md", "NEW", "Both inputs must be positive whole numbers."),
                    changeCapture(smokeFirst, digest(README)));

            assertThat(stored.sourcePath()).isEqualTo(README_TEXT);
            assertThat(stored.path()).isEqualTo("README.md");
            assertThat(Objects.requireNonNull(stored.verification()).itemSha256())
                    .isEqualTo(digest(README));
        }
        verify(files, atLeastOnce()).readText(README_TEXT, digest(README));
        verify(files, never()).readText(eq(SMOKE_TEXT), any());
    }

    @Test
    void shouldStoreTheVerifiedTextWhenADiffCitationNamesTheChangeRecord() {
        var stored = verifiedDiff(
                diffCandidate(CHANGE_RECORD, "README.md", "NEW", "Both inputs must be positive whole numbers."),
                changeCapture(true, digest(README)));

        assertThat(stored.sourcePath()).isEqualTo(README_TEXT);
        assertThat(Objects.requireNonNull(stored.verification()).itemSha256()).isEqualTo(digest(README));
    }

    @Test
    void shouldKeepTheChangeRecordForACitationOfItsOwnRangeAndAWitnessThatHoldsNoText() {
        String rangeQuote = "+Both inputs must be positive whole numbers.";
        assertThat(verifiedDiff(
                                diffCandidate(SMOKE_TEXT, CHANGE_RECORD + "#/diff", "NEW", rangeQuote),
                                changeCapture(true, digest(README)))
                        .sourcePath())
                .isEqualTo(CHANGE_RECORD);
        assertThat(verifiedDiff(
                                diffCandidate(CHANGE_RECORD, CHANGE_RECORD + "#/diff", "NEW", rangeQuote),
                                changeCapture(false, digest(README)))
                        .sourcePath())
                .isEqualTo(CHANGE_RECORD);
        assertThat(verifiedDiff(
                                diffCandidate(
                                        "context/diff-witness.json",
                                        "README.md",
                                        "NEW",
                                        "Both inputs must be positive whole numbers."),
                                changeCapture(true, digest(README)))
                        .sourcePath())
                .isEqualTo("context/diff-witness.json");
    }

    @Test
    void shouldReadALiteralHashInAChangedFileNameAsPartOfTheNameNotARecordFragment() {
        String part = "final class Part {}\n";
        String partText = "context/citable/new/src/a#part.java";
        String prefix = "a\n";
        when(files.readText(partText, digest(part))).thenReturn(Optional.of(part));
        var captured = changeCapture(
                true,
                digest(README),
                List.of(
                        new CapturedSource(partText, "text/plain", digest(part), part.length()),
                        new CapturedSource("src/a", "text/plain", digest(prefix), prefix.length())),
                new CitableText(DIFF.value(), "src/a#part.java", CitationSide.NEW, null, partText, digest(part)),
                new CitableText(DIFF.value(), "src/a", CitationSide.NEW, null, "src/a", digest(prefix)));
        for (String given : List.of(SMOKE_TEXT, "src/a", partText)) {
            var stored = verifiedDiff(diffCandidate(given, "src/a#part.java", "NEW", "final class Part {}"), captured);

            assertThat(stored.sourcePath()).isEqualTo(partText);
            assertThat(Objects.requireNonNull(stored.verification()).itemSha256())
                    .isEqualTo(digest(part));
        }
        verify(files, never()).readText(eq("src/a"), any());
    }

    @Test
    void shouldStillRefuseAWrongQuoteDigestSideCommitPathOrAmbiguousText() {
        String quote = "Both inputs must be positive whole numbers.";
        assertThat(diffRefusal(
                        diffCandidate(SMOKE_TEXT, "README.md", "NEW", "final class RetryPolicySmokeTest {}"),
                        changeCapture(true, digest(README))))
                .isEqualTo(CandidateRefusal.QUOTE_UNVERIFIED);
        assertThat(diffRefusal(
                        diffCandidate(SMOKE_TEXT, "README.md", "NEW", quote), changeCapture(true, "d".repeat(64))))
                .isEqualTo(CandidateRefusal.SOURCE_UNAVAILABLE);
        assertThat(diffRefusal(
                        diffCandidate(SMOKE_TEXT, "README.md", "OLD", quote), changeCapture(true, digest(README))))
                .isEqualTo(CandidateRefusal.SOURCE_UNAVAILABLE);
        assertThat(diffRefusal(
                        diffCandidate(SMOKE_TEXT, "README.md", "NEW", quote, "e".repeat(40)),
                        changeCapture(true, digest(README))))
                .isEqualTo(CandidateRefusal.SOURCE_UNAVAILABLE);
        assertThat(diffRefusal(
                        diffCandidate("context/not-captured.json", "README.md", "NEW", quote),
                        changeCapture(true, digest(README))))
                .isEqualTo(CandidateRefusal.SOURCE_UNAVAILABLE);
        assertThat(diffRefusal(
                        diffCandidate(SMOKE_TEXT, "README.md", "NEW", quote),
                        changeCapture(
                                true,
                                digest(README),
                                new CitableText(
                                        DIFF.value(), "README.md", CitationSide.NEW, null, SMOKE_TEXT, digest(SMOKE)))))
                .isEqualTo(CandidateRefusal.SOURCE_UNAVAILABLE);
    }

    @Test
    void derivesLinesFromTheRegisteredTextBeforeDelegatingToTheDomain() {
        var verifier = verifier(TEXT);
        when(files.verificationDirectory()).thenReturn(new EvidenceDirectory("inputs/", Path.of("/tmp/citation-test")));
        var candidate = candidate();
        var verified = verifier.verifyCandidate(files, assignment(), ReviewKind.ITEM, candidate, captured(true));
        assertThat(verified.citations().getFirst().startLine()).isEqualTo(2);
        assertThat(verified.citations().getFirst().verification()).isNotNull();
        assertThat(candidate.citations().getFirst().startLine()).isEqualTo(999);
        var check = ArgumentCaptor.forClass(CitationCheck.class);
        verify(domain).verify(check.capture());
        assertThat(check.getValue().citations().getFirst().startLine()).isEqualTo(2);
    }

    @Test
    void shouldCarryTheElementThatTheDomainNamesOnTheAdmittedCitationOnly() {
        var verifier = verifier(TEXT);
        when(files.verificationDirectory()).thenReturn(new EvidenceDirectory("inputs/", Path.of("/tmp/citation-test")));
        var anchor = new ElementAnchor("version", "main", "1:1", "sticky", "Cup return");
        when(domain.verify(any())).thenReturn(new CitationVerdict(List.of(), Map.of(0, anchor)));
        var candidate = candidate();

        var verified = verifier.verifyCandidate(files, assignment(), ReviewKind.ITEM, candidate, captured(true));

        assertThat(verified.citations().getFirst().anchor()).isEqualTo(anchor);
        assertThat(verified.citations().getFirst().verification()).isNotNull();
        assertThat(candidate.citations().getFirst().anchor()).isNull();
    }

    /** A Not met with one problem for each quote, which cites that line of {@link #TEXT} under the duty beside it. */
    private Candidate problems(List<String> quotes, List<String> duties) {
        var problems = new ArrayList<String>();
        for (int line = 1; line <= quotes.size(); line++) {
            problems.add("""
                {"severity":"MINOR","summary":"A problem","explanation":"The body has a problem",
                 "citations":[{"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body",
                   "startLine":%d,"endLine":%d,"quote":"%s"}],
                 "basis":{"type":"duty","criterionQuote":"%s","event":0,"explanation":"The document must meet this"}}
                """.formatted(line, line, quotes.get(line - 1), duties.get(line - 1)));
        }
        return CandidateParser.parse(MAPPER.readTree("""
            {"outcome":"NOT_MET","summary":"A problem","explanation":"The body has a problem","citations":[],
             "problems":[%s],"evidence":{},
             "coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """.formatted(String.join(",", problems))));
    }

    private CandidateEvidenceVerifier.Unverified refusalOf(CandidateEvidenceVerifier verifier, Candidate candidate) {
        try {
            verifier.verifyCandidate(files, assignment(), ReviewKind.ITEM, candidate, captured(true));
        } catch (CandidateEvidenceVerifier.Unverified refused) {
            return refused;
        }
        throw new AssertionError("The candidate was verified");
    }

    @Test
    void shouldNameEveryUnverifiedQuoteInOneRefusal() {
        var candidate = problems(
                List.of("Not in the text", "Exact quote", "Also not in the text"),
                List.of("Use clear names.", "Use clear names.", "Use clear names."));

        var refused = refusalOf(verifier(TEXT), candidate);

        assertThat(refused.refusals())
                .containsExactly(new ReviewOutputService.Refused(
                        CandidateRefusal.QUOTE_UNVERIFIED,
                        "The quote is absent or ambiguous in the captured text at document/body:1-1;"
                                + " The quote is absent or ambiguous in the captured text at document/body:3-3"));
        assertThat(refused.failure()).isEqualTo(candidate.allCitations().getFirst());
    }

    /** The one correction must fix all of them, whichever check finds them. */
    @Test
    void shouldNameAWrongQuoteAWrongDutyAndEveryRangeAcrossElementsTogether() {
        var verifier = verifier(TEXT);
        when(domain.verify(any()))
                .thenReturn(CitationVerdict.refused(List.of(
                        new CitationRefusal(1, CandidateRefusal.CITATION_ELEMENT_UNRESOLVED, "Lines 2-2 cross two"),
                        new CitationRefusal(2, CandidateRefusal.CITATION_ELEMENT_UNRESOLVED, "Lines 3-3 cross two"))));

        var refused = refusalOf(
                verifier,
                problems(
                        List.of("Not in the text", "Exact quote", "After"),
                        List.of("Use clear names.", "Use clearer names.", "Use clearest names.")));

        assertThat(refused.refusal()).isEqualTo(CandidateRefusal.QUOTE_UNVERIFIED);
        assertThat(refused.refusals())
                .containsExactly(
                        new ReviewOutputService.Refused(
                                CandidateRefusal.QUOTE_UNVERIFIED,
                                "The quote is absent or ambiguous in the captured text at document/body:1-1"),
                        new ReviewOutputService.Refused(
                                CandidateRefusal.DUTY_QUOTE_UNVERIFIED,
                                "problems.1.basis.criterionQuote is absent from the pinned criteria and questions;"
                                        + " problems.2.basis.criterionQuote is absent from the pinned criteria and"
                                        + " questions"),
                        new ReviewOutputService.Refused(
                                CandidateRefusal.CITATION_ELEMENT_UNRESOLVED,
                                "Lines 2-2 cross two; Lines 3-3 cross two"));
        var check = ArgumentCaptor.forClass(CitationCheck.class);
        verify(domain).verify(check.capture());
        assertThat(check.getValue().citations())
                .extracting(CitationToCheck::index)
                .containsExactly(1, 2);
    }

    /** The domain would call the basis out of range, and the citation is there: only its quote is wrong. */
    @Test
    void shouldNotAskTheDomainAboutABasisWhoseCitationIsRefused() {
        var verifier = verifier(TEXT);
        var candidate = CandidateParser.parse(MAPPER.readTree("""
            {"outcome":"NOT_MET","summary":"A problem","explanation":"The body has a problem","citations":[],
             "problems":[{"severity":"MINOR","summary":"A problem","explanation":"The body has a problem",
               "citations":[
                 {"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body",
                  "startLine":1,"endLine":1,"quote":"Not in the text"},
                 {"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body",
                  "startLine":2,"endLine":2,"quote":"Exact quote"}],
               "basis":{"type":"worsened","base":0,"head":1,"explanation":"The change makes the text worse"}},
              {"severity":"MINOR","summary":"Another problem","explanation":"The body has another problem",
               "citations":[
                 {"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body",
                  "startLine":3,"endLine":3,"quote":"After"}],
               "basis":{"type":"introduced","head":0,"explanation":"The change adds the text"}}],
             "evidence":{},"coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """));

        assertThat(refusalOf(verifier, candidate).refusals())
                .extracting(ReviewOutputService.Refused::reason)
                .containsExactly(CandidateRefusal.QUOTE_UNVERIFIED);
        var check = ArgumentCaptor.forClass(CitationCheck.class);
        verify(domain).verify(check.capture());
        assertThat(check.getValue().bases())
                .extracting(BasisToCheck::problemIndex)
                .containsExactly(1);
    }

    private static final String EXAMPLE_ON_ITS_PROBLEM = """
            {"outcome":"NOT_MET","summary":"A problem","explanation":"The body has a problem","citations":[],
             "problems":[{"severity":"MINOR","summary":"A problem","explanation":"The body has a problem",
              "citations":[{"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body",
                "startLine":1,"endLine":1,"quote":"Exact quote"}],"basis":{"type":"duty","criterionQuote":"Use clear names.","event":0,"explanation":"The body is the witness"}}],
             "example":{"citation":{"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body",
                "startLine":999,"endLine":999,"quote":"Exact quote"},"note":"The same quote is called an example"},
             "evidence":{"openQuestions":[{"openQuestion":"Who reads it?","wouldSettleIt":"The list of readers",
               "citation":{"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body",
                "startLine":3,"endLine":3,"quote":"After"}}]},
             "coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """;

    @Test
    void shouldKeepTheProblemWithoutTheExampleWhenBothQuoteOnePlaceThatTheirDeclaredLinesHide() {
        var verifier = verifier(TEXT);

        var verified = verifier.verifyCandidate(
                files,
                assignment(),
                ReviewKind.ITEM,
                CandidateParser.parse(MAPPER.readTree(EXAMPLE_ON_ITS_PROBLEM)),
                captured(true));

        assertThat(verified.example()).isNull();
        assertThat(verified.problems()).singleElement().satisfies(problem -> {
            assertThat(problem.summary()).isEqualTo("A problem");
            assertThat(problem.citations().getFirst().startLine()).isEqualTo(2);
            assertThat(problem.citations().getFirst().verification()).isNotNull();
        });
        assertThat(verified.openQuestions()).hasSize(1);
    }

    /** Only the overlap is forgiven: the problem still needs its own proof, and so does the example's quote. */
    @ParameterizedTest
    @CsvSource({
        "Use clear names., Use short names., DUTY_QUOTE_UNVERIFIED",
        "'\"startLine\":999,\"endLine\":999,\"quote\":\"Exact quote\"', '\"startLine\":999,\"endLine\":999,\"quote\":\"No such words\"', QUOTE_UNVERIFIED",
    })
    void shouldStillRefuseAProblemWithAnExampleOnItsPlaceWhenAProofFails(
            String proof, String broken, CandidateRefusal refusal) {
        var verifier = verifier(TEXT);
        var candidate = CandidateParser.parse(MAPPER.readTree(EXAMPLE_ON_ITS_PROBLEM.replace(proof, broken)));

        assertThatThrownBy(
                        () -> verifier.verifyCandidate(files, assignment(), ReviewKind.ITEM, candidate, captured(true)))
                .isInstanceOfSatisfying(
                        CandidateEvidenceVerifier.Unverified.class,
                        failure -> assertThat(failure.refusal()).isEqualTo(refusal));
    }

    /** A wrong quote beside the overlap comes first: the correction hears of it, and no example is left out in silence. */
    @Test
    void shouldRefuseTheWrongQuoteWhenAnExampleAlsoStandsOnItsProblem() {
        var candidate = CandidateParser.parse(MAPPER.readTree(EXAMPLE_ON_ITS_PROBLEM.replace("""
            "citations":[{""", """
            "citations":[{"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body",
              "startLine":3,"endLine":3,"quote":"Not in the text"},{""")));
        assertThat(candidate.problems().getFirst().citations()).hasSize(2);

        assertThat(refusalOf(verifier(TEXT), candidate).refusals())
                .containsExactly(new ReviewOutputService.Refused(
                        CandidateRefusal.QUOTE_UNVERIFIED,
                        "The quote is absent or ambiguous in the captured text at document/body:3-3"));
    }

    @Test
    void shouldAcceptSeparateQuotesWhenTheirClaimedLinesOverlap() {
        var verifier = verifier(TEXT);
        var candidate = CandidateParser.parse(MAPPER.readTree("""
            {"outcome":"NOT_MET","summary":"A problem","explanation":"The body has a problem","citations":[],
             "problems":[{"severity":"MINOR","summary":"A problem","explanation":"The body has a problem",
              "citations":[{"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body",
                "startLine":999,"endLine":999,"quote":"Exact quote"}],
                "basis":{"type":"duty","criterionQuote":"Use clear names.","event":0,"explanation":"The body is the witness"}}],
             "example":{"citation":{"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body",
                "startLine":999,"endLine":999,"quote":"After"},"note":"A separate example"},
             "evidence":{},"coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """));
        var verified = verifier.verifyCandidate(files, assignment(), ReviewKind.ITEM, candidate, captured(true));
        assertThat(verified.problems().getFirst().citations().getFirst().startLine())
                .isEqualTo(2);
        assertThat(Objects.requireNonNull(verified.example()).citation().startLine())
                .isEqualTo(3);
    }

    @Test
    void shouldRefuseAnUnregisteredQuoteBeforeReadingCapturedBytes() {
        var verifier = verifier();
        assertThatThrownBy(() ->
                        verifier.verifyCandidate(files, assignment(), ReviewKind.ITEM, candidate(), captured(false)))
                .isInstanceOf(CandidateEvidenceVerifier.Unverified.class);
    }

    /** The runner checks these same citations before and after normalization in pi-captured-records.spec.ts. */
    @ParameterizedTest
    @ValueSource(strings = {"board", "document", "thread"})
    void shouldVerifyTheQuoteFromTheStagedRecordAtItsLogicalPath(String name) throws Exception {
        try (var capture = Objects.requireNonNull(
                        getClass().getResourceAsStream("/agent/" + name + "-coverage-capture.json"));
                var citations =
                        Objects.requireNonNull(getClass().getResourceAsStream("/agent/script-record-citations.json"))) {
            var fixture = MAPPER.readTree(capture);
            var expected = MAPPER.readTree(citations).path(name);
            var staged = expected.path("sourcePath").asString();
            var text = fixture.path("contents").path(staged).asString();
            when(files.readText(staged, digest(text))).thenReturn(Optional.of(text));
            var raw = (ObjectNode) MAPPER.readTree("""
                {"outcome":"MET","summary":"The record contains text","explanation":"The first line contains the quoted text.",
                "evidence":{},"coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
                """);
            raw.putArray("citations").add(expected);
            var clock = Clock.fixed(Instant.parse("2026-12-27T00:00:00Z"), ZoneOffset.UTC);
            var verifier = new CandidateEvidenceVerifier(new ClasspathSourceCatalogRegistry(MAPPER, clock), List.of());
            var kind = new ItemKind(fixture.path("manifest").path("itemKind").asString());
            var verified = verifier.verifyCandidate(
                    files,
                    assignment(kind),
                    ReviewKind.ITEM,
                    CandidateParser.parse(raw),
                    CapturedEvidence.of(fixture, MAPPER));
            var citation = verified.citations().getFirst();
            assertThat(citation.sourcePath()).isEqualTo(staged);
            assertThat(citation.path()).isEqualTo(expected.path("path").asString());
            assertThat(Objects.requireNonNull(citation.verification()).itemSha256())
                    .isEqualTo(digest(text));
        }
    }

    @Test
    void shouldMatchTheSharedCoordinateContract() throws Exception {
        try (var input =
                Objects.requireNonNull(getClass().getResourceAsStream("/agent/citation-coordinate-cases.json"))) {
            for (var fixture : MAPPER.readTree(input)) {
                var verifier = verifier(fixture.path("content").asString());
                var raw = (ObjectNode) MAPPER.readTree("""
                    {"outcome":"MET","summary":"Clear names","explanation":"The text supports the criterion",
                    "citations":[{"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body",
                    "startLine":1,"endLine":1,"quote":"Exact quote"}],"evidence":{},
                    "coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
                    """);
                var citation = (ObjectNode) raw.path("citations").get(0);
                citation.set("startLine", fixture.path("startLine"));
                citation.set("endLine", fixture.path("endLine"));
                citation.set("quote", fixture.path("quote"));
                var candidate = CandidateParser.parse(raw);
                if (fixture.path("expectedStartLine").isNull()) {
                    assertThatThrownBy(() -> verifier.verifyCandidate(
                                    files,
                                    assignment(),
                                    ReviewKind.ITEM,
                                    candidate,
                                    captured(fixture.path("content").asString(), true)))
                            .isInstanceOf(CandidateEvidenceVerifier.Unverified.class);
                } else {
                    var verified = verifier.verifyCandidate(
                            files,
                            assignment(),
                            ReviewKind.ITEM,
                            candidate,
                            captured(fixture.path("content").asString(), true));
                    assertThat(verified.citations().getFirst().startLine())
                            .as(fixture.path("name").asString())
                            .isEqualTo(fixture.path("expectedStartLine").asInt());
                }
            }
        }
    }

    @Test
    void shouldRefuseAnAmbiguousQuoteWhenCapturedTextRepeatsIt() {
        var verifier = verifier(TEXT + "Exact quote");
        assertThatThrownBy(() ->
                        verifier.verifyCandidate(files, assignment(), ReviewKind.ITEM, candidate(), captured(true)))
                .isInstanceOf(CandidateEvidenceVerifier.Unverified.class);
    }

    @Test
    void keepsTheDomainsVersionRefusalDistinctFromGenericQuoteProof() {
        var verifier = verifier(TEXT);
        when(files.verificationDirectory()).thenReturn(new EvidenceDirectory("inputs/", Path.of("/tmp/citation-test")));
        when(domain.verify(any()))
                .thenReturn(CitationVerdict.refused(List.of(new CitationRefusal(
                        0, CandidateRefusal.BASIS_REVISION_UNSUPPORTED, "Another pinned version"))));
        assertThatThrownBy(() ->
                        verifier.verifyCandidate(files, assignment(), ReviewKind.ITEM, candidate(), captured(true)))
                .isInstanceOfSatisfying(
                        CandidateEvidenceVerifier.Unverified.class,
                        refusal ->
                                assertThat(refusal.refusal()).isEqualTo(CandidateRefusal.BASIS_REVISION_UNSUPPORTED));
    }

    @Test
    void shouldRefuseAQuoteThatTouchesAMessageWhoseWordsWereLeftOut() {
        String text = "Before\nExact quote\n" + LeftOutWords.MARKER + "\n";
        var verifier = verifier(text);
        var captured = captured(text, true, List.of(LeftOutWords.LIMITATION));

        for (String quote : List.of(LeftOutWords.MARKER, "may not read", "Exact quote\n" + LeftOutWords.MARKER)) {
            assertThatThrownBy(() ->
                            verifier.verifyCandidate(files, assignment(), ReviewKind.ITEM, quoting(quote), captured))
                    .isInstanceOfSatisfying(
                            CandidateEvidenceVerifier.Unverified.class,
                            refusal -> assertThat(refusal.refusal()).isEqualTo(CandidateRefusal.QUOTE_UNVERIFIED))
                    .hasMessageContaining("document/body:1-1 includes a message");
        }
        assertThat(verifier.verifyCandidate(files, assignment(), ReviewKind.ITEM, quoting("Exact quote"), captured)
                        .citations())
                .hasSize(1);
    }

    @Test
    void shouldAcceptTheMarkerWordsWhenNothingWasLeftOutOfTheSource() {
        String text = "String MARKER = \"" + LeftOutWords.MARKER + "\";\n";
        var verifier = verifier(text);

        var verified = verifier.verifyCandidate(
                files, assignment(), ReviewKind.ITEM, quoting(LeftOutWords.MARKER), captured(text, true));

        assertThat(verified.citations()).hasSize(1);
    }

    private Candidate quoting(String quote) {
        return CandidateParser.parse(MAPPER.readTree("""
            {"outcome":"MET","summary":"The practice is met","explanation":"The captured body supports the criterion",
             "citations":[{"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body",
             "startLine":1,"endLine":1,"quote":%s}],
             "evidence":{},"coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """.formatted(MAPPER.writeValueAsString(quote))));
    }

    @Test
    void shouldRefuseAResultThatSearchedAWithheldSource() {
        var verifier = verifier(TEXT);
        var comments = new SourceKind("scm.pull-request.comments");
        var captured = captured(
                TEXT,
                true,
                new SourceCapture(
                        comments,
                        new SourceCaptureState.Redacted(SourceAbsenceReason.ACCESS_NOT_PERMITTED),
                        EvidenceSnapshotFixtures.citation(comments),
                        List.of()));
        var silence = CandidateParser.parse(MAPPER.readTree("""
            {"outcome":"MET","summary":"Nobody objected","explanation":"The discussion holds no objection",
             "citations":[{"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body",
             "startLine":2,"endLine":2,"quote":"Exact quote"}],
             "evidence":{"search":{"consulted":["scm.pull-request.comments"],
             "lookedFor":"an objection","boundary":"every comment"}},
             "coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """));

        assertThatThrownBy(() -> verifier.verifyCandidate(files, assignment(), ReviewKind.ITEM, silence, captured))
                .isInstanceOfSatisfying(
                        CandidateEvidenceVerifier.Unverified.class,
                        refusal -> assertThat(refusal.refusal()).isEqualTo(CandidateRefusal.SOURCE_UNAVAILABLE));
    }

    @Test
    void shouldRecordSourceUnavailableWithoutClaimingTheQuoteIsFalse() {
        var verifier = verifier();
        when(files.readText(eq("context/body.txt"), any())).thenReturn(Optional.empty());
        assertThatThrownBy(() ->
                        verifier.verifyCandidate(files, assignment(), ReviewKind.ITEM, candidate(), captured(true)))
                .isInstanceOfSatisfying(
                        CandidateEvidenceVerifier.Unverified.class,
                        refusal -> assertThat(refusal.refusal()).isEqualTo(CandidateRefusal.SOURCE_UNAVAILABLE));
    }

    private Candidate problem(String basis) {
        return CandidateParser.parse(MAPPER.readTree("""
            {"outcome":"NOT_MET","summary":"A document problem","explanation":"The captured words need a change",
             "citations":[],"problems":[{"key":"document-problem","severity":"MAJOR","summary":"Improve the text",
               "explanation":"The words do not meet the criterion","nextStep":"Rewrite the sentence",
               "citations":[{"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body",
                 "startLine":2,"endLine":2,"quote":"Exact quote"}],"basis":%s}],"evidence":{},
             "coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """.formatted(basis)));
    }

    @Test
    void shouldNameAMissingStateWitnessWithoutCallingItAnotherVersion() {
        var verifier = verifier(TEXT);
        assertThatThrownBy(() -> verifier.verifyCandidate(
                        files,
                        RuntimeReviewTestData.atLevel(assignment(), PracticeLevel.MEMBER),
                        ReviewKind.SCAN,
                        problem(STATE),
                        captured(true)))
                .isInstanceOfSatisfying(
                        CandidateEvidenceVerifier.Unverified.class,
                        refusal -> assertThat(refusal.refusal()).isEqualTo(CandidateRefusal.BASIS_WITNESS_MISSING));
    }

    @Test
    void shouldRefuseAStateClaimWhenNoCitationWitnessesItsAssignedFile() {
        var verifier = verifier(TEXT);
        assertThatThrownBy(() -> verifier.verifyCandidate(
                        files, fileAssignment("document/other"), ReviewKind.SCAN, problem(STATE), captured(true)))
                .isInstanceOfSatisfying(
                        CandidateEvidenceVerifier.Unverified.class,
                        refusal -> assertThat(refusal.refusal()).isEqualTo(CandidateRefusal.BASIS_WITNESS_MISSING));
    }

    @Test
    void shouldAcceptAStateClaimWhenACitationWitnessesItsAssignedFile() {
        var verifier = verifier(TEXT);

        var verified = verifier.verifyCandidate(
                files, fileAssignment("document/body"), ReviewKind.SCAN, problem(STATE), captured(true));

        assertThat(verified.problems())
                .singleElement()
                .satisfies(problem -> assertThat(problem.citations())
                        .singleElement()
                        .satisfies(citation -> assertThat(citation.path()).isEqualTo("document/body")));
    }

    /** A scan's practice of the item itself states the item's state: any captured citation of it is the witness. */
    @Test
    void shouldAcceptAStateClaimOfTheItemItselfInAScanWhenItCitesTheItem() {
        var verifier = verifier(TEXT);

        var verified = verifier.verifyCandidate(files, assignment(), ReviewKind.SCAN, problem(STATE), captured(true));

        assertThat(verified.problems())
                .singleElement()
                .satisfies(problem -> assertThat(problem.citations())
                        .singleElement()
                        .satisfies(citation -> assertThat(citation.path()).isEqualTo("document/body")));
    }

    @Test
    void shouldRefuseAProblemOfTheItemItselfInAScanWhenItsBasisIsNotAState() {
        var verifier = verifier(TEXT);
        assertThatThrownBy(() -> verifier.verifyCandidate(
                        files,
                        assignment(),
                        ReviewKind.SCAN,
                        problem("{\"type\":\"introduced\",\"head\":0,\"explanation\":\"The change adds these words\"}"),
                        captured(true)))
                .isInstanceOfSatisfying(
                        CandidateEvidenceVerifier.Unverified.class,
                        refusal -> assertThat(refusal.refusal()).isEqualTo(CandidateRefusal.BASIS_STATE_UNSUPPORTED));
    }

    @Test
    void shouldRefuseAStateClaimWhenTheReviewIsNotAScan() {
        var verifier = verifier(TEXT);
        assertThatThrownBy(() -> verifier.verifyCandidate(
                        files, fileAssignment("document/body"), ReviewKind.ITEM, problem(STATE), captured(true)))
                .isInstanceOfSatisfying(
                        CandidateEvidenceVerifier.Unverified.class,
                        refusal -> assertThat(refusal.refusal()).isEqualTo(CandidateRefusal.BASIS_STATE_UNSUPPORTED));
    }

    @Test
    void shouldRefuseAScanProblemWhenItsBasisIsNotAState() {
        var verifier = verifier(TEXT);
        assertThatThrownBy(() -> verifier.verifyCandidate(
                        files,
                        fileAssignment("document/body"),
                        ReviewKind.SCAN,
                        problem("{\"type\":\"introduced\",\"head\":0,\"explanation\":\"The change adds these words\"}"),
                        captured(true)))
                .isInstanceOfSatisfying(
                        CandidateEvidenceVerifier.Unverified.class,
                        refusal -> assertThat(refusal.refusal()).isEqualTo(CandidateRefusal.BASIS_STATE_UNSUPPORTED));
    }

    /** The pinned criteria say "Use clear names.". */
    @Test
    void shouldNameTheProblemWhoseDutyQuoteDiffersFromTheCriteriaByOneWord() {
        var verifier = verifier(TEXT);
        assertThatThrownBy(() -> verifier.verifyCandidate(
                        files,
                        RuntimeReviewTestData.assignment(5L, null),
                        ReviewKind.ITEM,
                        problem("{\"type\":\"duty\",\"criterionQuote\":\"Use clearer names.\""
                                + ",\"event\":0,\"explanation\":\"The document must meet this duty\"}"),
                        captured(true)))
                .isInstanceOfSatisfying(CandidateEvidenceVerifier.Unverified.class, refusal -> {
                    assertThat(refusal.refusal()).isEqualTo(CandidateRefusal.DUTY_QUOTE_UNVERIFIED);
                    assertThat(refusal).hasMessageContaining("problems.0.basis.criterionQuote");
                });
    }

    @Test
    void shouldRefuseAnUnknownSourceForItsCandidateInsteadOfFailingTheEnvelope() {
        var catalog = mock(SourceCatalog.class);
        when(catalogs.current()).thenReturn(catalog);
        when(catalog.source(SOURCE)).thenReturn(Optional.empty());
        var verifier = new CandidateEvidenceVerifier(catalogs, List.of());
        assertThatThrownBy(() ->
                        verifier.verifyCandidate(files, assignment(), ReviewKind.ITEM, candidate(), captured(true)))
                .isInstanceOfSatisfying(
                        CandidateEvidenceVerifier.Unverified.class,
                        refusal -> assertThat(refusal.refusal()).isEqualTo(CandidateRefusal.MALFORMED_CANDIDATE));
    }

    /** The runtime reads the same cases ({@code pi-question-review.spec.ts}), so both sides hold one rule. */
    @Test
    void shouldHoldADutyQuoteOnlyWhenTheCriteriaHoldItOrItIsAWholeQuestion() throws Exception {
        try (var input = Objects.requireNonNull(getClass().getResourceAsStream("/agent/duty-quote-cases.json"))) {
            for (var fixture : MAPPER.readTree(input)) {
                var questions = fixture.path("questions")
                        .valueStream()
                        .map(question -> new PracticeQuestion("names-goal", question.asString()))
                        .toList();
                var definition = DefinitionTestFixtures.withQuestions(
                        DefinitionTestFixtures.definition(
                                "Describe the change", fixture.path("criteria").asString()),
                        questions);
                assertThat(CandidateEvidenceVerifier.dutyQuoteVerified(
                                fixture.path("quote").asString(), definition))
                        .as(fixture.path("name").asString())
                        .isEqualTo(fixture.path("quoted").asBoolean());
            }
        }
    }

    /** The runtime reads the same cases ({@code pi-question-review.spec.ts}), so both sides hold one rule. */
    @Test
    void shouldHoldAPrerequisiteOnlyAsAQuoteOfWholeWordsFromTheCriteria() throws Exception {
        try (var input =
                Objects.requireNonNull(getClass().getResourceAsStream("/agent/prerequisite-quote-cases.json"))) {
            for (var fixture : MAPPER.readTree(input)) {
                assertThat(CandidateEvidenceVerifier.prerequisiteQuoted(
                                fixture.path("quote").asString(),
                                fixture.path("criteria").asString()))
                        .as(fixture.path("name").asString())
                        .isEqualTo(fixture.path("quoted").asBoolean());
            }
        }
    }

    /**
     * The runtime derives Does not apply for a practice that asks questions only from a prerequisite that it quotes from
     * the criteria. Admission checks that again, because the result crosses the sandbox boundary. A practice without
     * questions names its prerequisite in its own words.
     */
    @Test
    void shouldRefuseDoesNotApplyOfAPracticeThatAsksQuestionsUnlessItsPrerequisiteQuotesTheCriteria() {
        var verifier = verifier(TEXT);
        lenient()
                .when(files.verificationDirectory())
                .thenReturn(new EvidenceDirectory("inputs/", Path.of("/tmp/citation-test")));
        var asking = RuntimeReviewTestData.asking(
                assignment(), List.of(new PracticeQuestion("names-clear", "Does the document use clear names?")));

        assertThatThrownBy(() ->
                        verifier.verifyCandidate(files, asking, ReviewKind.ITEM, inapplicable("clear"), captured(true)))
                .isInstanceOfSatisfying(
                        CandidateEvidenceVerifier.Unverified.class,
                        refusal -> assertThat(refusal.refusal()).isEqualTo(CandidateRefusal.DUTY_QUOTE_UNVERIFIED));
        assertThat(verifier.verifyCandidate(
                                files, asking, ReviewKind.ITEM, inapplicable("Use clear names"), captured(true))
                        .outcome())
                .isEqualTo(ResultOutcome.DOES_NOT_APPLY);
        assertThat(verifier.verifyCandidate(files, assignment(), ReviewKind.ITEM, inapplicable("clear"), captured(true))
                        .outcome())
                .isEqualTo(ResultOutcome.DOES_NOT_APPLY);
    }

    /** The runtime trims the quote, so the stored question must compare without the space around it. */
    @Test
    void shouldAcceptTheTrimmedQuoteOfAQuestionThatIsStoredWithSpaceAroundIt() {
        var stored = MAPPER.readValue("""
                {"key":"names-goal","text":" Does the description name the goal of the change? "}
                """, PracticeQuestion.class);
        var definition = DefinitionTestFixtures.withQuestions(
                DefinitionTestFixtures.definition("Describe the change", "Explain the change and its purpose."),
                List.of(stored));

        assertThat(CandidateEvidenceVerifier.dutyQuoteVerified(
                        "Does the description name the goal of the change?", definition))
                .isTrue();
    }

    private Candidate inapplicable(String prerequisite) {
        return CandidateParser.parse(MAPPER.readTree("""
            {"outcome":"DOES_NOT_APPLY","summary":"The document names nothing","explanation":"The captured body names nothing",
             "citations":[{"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body",
             "startLine":999,"endLine":999,"quote":"Exact quote"}],
             "evidence":{"inapplicability":{"consulted":["docs.document.core"],"prerequisite":"%s",
               "ruledOutBy":"The document names nothing"}},
             "coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """.formatted(prerequisite)));
    }
}
