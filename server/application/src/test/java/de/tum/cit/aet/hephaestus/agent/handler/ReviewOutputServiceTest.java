package de.tum.cit.aet.hephaestus.agent.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.agent.context.JobFolderIndex;
import de.tum.cit.aet.hephaestus.agent.handler.spi.PreparedResults;
import de.tum.cit.aet.hephaestus.agent.handler.spi.ResultsRefusedException;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.agent.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.RuntimeNonResultDTO;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.SubmittedResultDTO;
import de.tum.cit.aet.hephaestus.evidence.AppliesWhenCheck;
import de.tum.cit.aet.hephaestus.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.evidence.SourceCapture;
import de.tum.cit.aet.hephaestus.evidence.SourceCaptureFacts;
import de.tum.cit.aet.hephaestus.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.evidence.SourceContractVersion;
import de.tum.cit.aet.hephaestus.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.practices.AppliesWhen;
import de.tum.cit.aet.hephaestus.practices.AppliesWhenClause;
import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.ScanDefinition;
import de.tum.cit.aet.hephaestus.practices.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.practices.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.practices.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.practices.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.spi.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.spi.ReadReceipt;
import de.tum.cit.aet.hephaestus.practices.spi.ReadReceiptStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.ResultStore;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.WithheldItem;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ReviewOutputServiceTest extends BaseUnitTest {
    private static final UUID LEASE = UUID.fromString("fafb277e-9c90-58ff-9167-1f1b3b0dce88");

    private final JsonMapper mapper = new JsonMapper();
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final CandidateEvidenceVerifier verifier = mock(CandidateEvidenceVerifier.class);
    private final ResultStore results = mock(ResultStore.class);
    private final ReviewAssignmentStore membership = mock(ReviewAssignmentStore.class);
    private final EvidenceFileReads files = mock(EvidenceFileReads.class);
    private final ClasspathSourceCatalogRegistry catalogs = mock(ClasspathSourceCatalogRegistry.class);
    private final ReviewJob job = RuntimeReviewTestData.job();
    private List<ResultCandidate> staged = List.of();
    private final ReviewOutputService service =
            new ReviewOutputService(assignments, verifier, results, mapper, files, catalogs, membership);

    @BeforeEach
    void setup() {
        var assigned = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.admissible(job)).thenReturn(List.of(assigned));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assigned));
        var manifest = new JobFolderIndex(
                new SourceContractVersion("3.1.0"),
                "a".repeat(64),
                "docs.document",
                Instant.EPOCH,
                List.of(new SourceCapture(
                        new SourceKind("docs.document.core"),
                        new SourceCaptureState.NotCollected(SourceAbsenceReason.GOVERNANCE_NOT_EFFECTIVE),
                        EvidenceSnapshotFixtures.citation(new SourceKind("docs.document.core")),
                        List.of())),
                List.of(),
                List.of(),
                List.of());
        var capture = mapper.createObjectNode();
        capture.set("manifest", mapper.valueToTree(manifest));
        job.setCapture(capture);
        job.setRunId(LEASE);
    }

    private void acceptReadReceipts() {
        when(files.registerReadReceipts(eq(job), any(), eq(List.of()), eq(catalogs)))
                .thenAnswer(invocation -> invocation.getArgument(1));
    }

    private AdmissionRequestDTO submission(String slug, String version) {
        var candidate = mapper.readTree("""
            {"outcome":"MET","summary":"Clear names","explanation":"The names explain the document.",
             "citations":[{"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body","startLine":1,"endLine":1,"quote":"Clear names"}],
             "evidence":{},"coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """);
        return new AdmissionRequestDTO(
                3,
                job.getReviewId(),
                job.getId(),
                0,
                List.of(new SubmittedResultDTO(slug, "2", version, candidate, List.of())),
                List.of());
    }

    private PreparedResults prepare(ReviewJob owned, AdmissionRequestDTO request) {
        return service.prepareStage(owned, request, (job, candidates) -> staged = List.copyOf(candidates));
    }

    @Test
    void shouldWithholdAnUnverifiedPracticeThroughTheOneMembershipPort() {
        acceptReadReceipts();
        doThrow(new CandidateEvidenceVerifier.Unverified(
                        CandidateRefusal.QUOTE_UNVERIFIED, "The text was unavailable", null))
                .when(verifier)
                .verifyCandidate(eq(job), any(), eq(ReviewKind.ITEM), any(), any());

        var prepared = prepare(job, submission("clear-names", "docs:one"));
        verifyNoInteractions(membership, results);
        prepared.record(job);
        verify(membership)
                .withhold(
                        1,
                        RuntimeReviewTestData.assignment(5L, null).id(),
                        CandidateRefusal.QUOTE_UNVERIFIED,
                        "The text was unavailable");
        assertThat(Objects.requireNonNull(job.getCapture())
                        .path("withheld")
                        .get(0)
                        .path("reason")
                        .asString())
                .isEqualTo("quote_unverified");
    }

    @Test
    void shouldWithholdAMetWithoutWritingAResultWhenItsCoverageIsNotMeasured() {
        var submission = submission("clear-names", "docs:one");
        var claimed = ((ObjectNode) submission.results().getFirst().candidate());
        claimed.putObject("coverage")
                .put("source", "claimed")
                .put("selected", 1)
                .put("checked", 1)
                .put("total", 1)
                .put("complete", true);

        prepare(job, submission).record(job);

        verifyNoInteractions(verifier);
        assertThat(staged).isEmpty();
        verifyNoInteractions(results);
        verify(membership)
                .withhold(
                        eq(1L),
                        eq(RuntimeReviewTestData.assignment(5L, null).id()),
                        eq(CandidateRefusal.MALFORMED_CANDIDATE),
                        any());
    }

    @Test
    void shouldWithholdHostCoverageWhenItsReceiptsDifferFromTheSubmission() {
        var submitted = submission("clear-names", "docs:one");
        var entry = submitted.results().getFirst();
        var candidate = (ObjectNode) entry.candidate();
        candidate.set("coverage", mapper.readTree("""
            {"source":"host","complete":true,"reads":1,"truncatedReads":0,"failedReads":0,
             "receipts":[{"sourceKind":"docs.document.core","sourcePath":"context/body.txt",
             "path":"document/body","version":"docs:one","status":"COMPLETE"}]}
            """));

        prepare(job, submitted).record(job);
        verifyNoInteractions(verifier);
        verify(membership)
                .withhold(
                        1,
                        RuntimeReviewTestData.assignment(5L, null).id(),
                        CandidateRefusal.COVERAGE_INCONSISTENT,
                        "Host coverage differs from the submitted read receipts");
    }

    private static final String PR50_HEAD = "4154fb8c8ed570d8fb117a89a894ddedca72d818";
    private static final SourceKind DIFF = new SourceKind("scm.pull-request.diff");
    private static final SourceKind TREE = new SourceKind("scm.repository.tree");

    /** #50's capture: its diff, and its checkout at the head commit, captured as {@code completeness} says. */
    private void pr50Capture(SourceCompleteness completeness) {
        pr50Capture(completeness, List.of());
    }

    private void pr50Capture(SourceCompleteness completeness, List<String> diffLimitations) {
        pr50Capture(
                completeness,
                diffLimitations,
                diffLimitations.isEmpty() ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL);
    }

    private void pr50Capture(
            SourceCompleteness completeness, List<String> diffLimitations, SourceCompleteness diffCompleteness) {
        var whole = new SourceCaptureFacts(Instant.EPOCH, null, null, null);
        var tree = new SourceCaptureFacts(Instant.EPOCH, null, null, PR50_HEAD + ":" + "b".repeat(40));
        var manifest = new JobFolderIndex(
                new SourceContractVersion("3.1.0"),
                "a".repeat(64),
                "scm.pull_request",
                Instant.EPOCH,
                List.of(
                        new SourceCapture(
                                DIFF,
                                new SourceCaptureState.Available(
                                        SourceContentState.EMPTY, diffCompleteness, whole, diffLimitations),
                                EvidenceSnapshotFixtures.citation(DIFF),
                                List.of()),
                        new SourceCapture(
                                TREE,
                                new SourceCaptureState.Available(
                                        SourceContentState.EMPTY,
                                        completeness,
                                        tree,
                                        completeness == SourceCompleteness.COMPLETE
                                                ? List.of()
                                                : List.of("submodule_excluded")),
                                EvidenceSnapshotFixtures.citation(TREE),
                                List.of())),
                List.of(),
                List.of(),
                List.of());
        var capture = mapper.createObjectNode();
        capture.set("manifest", mapper.valueToTree(manifest));
        job.setCapture(capture);
        var real = new ClasspathSourceCatalogRegistry(mapper, Clock.systemUTC());
        when(catalogs.requireSource(any())).thenAnswer(invocation -> real.requireSource(invocation.getArgument(0)));
        when(files.registerReadReceipts(eq(job), any(), any(), eq(catalogs)))
                .thenAnswer(invocation -> invocation.getArgument(1));
        when(verifier.verifyCandidate(eq(job), any(), any(), any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(3));
        when(files.capturedCheckoutDigest(eq(job), any())).thenReturn(Optional.of(CAPTURED_CHECKOUT));
    }

    /**
     * The error-handling result that #50's review recorded (review 2435ae89): a Not met that says the checkout has no
     * exception handler, with {@code receipts} as its session proved them. {@code edit} changes the stored text.
     */
    private AdmissionRequestDTO pr50ErrorHandling(List<ReadReceipt> receipts, UnaryOperator<ObjectNode> edit) {
        var candidate = (ObjectNode) mapper.readTree("""
            {"outcome":"NOT_MET",
             "summary":"New page parameter is unvalidated; invalid input yields an unhandled exception and a raw 500",
             "explanation":"A negative page makes from negative, so List.subList throws. No @ControllerAdvice exists in the checkout.",
             "citations":[],
             "problems":[{"severity":"MINOR",
               "summary":"page parameter is unvalidated; negative or overflowing values throw an unhandled IndexOutOfBoundsException",
               "explanation":"No code catches this and the reviewed checkout contains no @ControllerAdvice or @ExceptionHandler, so invalid input surfaces as a raw 500.",
               "citations":[{"sourceKind":"scm.pull-request.diff",
                 "sourcePath":"context/citable/new/src/main/java/com/example/userapi/controller/UserController.java",
                 "path":"src/main/java/com/example/userapi/controller/UserController.java","side":"NEW",
                 "startLine":30,"endLine":30,"quote":"        return ResponseEntity.ok(all.subList(from, to));"}],
               "basis":{"type":"introduced","head":0,"explanation":"The diff adds the unvalidated page parameter."},
               "nextStep":"Validate page before slicing."}],
             "evidence":{"search":{"consulted":["scm.pull-request.diff","scm.repository.tree"],
               "lookedFor":"an error handler for the new page parameter",
               "boundary":"the changed file plus a repo-wide grep of all 8 Java sources"}}}
            """);
        candidate = edit.apply(candidate);
        candidate.set("coverage", mapper.valueToTree(new HostCoverage(true, null, 3, 0, 0, receipts)));
        return new AdmissionRequestDTO(
                3,
                job.getReviewId(),
                job.getId(),
                0,
                List.of(new SubmittedResultDTO("clear-names", "2", "docs:one", candidate, receipts)),
                List.of());
    }

    private ObjectNode absenceOutcome(ObjectNode candidate, ResultOutcome outcome) {
        candidate.put("outcome", outcome.name());
        if (outcome == ResultOutcome.NOT_MET) return candidate;
        candidate.set(
                "citations", candidate.path("problems").get(0).path("citations").deepCopy());
        candidate.remove("problems");
        var evidence = (ObjectNode) candidate.path("evidence");
        if (outcome == ResultOutcome.DOES_NOT_APPLY) {
            evidence.remove("search");
            evidence.putObject("inapplicability")
                    .put("prerequisite", "a ControllerAdvice exception handler")
                    .put("ruledOutBy", "No @ControllerAdvice exists in the checkout.")
                    .putArray("consulted")
                    .add(TREE.value());
        } else if (outcome == ResultOutcome.COULD_NOT_DETERMINE) {
            candidate
                    .put("summary", "Exception handling could not be determined")
                    .put(
                            "explanation",
                            "The inspected change does not establish how exceptions are handled outside it.");
            evidence.remove("search");
            evidence.putArray("openQuestions")
                    .addObject()
                    .put("openQuestion", "Is an exception handler registered outside the captured change?")
                    .put("wouldSettleIt", "Inspect the application's exception handler registration.");
        }
        return candidate;
    }

    private static final String CHECKOUT_ROOT = "repos/reviewed/";

    /** The checkout digest that the capture recorded from the server's own copy. */
    private static final String CAPTURED_CHECKOUT = "5".repeat(64);

    private static ReadReceipt searched(String version) {
        return searched(version, "ControllerAdvice|ExceptionHandler");
    }

    private static ReadReceipt searched(String version, String pattern) {
        return searched(version, pattern, 0);
    }

    private static ReadReceipt searched(String version, String pattern, int matches) {
        return searchedBytes(version, pattern, matches, CAPTURED_CHECKOUT);
    }

    /** A search of the whole checkout whose proof read bytes with this checkout digest. */
    private static ReadReceipt searchedBytes(String version, @Nullable String checkoutDigest) {
        return searchedBytes(version, "ControllerAdvice|ExceptionHandler", 0, checkoutDigest);
    }

    private static ReadReceipt searchedBytes(
            String version, String pattern, int matches, @Nullable String checkoutDigest) {
        return searchedBytes(".", ReadReceiptStatus.SEARCHED, version, pattern, matches, checkoutDigest);
    }

    /** A receipt of the checkout at {@code path}; only a search carries its pattern and match count. */
    private static ReadReceipt searchedBytes(
            String path,
            ReadReceiptStatus status,
            String version,
            String pattern,
            int matches,
            @Nullable String checkoutDigest) {
        boolean search = status == ReadReceiptStatus.SEARCHED;
        return new ReadReceipt(
                TREE,
                CHECKOUT_ROOT + ".git/HEAD",
                path,
                version,
                status,
                checkoutDigest,
                null,
                null,
                search ? pattern : null,
                search ? matches : null);
    }

    /** The diff alone named as searched: the claim now rests on its words. */
    private ObjectNode diffOnly(ObjectNode candidate) {
        ((ObjectNode) candidate.path("evidence").path("search"))
                .set("consulted", mapper.valueToTree(List.of(DIFF.value())));
        return candidate;
    }

    /** The stored #50 texts, each replaced by {@code text}. */
    private UnaryOperator<ObjectNode> worded(String text) {
        return candidate -> {
            candidate.put("summary", "The page parameter is not validated");
            candidate.put("explanation", text);
            var problem = (ObjectNode) candidate.path("problems").get(0);
            problem.put("summary", "Negative page reaches subList");
            problem.put("explanation", "A negative page makes from negative, so List.subList throws.");
            return diffOnly(candidate);
        };
    }

    private void assertWithheld(CandidateRefusal refusal, String message) {
        verify(membership)
                .withhold(1, RuntimeReviewTestData.assignment(5L, null).id(), refusal, message);
    }

    private static final String NAMED = "The result names scm.repository.tree as searched";
    private static final String WORDED = "The result says the repository lacks something beyond its citations";
    private static final String UNSEARCHED = ", but its receipts hold no search of the whole checkout to the end";

    /** ADR 0086 § Update 2026-11-14 accepts that `bash` reads undeclared sources because admission refuses this. */
    @Test
    void shouldWithholdAResultThatConsultedASourceItsPracticeDoesNotDeclare() {
        pr50Capture(SourceCompleteness.COMPLETE);

        // The practice declares the document only; the review discussion was never its source.
        UnaryOperator<ObjectNode> discussion = candidate -> {
            ((ObjectNode) candidate.path("evidence").path("search"))
                    .set(
                            "consulted",
                            mapper.valueToTree(List.of(DIFF.value(), TREE.value(), "scm.pull-request.comments")));
            return candidate;
        };

        prepare(job, pr50ErrorHandling(List.of(searched(PR50_HEAD)), discussion))
                .record(job);

        assertWithheld(
                CandidateRefusal.UNDECLARED_SOURCE_CITED,
                "The result cites scm.pull-request.comments, which the practice does not declare");
    }

    /**
     * A pair reads what its level declares: a file of a scan its scan reads, the item itself its own reads, also in a
     * scan. The SCAN,ITEM rows declare the discussion only as a file's read, which the item itself never makes.
     */
    @ParameterizedTest
    @CsvSource({
        "ITEM,ITEM,search",
        "ITEM,ITEM,top",
        "ITEM,ITEM,problem",
        "ITEM,ITEM,inapplicability",
        "SCAN,MEMBER,search",
        "SCAN,MEMBER,top",
        "SCAN,MEMBER,problem",
        "SCAN,MEMBER,inapplicability",
        "SCAN,ITEM,search",
        "SCAN,ITEM,top",
        "SCAN,ITEM,problem",
        "SCAN,ITEM,inapplicability"
    })
    void shouldWithholdAResultThatConsultedOnlyAnAppliesWhenSource(ReviewKind kind, PracticeLevel level, String shape) {
        pr50Capture(SourceCompleteness.COMPLETE);
        var original = RuntimeReviewTestData.assignment(5L, null);
        var pinned = original.practice();
        var d = pinned.definition();
        var definition = new PracticeDefinition(
                d.name(),
                d.reviewOn(),
                new AppliesWhen(
                        List.of(new AppliesWhenClause(null, null, "scm.inline-review-comments", null)),
                        "No inline review comments were captured."),
                d.about(),
                new PracticeReads(
                        "3.1.0",
                        List.of(new PracticeReadSource(
                                level == PracticeLevel.MEMBER ? new SourceKind("scm.pull-request.comments") : DIFF,
                                ReadNeed.REQUIRED))),
                d.reviewedBy(),
                d.criteria(),
                d.script(),
                new ScanDefinition(
                        new ItemKind("scm.file"),
                        List.of("**/*.java"),
                        List.of(),
                        List.of(),
                        new PracticeReads(
                                "3.1.0",
                                List.of(new PracticeReadSource(
                                        level == PracticeLevel.MEMBER
                                                ? DIFF
                                                : new SourceKind("scm.pull-request.comments"),
                                        ReadNeed.REQUIRED)))),
                d.lineNotes(),
                d.guidance());
        var assignment = new ReviewAssignmentSnapshot(
                original.id(),
                original.item(),
                original.version(),
                original.developerId(),
                original.practiceSlug(),
                new PinnedPractice(
                        pinned.practiceId(),
                        pinned.practiceVersionId(),
                        definition,
                        pinned.reviewDigest(),
                        pinned.method(),
                        level));
        when(assignments.admissible(job)).thenReturn(List.of(assignment));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(kind, assignment));
        // FOUND permits the session to run; it does not add this source to the session's Reads.
        ((ObjectNode) Objects.requireNonNull(job.getCapture()))
                .putObject("readiness")
                .putObject("applicability")
                .putObject("clear-names")
                .put("absent", false)
                .putArray("clauses")
                .addObject()
                .put("readFrom", "scm.pull-request.comments")
                .put("result", "FOUND");

        UnaryOperator<ObjectNode> discussion = candidate -> {
            var citation = ((ObjectNode)
                            candidate.path("problems").get(0).path("citations").get(0))
                    .deepCopy();
            citation.put("sourceKind", "scm.pull-request.comments");
            citation.put("sourcePath", "context/comments.json");
            switch (shape) {
                case "search" ->
                    ((ObjectNode) candidate.path("evidence").path("search"))
                            .set(
                                    "consulted",
                                    mapper.valueToTree(
                                            List.of(DIFF.value(), TREE.value(), "scm.pull-request.comments")));
                case "top" -> candidate.putArray("citations").add(citation);
                case "problem" ->
                    ((ObjectNode) candidate.path("problems").get(0))
                            .putArray("citations")
                            .add(citation);
                case "inapplicability" -> {
                    candidate.put("outcome", "DOES_NOT_APPLY");
                    candidate.remove("problems");
                    candidate.putArray("citations").add(citation.deepCopy().put("sourceKind", DIFF.value()));
                    candidate
                            .putObject("evidence")
                            .putObject("inapplicability")
                            .put("prerequisite", "Inline comments")
                            .put("ruledOutBy", "The captured discussion rules it out")
                            .putArray("consulted")
                            .add("scm.pull-request.comments");
                }
                default -> throw new IllegalArgumentException(shape);
            }
            return candidate;
        };

        prepare(job, pr50ErrorHandling(List.of(searched(PR50_HEAD)), discussion))
                .record(job);

        assertWithheld(
                CandidateRefusal.UNDECLARED_SOURCE_CITED,
                "The result cites scm.pull-request.comments, which the practice does not declare");
    }

    @ParameterizedTest
    @EnumSource(
            value = ResultOutcome.class,
            names = {"MET", "NOT_MET", "DOES_NOT_APPLY"})
    void shouldWithholdAClaimAboutTheCheckoutWhenItsSessionNeitherReadNorSearchedIt(ResultOutcome outcome) {
        pr50Capture(SourceCompleteness.COMPLETE);

        prepare(job, pr50ErrorHandling(List.of(), candidate -> absenceOutcome(candidate, outcome)))
                .record(job);

        assertWithheld(CandidateRefusal.CONSULTED_SOURCE_UNREAD, NAMED + UNSEARCHED);
    }

    @Test
    void shouldWithholdAClaimAboutTheCheckoutWhenItsSessionReadOnlyTheChangedFile() {
        pr50Capture(SourceCompleteness.COMPLETE);
        // The stored #50 result read UserController to its end; that is a complete source of one file, not of the tree.
        var oneFile = List.of(new ReadReceipt(
                TREE,
                "repos/reviewed/.git/HEAD",
                "src/main/java/com/example/userapi/controller/UserController.java",
                PR50_HEAD,
                ReadReceiptStatus.COMPLETE,
                "f77392a044225e8fdda78f2e6da1b952472a1e70f854696c413a88c8ec8aeb67",
                1,
                41,
                null,
                null));

        prepare(job, pr50ErrorHandling(oneFile, UnaryOperator.identity())).record(job);

        assertWithheld(CandidateRefusal.CONSULTED_SOURCE_UNREAD, NAMED + UNSEARCHED);
    }

    @ParameterizedTest
    @EnumSource(ResultOutcome.class)
    void shouldAdmitEachOutcomeWithItsRequiredSearchEvidence(ResultOutcome outcome) {
        pr50Capture(SourceCompleteness.COMPLETE);

        prepare(job, pr50ErrorHandling(List.of(searched(PR50_HEAD)), candidate -> absenceOutcome(candidate, outcome)))
                .record(job);

        assertThat(staged)
                .singleElement()
                .satisfies(result -> assertThat(result.outcome()).isEqualTo(outcome));
        verify(membership, never()).withhold(anyLong(), any(), any(), any());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"6666666666666666666666666666666666666666666666666666666666666666"})
    void shouldWithholdAClaimAboutTheCheckoutWhenItsSearchReadOtherBytesThanTheCapture(
            @Nullable String checkoutDigest) {
        // One container: a command can change the sandbox's checkout before the loop searches it.
        pr50Capture(SourceCompleteness.COMPLETE);

        prepare(job, pr50ErrorHandling(List.of(searchedBytes(PR50_HEAD, checkoutDigest)), UnaryOperator.identity()))
                .record(job);

        assertWithheld(
                CandidateRefusal.COVERAGE_INCONSISTENT,
                NAMED + ", but its search did not read the checkout as it was captured");
    }

    @Test
    void shouldAdmitAClaimAboutTheCheckoutWhenOneOfItsSearchesReadTheCheckoutAsCaptured() {
        pr50Capture(SourceCompleteness.COMPLETE);

        prepare(
                job,
                pr50ErrorHandling(
                        List.of(searchedBytes(PR50_HEAD, "6".repeat(64)), searched(PR50_HEAD)),
                        UnaryOperator.identity()));

        verify(membership, never()).withhold(anyLong(), any(), any(), any());
    }

    @Test
    void shouldWithholdAClaimAboutTheCheckoutWhenTheCaptureRecordedNoCheckoutDigest() {
        pr50Capture(SourceCompleteness.COMPLETE);
        when(files.capturedCheckoutDigest(eq(job), any())).thenReturn(Optional.empty());

        prepare(job, pr50ErrorHandling(List.of(searched(PR50_HEAD)), UnaryOperator.identity()))
                .record(job);

        assertWithheld(
                CandidateRefusal.COVERAGE_INCONSISTENT,
                NAMED + ", but its search did not read the checkout as it was captured");
    }

    @ParameterizedTest
    @EnumSource(value = SourceCompleteness.class, names = "COMPLETE", mode = EnumSource.Mode.EXCLUDE)
    void shouldWithholdAResultThatNamesAsConsultedASourceCapturedLessThanWhole(SourceCompleteness completeness) {
        pr50Capture(SourceCompleteness.COMPLETE, List.of(), completeness);

        prepare(job, pr50ErrorHandling(List.of(searched(PR50_HEAD)), UnaryOperator.identity()))
                .record(job);

        assertWithheld(
                CandidateRefusal.SOURCE_UNAVAILABLE,
                "The result names " + DIFF.value() + " as consulted, but its capture left part of it out, "
                        + "so it cannot show that something is absent");
    }

    @ParameterizedTest
    @EnumSource(
            value = ResultOutcome.class,
            names = {"MET", "NOT_MET", "DOES_NOT_APPLY"})
    void shouldWithholdAClaimAboutTheCheckoutWhenItsSearchNamesSomethingElse(ResultOutcome outcome) {
        pr50Capture(SourceCompleteness.COMPLETE);

        prepare(
                        job,
                        pr50ErrorHandling(
                                List.of(searched(PR50_HEAD, "(?i)zzz_absent_marker")),
                                candidate -> absenceOutcome(candidate, outcome)))
                .record(job);

        assertWithheld(
                CandidateRefusal.ABSENCE_NOT_SEARCHED,
                NAMED + ", but no search of the whole checkout names what it says is absent");
    }

    @ParameterizedTest
    @EnumSource(
            value = ResultOutcome.class,
            names = {"MET", "NOT_MET"})
    void shouldWithholdAClaimWhoseSearchFoundMatchesItDoesNotExplain(ResultOutcome outcome) {
        pr50Capture(SourceCompleteness.COMPLETE);
        var found = searched(PR50_HEAD, "ControllerAdvice|ExceptionHandler", 2);

        prepare(job, pr50ErrorHandling(List.of(found), candidate -> absenceOutcome(candidate, outcome)))
                .record(job);

        assertWithheld(
                CandidateRefusal.ABSENCE_HITS_UNEXPLAINED,
                NAMED + ", but a search that names it found matches, and the result does not say what they are");
    }

    @ParameterizedTest
    @EnumSource(
            value = ResultOutcome.class,
            names = {"MET", "NOT_MET"})
    void shouldAdmitAClaimThatExplainsTheMatchesOfItsSearch(ResultOutcome outcome) {
        pr50Capture(SourceCompleteness.COMPLETE);
        var found = searched(PR50_HEAD, "ControllerAdvice|ExceptionHandler", 2);

        prepare(job, pr50ErrorHandling(List.of(found), candidate -> {
                    candidate = absenceOutcome(candidate, outcome);
                    ((ObjectNode) candidate.path("evidence").path("search")).put("hits", "Each match is a comment.");
                    return candidate;
                }))
                .record(job);

        assertThat(staged)
                .singleElement()
                .satisfies(result -> assertThat(result.outcome()).isEqualTo(outcome));
        verify(membership, never()).withhold(anyLong(), any(), any(), any());
    }

    @Test
    void shouldAdmitAnOpenQuestionWithoutInventingAnAbsenceProof() {
        pr50Capture(SourceCompleteness.COMPLETE);

        prepare(
                        job,
                        pr50ErrorHandling(
                                List.of(), candidate -> absenceOutcome(candidate, ResultOutcome.COULD_NOT_DETERMINE)))
                .record(job);

        assertThat(staged).singleElement().satisfies(result -> {
            assertThat(result.outcome()).isEqualTo(ResultOutcome.COULD_NOT_DETERMINE);
            assertThat(result.evidence().openQuestions()).hasSize(1);
            assertThat(result.problems()).isEmpty();
        });
        verify(membership, never()).withhold(anyLong(), any(), any(), any());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"   "})
    void shouldWithholdInapplicabilityMatchesWithoutAnExplicitAccount(@Nullable String hits) {
        pr50Capture(SourceCompleteness.COMPLETE);
        prepare(
                        job,
                        pr50ErrorHandling(
                                List.of(searched(PR50_HEAD, "ControllerAdvice|ExceptionHandler", 2)), candidate -> {
                                    candidate = absenceOutcome(candidate, ResultOutcome.DOES_NOT_APPLY);
                                    if (hits != null)
                                        ((ObjectNode) candidate.path("evidence").path("inapplicability"))
                                                .put("hits", hits);
                                    return candidate;
                                }))
                .record(job);
        assertWithheld(
                CandidateRefusal.ABSENCE_HITS_UNEXPLAINED,
                NAMED + ", but a search that names it found matches, and the result does not say what they are");
    }

    @ParameterizedTest
    @ValueSource(strings = {"No tests cover Foo.", "No other unit tests cover Foo."})
    void shouldWithholdTestAbsenceWithoutANamedCheckoutSearch(String claim) {
        pr50Capture(SourceCompleteness.COMPLETE);
        prepare(job, pr50ErrorHandling(List.of(), candidate -> {
                    candidate = testAbsence(candidate, claim);
                    ((ObjectNode) candidate.path("evidence").path("search"))
                            .set("consulted", mapper.valueToTree(List.of(DIFF.value())));
                    return candidate;
                }))
                .record(job);
        assertThat(staged).isEmpty();
        verify(membership).withhold(eq(1L), any(), eq(CandidateRefusal.CONSULTED_SOURCE_UNREAD), any());
    }

    @Test
    void shouldWithholdAnAuthServiceClaimAfterAGenericTestSearch() {
        pr50Capture(SourceCompleteness.COMPLETE);
        prepare(
                        job,
                        pr50ErrorHandling(
                                List.of(searched(PR50_HEAD, "(?i)test")),
                                candidate -> testAbsence(candidate, "No other tests cover AuthService.")))
                .record(job);
        assertWithheld(
                CandidateRefusal.ABSENCE_NOT_SEARCHED,
                NAMED + ", but no search of the whole checkout names what it says is absent");
    }

    @Test
    void shouldWithholdAnAbsenceWhoseClaimedInflectionWasNotSearched() {
        pr50Capture(SourceCompleteness.COMPLETE);
        prepare(
                        job,
                        pr50ErrorHandling(
                                List.of(searched(PR50_HEAD, "(?i)retry")),
                                candidate -> testAbsence(candidate, "The repository has no retries.")))
                .record(job);
        assertWithheld(
                CandidateRefusal.ABSENCE_NOT_SEARCHED,
                NAMED + ", but no search of the whole checkout names what it says is absent");
    }

    /**
     * PR 65 of the precision audit: the outcome was right, but the sentence claimed a whole vocabulary absent while the
     * search held only its literal words. An entity, a repository interface and a controller held that vocabulary. The
     * search holds a word of each listed subject, so only the claim about a category withholds it.
     */
    @Test
    void shouldWithholdAClaimAboutAVocabularyThatASearchOfItsWordsCannotShow() {
        pr50Capture(SourceCompleteness.COMPLETE);
        String claim = "The checkout contains no persisted-model, wire-contract, mechanism, auth or removal vocabulary"
                + " anywhere.";

        prepare(
                        job,
                        pr50ErrorHandling(
                                List.of(searched(PR50_HEAD, "(?i)persisted|contract|auth|removal")), candidate -> {
                                    absenceOutcome(candidate, ResultOutcome.DOES_NOT_APPLY)
                                            .put("summary", "No significant decision to record")
                                            .put("explanation", claim);
                                    ((ObjectNode) candidate.path("evidence").path("inapplicability"))
                                            .put("prerequisite", "a persisted model, wire contract, auth or removal")
                                            .put("ruledOutBy", claim);
                                    return candidate;
                                }))
                .record(job);

        assertWithheld(
                CandidateRefusal.ABSENCE_NOT_SEARCHED,
                NAMED + ", but no search of the whole checkout names what it says is absent");
    }

    /**
     * The claim that a practice's prepared search asks for names the symbol that the search held. The runner's
     * directions rest on this: the same claim in other words names nothing that was searched, so it stays withheld.
     */
    @ParameterizedTest
    @CsvSource({"a separate consumer of RetryPolicy, true", "a separate consumer of the changed declarations, false"})
    void shouldAdmitAPreparedSearchOnlyWhenTheClaimNamesItsSymbol(String prerequisite, boolean admitted) {
        pr50Capture(SourceCompleteness.COMPLETE);
        var found = searched(PR50_HEAD, "\\bRetryPolicy\\b", 2);

        prepare(job, pr50ErrorHandling(List.of(found), candidate -> {
                    candidate = absenceOutcome(candidate, ResultOutcome.DOES_NOT_APPLY)
                            .put("summary", "RetryPolicy is internal to this change")
                            .put("explanation", "The change declares RetryPolicy and calls it from the same package.");
                    ((ObjectNode) candidate.path("evidence").path("inapplicability"))
                            .put("prerequisite", prerequisite)
                            .put("ruledOutBy", "The change adds the declaration and its only caller.")
                            .put("hits", "Both matches are the declaration and its caller in this change.");
                    return candidate;
                }))
                .record(job);

        if (admitted) {
            assertThat(staged)
                    .singleElement()
                    .satisfies(result -> assertThat(result.outcome()).isEqualTo(ResultOutcome.DOES_NOT_APPLY));
            verify(membership, never()).withhold(anyLong(), any(), any(), any());
        } else {
            assertThat(staged).isEmpty();
            assertWithheld(
                    CandidateRefusal.ABSENCE_NOT_SEARCHED,
                    NAMED + ", but no search of the whole checkout names what it says is absent");
        }
    }

    private ObjectNode testAbsence(ObjectNode candidate, String claim) {
        candidate.put("summary", "Test coverage").put("explanation", claim);
        ((ObjectNode) candidate.path("problems").get(0))
                .put("summary", "Test coverage")
                .put("explanation", claim)
                .put("nextStep", "Add coverage.");
        ((ObjectNode) candidate.path("evidence").path("search"))
                .put("lookedFor", "test coverage")
                .put("boundary", "The complete checkout.");
        return candidate;
    }

    @Test
    void shouldAdmitAnInapplicabilityClaimThatAccountsForItsSearchMatches() {
        pr50Capture(SourceCompleteness.COMPLETE);
        var found = searched(PR50_HEAD, "ControllerAdvice|ExceptionHandler", 2);

        prepare(job, pr50ErrorHandling(List.of(found), candidate -> {
                    candidate = absenceOutcome(candidate, ResultOutcome.DOES_NOT_APPLY);
                    ((ObjectNode) candidate.path("evidence").path("inapplicability"))
                            .put(
                                    "hits",
                                    "Both matches are comments. No active @ControllerAdvice exists in the checkout.");
                    return candidate;
                }))
                .record(job);

        assertThat(staged)
                .singleElement()
                .satisfies(result -> assertThat(result.outcome()).isEqualTo(ResultOutcome.DOES_NOT_APPLY));
        verify(membership, never()).withhold(anyLong(), any(), any(), any());
    }

    @Test
    void shouldWithholdAResultThatNamesAsConsultedASourceWhoseCaptureNamesAGap() {
        pr50Capture(SourceCompleteness.COMPLETE, List.of("SOMETHING_LEFT_OUT"));

        prepare(job, pr50ErrorHandling(List.of(searched(PR50_HEAD)), UnaryOperator.identity()))
                .record(job);

        assertWithheld(
                CandidateRefusal.SOURCE_UNAVAILABLE,
                "The result names " + DIFF.value() + " as consulted, but its capture left part of it out, "
                        + "so it cannot show that something is absent");
    }

    @Test
    void shouldWithholdAClaimAboutTheCheckoutWhenTheCaptureLeftFilesOutOfIt() {
        pr50Capture(SourceCompleteness.PARTIAL);

        prepare(job, pr50ErrorHandling(List.of(searched(PR50_HEAD)), UnaryOperator.identity()))
                .record(job);

        assertWithheld(
                CandidateRefusal.SOURCE_UNAVAILABLE,
                NAMED + ", but the capture does not hold the whole checkout, so no search can show that");
    }

    @Test
    void shouldWithholdAClaimAboutTheCheckoutWhenTheSearchRanOverAnotherCommit() {
        pr50Capture(SourceCompleteness.COMPLETE);

        prepare(job, pr50ErrorHandling(List.of(searched("c".repeat(40))), UnaryOperator.identity()))
                .record(job);

        assertWithheld(CandidateRefusal.CONSULTED_SOURCE_UNREAD, NAMED + UNSEARCHED);
    }

    @Test
    void shouldWithholdAClaimAboutTheCheckoutWhenItsSearchCoveredOnlyOneFolder() {
        pr50Capture(SourceCompleteness.COMPLETE);
        var folder = searchedBytes(
                "src/main",
                ReadReceiptStatus.SEARCHED,
                PR50_HEAD,
                "ControllerAdvice|ExceptionHandler",
                0,
                CAPTURED_CHECKOUT);

        prepare(job, pr50ErrorHandling(List.of(folder), UnaryOperator.identity()))
                .record(job);

        assertWithheld(CandidateRefusal.CONSULTED_SOURCE_UNREAD, NAMED + UNSEARCHED);
    }

    @Test
    void shouldWithholdAClaimAboutTheCheckoutWhenItsSessionReadTheWholeCheckoutWithoutSearchingIt() {
        pr50Capture(SourceCompleteness.COMPLETE);
        var read = searchedBytes(
                ".", ReadReceiptStatus.COMPLETE, PR50_HEAD, "ControllerAdvice|ExceptionHandler", 0, CAPTURED_CHECKOUT);

        prepare(job, pr50ErrorHandling(List.of(read), UnaryOperator.identity())).record(job);

        assertWithheld(CandidateRefusal.CONSULTED_SOURCE_UNREAD, NAMED + UNSEARCHED);
    }

    @Test
    void shouldWithholdWordsThatSayTheRepositoryLacksSomethingWhenTheResultLeavesTheTreeUnnamed() {
        pr50Capture(SourceCompleteness.COMPLETE);

        prepare(job, pr50ErrorHandling(List.of(), worded("The application defines no global exception handler.")))
                .record(job);

        assertWithheld(CandidateRefusal.CONSULTED_SOURCE_UNREAD, WORDED + UNSEARCHED);
    }

    @Test
    void shouldWithholdWordsThatSayTheRepositoryLacksSomethingWhenOnlyAProblemBasisSaysIt() {
        pr50Capture(SourceCompleteness.COMPLETE);

        prepare(job, pr50ErrorHandling(List.of(), candidate -> {
                    var bounded = worded("The pinned file has no @Min, clamp or other check on the path.")
                            .apply(candidate);
                    ((ObjectNode) bounded.path("problems").get(0).path("basis"))
                            .put(
                                    "explanation",
                                    "The diff adds the parameter, and no error mapping exists in the checkout.");
                    return bounded;
                }))
                .record(job);

        assertWithheld(CandidateRefusal.CONSULTED_SOURCE_UNREAD, WORDED + UNSEARCHED);
    }

    @Test
    void shouldWithholdWordsThatSayTheRepositoryLacksSomethingWhenOnlyTheSearchBoundarySaysIt() {
        pr50Capture(SourceCompleteness.COMPLETE);

        prepare(job, pr50ErrorHandling(List.of(), candidate -> {
                    var bounded = worded("The pinned file has no @Min, clamp or other check on the path.")
                            .apply(candidate);
                    ((ObjectNode) bounded.path("evidence").path("search"))
                            .put("boundary", "the changed file; no exception handler exists in the repository");
                    return bounded;
                }))
                .record(job);

        assertWithheld(CandidateRefusal.CONSULTED_SOURCE_UNREAD, WORDED + UNSEARCHED);
    }

    @Test
    void shouldAdmitWordsAboutTheCitedLinesWithoutASearch() {
        pr50Capture(SourceCompleteness.COMPLETE);

        prepare(
                job,
                pr50ErrorHandling(List.of(), worded("The pinned file has no @Min, clamp or other check on the path.")));
        verify(membership, never()).withhold(anyLong(), any(), any(), any());
    }

    @Test
    void shouldLeaveASourceTheCatalogDoesNotKnowToTheVerifierSoItWithholdsOnlyThatPractice() {
        pr50Capture(SourceCompleteness.COMPLETE);
        var unknown = new SourceKind("scm.repository.files");
        doThrow(new CandidateEvidenceVerifier.Unverified(
                        CandidateRefusal.SOURCE_UNAVAILABLE, "A warrant names a source that was not captured", null))
                .when(verifier)
                .verifyCandidate(eq(job), any(), eq(ReviewKind.ITEM), any(), any());

        prepare(job, pr50ErrorHandling(List.of(), candidate -> {
                    ((ObjectNode) candidate.path("evidence").path("search"))
                            .set("consulted", mapper.valueToTree(List.of(unknown.value())));
                    return candidate;
                }))
                .record(job);

        verify(membership)
                .withhold(
                        1,
                        RuntimeReviewTestData.assignment(5L, null).id(),
                        CandidateRefusal.SOURCE_UNAVAILABLE,
                        "A warrant names a source that was not captured");
    }

    @Test
    void shouldRejectAChangedItemVersionBeforeItCanProduceProof() {
        assertThatThrownBy(() -> prepare(job, submission("clear-names", "docs:other")))
                .isInstanceOf(ResultsRefusedException.class);
        verifyNoInteractions(results, membership, verifier);
    }

    @Test
    void shouldRejectAnUnassignedPractice() {
        assertThatThrownBy(() -> prepare(job, submission("other-practice", "docs:one")))
                .isInstanceOf(ResultsRefusedException.class);
        verifyNoInteractions(results, membership, verifier);
    }

    @Test
    void shouldKeepTheWorkerAttemptFenceAroundTheProductWrite() {
        acceptReadReceipts();
        when(verifier.verifyCandidate(eq(job), any(), eq(ReviewKind.ITEM), any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(3));
        var prepared = prepare(job, submission("clear-names", "docs:one"));
        RuntimeJobTestData.attempt(job, 1);
        assertThatThrownBy(() -> prepared.record(job)).isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        verifyNoInteractions(results, membership);
    }

    @Test
    void shouldKeepAnAdmissiblePracticeWhenAnotherCandidateBreaksItsContract() {
        acceptReadReceipts();
        when(verifier.verifyCandidate(eq(job), any(), eq(ReviewKind.ITEM), any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(3));
        var first = RuntimeReviewTestData.assignment(5L, null);
        var second = new ReviewAssignmentSnapshot(
                new ReviewAssignmentId(job.getReviewId(), 41, 2),
                first.item(),
                first.version(),
                first.developerId(),
                "other-practice",
                new PinnedPractice(
                        41,
                        42,
                        first.practice().definition(),
                        first.practice().reviewDigest(),
                        first.practice().method(),
                        first.practice().level()));
        when(assignments.admissible(job)).thenReturn(List.of(first, second));

        var valid = submission("clear-names", "docs:one").results().getFirst();
        var malformed = new SubmittedResultDTO("other-practice", "2", "docs:one", mapper.createObjectNode(), List.of());
        var prepared = prepare(
                job,
                new AdmissionRequestDTO(3, job.getReviewId(), job.getId(), 0, List.of(valid, malformed), List.of()));
        prepared.record(job);
        verifyNoInteractions(results);
        assertThat(staged)
                .singleElement()
                .satisfies(result -> assertThat(result.practiceId()).isEqualTo(31));
        assertThat(Objects.requireNonNull(job.getCapture())
                        .path("withheld")
                        .get(0)
                        .path("practiceSlug")
                        .asString())
                .isEqualTo("other-practice");
        assertThat(Objects.requireNonNull(job.getCapture())
                        .path("withheld")
                        .get(0)
                        .path("reason")
                        .asString())
                .isEqualTo("malformed_candidate");
    }

    @Test
    void shouldAdmitACompletedPracticeWhenAnotherExhaustsItsRuntimeBudget() {
        acceptReadReceipts();
        when(verifier.verifyCandidate(eq(job), any(), eq(ReviewKind.ITEM), any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(3));
        var first = RuntimeReviewTestData.assignment(5L, null);
        var second = new ReviewAssignmentSnapshot(
                new ReviewAssignmentId(job.getReviewId(), 41, 2),
                first.item(),
                first.version(),
                first.developerId(),
                "other-practice",
                new PinnedPractice(
                        41,
                        42,
                        first.practice().definition(),
                        first.practice().reviewDigest(),
                        first.practice().method(),
                        first.practice().level()));
        when(assignments.admissible(job)).thenReturn(List.of(first, second));

        var request = new AdmissionRequestDTO(
                3,
                job.getReviewId(),
                job.getId(),
                0,
                submission("clear-names", "docs:one").results(),
                List.of(new RuntimeNonResultDTO("other-practice", ReviewStopReason.BUDGET)));
        var prepared = prepare(job, request);
        verifyNoInteractions(results, membership);
        prepared.record(job);
        verifyNoInteractions(results);
        assertThat(staged)
                .singleElement()
                .satisfies(result -> assertThat(result.practiceId()).isEqualTo(31));
        assertThat(Objects.requireNonNull(job.getCapture()).path("nonResults"))
                .isEqualTo(mapper.valueToTree(request.nonResults()));
        verify(membership).fail(eq(1L), eq(second.id()), eq(job.getId()), eq(ReviewStopReason.BUDGET), any());
    }

    @Test
    void shouldCarryAPracticeThatTheRuntimeDidNotReachBeforeItsDeadlineAsNotRun() {
        acceptReadReceipts();
        when(verifier.verifyCandidate(eq(job), any(), eq(ReviewKind.ITEM), any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(3));
        var first = RuntimeReviewTestData.assignment(5L, null);
        var second = new ReviewAssignmentSnapshot(
                new ReviewAssignmentId(job.getReviewId(), 41, 2),
                first.item(),
                first.version(),
                first.developerId(),
                "other-practice",
                new PinnedPractice(
                        41,
                        42,
                        first.practice().definition(),
                        first.practice().reviewDigest(),
                        first.practice().method(),
                        first.practice().level()));
        when(assignments.admissible(job)).thenReturn(List.of(first, second));

        var request = new AdmissionRequestDTO(
                3,
                job.getReviewId(),
                job.getId(),
                0,
                submission("clear-names", "docs:one").results(),
                List.of(new RuntimeNonResultDTO("other-practice", ReviewStopReason.DEADLINE)));
        var prepared = prepare(job, request);
        verifyNoInteractions(results, membership);
        prepared.record(job);
        verifyNoInteractions(results);
        assertThat(staged)
                .singleElement()
                .satisfies(result -> assertThat(result.practiceId()).isEqualTo(31));
        assertThat(Objects.requireNonNull(job.getCapture()).path("nonResults"))
                .isEqualTo(mapper.valueToTree(request.nonResults()));
        // Owed and never measured: it runs again, and the runtime's own reason stays in the detail.
        verify(membership)
                .fail(eq(1L), eq(second.id()), eq(job.getId()), eq(ReviewStopReason.NOT_RUN), contains("DEADLINE"));
    }

    @Test
    void shouldStageARuntimeNonResultWithoutInventingAResult() {
        var request = new AdmissionRequestDTO(
                3,
                job.getReviewId(),
                job.getId(),
                0,
                List.of(),
                List.of(new RuntimeNonResultDTO("clear-names", ReviewStopReason.BUDGET)));
        prepare(job, request).record(job);
        assertThat(staged).isEmpty();
        verify(membership)
                .fail(
                        eq(1L),
                        eq(RuntimeReviewTestData.assignment(5L, null).id()),
                        eq(job.getId()),
                        eq(ReviewStopReason.BUDGET),
                        any());
        verifyNoInteractions(results, verifier);
    }

    @Test
    void shouldRejectADuplicateRuntimeNonResultOrAnUnassignedPractice() {
        for (var slug : List.of("clear-names", "unknown")) {
            var request = new AdmissionRequestDTO(
                    3,
                    job.getReviewId(),
                    job.getId(),
                    0,
                    submission("clear-names", "docs:one").results(),
                    List.of(new RuntimeNonResultDTO(slug, ReviewStopReason.BUDGET)));
            assertThatThrownBy(() -> prepare(job, request)).isInstanceOf(ResultsRefusedException.class);
        }
        verifyNoInteractions(results, membership);
    }

    @Test
    void shouldAdmitAHostInapplicabilityResultWithoutAModelSubmission() {
        var assigned = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.load(job)).thenReturn(List.of(assigned));
        when(assignments.admissible(job)).thenReturn(List.of());
        var check = new AppliesWhenCheck(
                true,
                "The change touches no Swift file.",
                List.of(new AppliesWhenCheck.Clause(
                        "CHANGED_PATH", new SourceKind("scm.pull-request.diff"), AppliesWhenCheck.Result.NOT_FOUND)));
        var capture = (ObjectNode) Objects.requireNonNull(job.getCapture());
        capture.putObject("readiness")
                .putObject("applicability")
                .set(assigned.practiceSlug(), mapper.valueToTree(check));
        when(results.admit(eq(1L), eq(job.getReviewId()), eq(job.getId()), eq(0), any(), any()))
                .thenReturn(new AdmissionReceipt(List.of(), List.of()));
        service.seal(job, List.of());
        ArgumentCaptor<List<ResultCandidate>> candidates = ArgumentCaptor.captor();
        ArgumentCaptor<CapturedTextProbe> probe = ArgumentCaptor.captor();
        verify(results)
                .admit(eq(1L), eq(job.getReviewId()), eq(job.getId()), eq(0), candidates.capture(), probe.capture());
        assertThat(probe.getValue())
                .as("problem lineage reads the attempt's own capture")
                .isInstanceOf(CapturedQuoteProbe.class);
        assertThat(candidates.getValue()).singleElement().satisfies(candidate -> {
            assertThat(candidate.outcome()).isEqualTo(ResultOutcome.DOES_NOT_APPLY);
            assertThat(candidate.explanation()).isEqualTo(check.otherwise());
            assertThat(candidate.problems()).isEmpty();
            assertThat(candidate.evidence().inapplicability()).isNotNull();
        });
        verifyNoInteractions(verifier);
    }

    @Test
    void shouldRetainAnAdmissionRefusalForAHostInapplicabilityResult() {
        var assigned = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.load(job)).thenReturn(List.of(assigned));
        when(assignments.admissible(job)).thenReturn(List.of());
        var check = new AppliesWhenCheck(
                true,
                "The change touches no Swift file.",
                List.of(new AppliesWhenCheck.Clause(
                        "CHANGED_PATH", new SourceKind("scm.pull-request.diff"), AppliesWhenCheck.Result.NOT_FOUND)));
        var capture = (ObjectNode) Objects.requireNonNull(job.getCapture());
        capture.putObject("readiness")
                .putObject("applicability")
                .set(assigned.practiceSlug(), mapper.valueToTree(check));
        when(results.admit(eq(1L), eq(job.getReviewId()), eq(job.getId()), eq(0), any(), any()))
                .thenReturn(new AdmissionReceipt(
                        List.of(),
                        List.of(new WithheldItem(
                                assigned.practice().practiceId(),
                                assigned.item().itemId(),
                                "ROLE_UNAVAILABLE"))));
        var receipt = service.seal(job, List.of());
        assertThat(receipt.withheldItems())
                .singleElement()
                .satisfies(item -> assertThat(item.reason()).isEqualTo("ROLE_UNAVAILABLE"));
    }
}
