package de.tum.cit.aet.hephaestus.reviews.review.admission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.version.AppliesWhen;
import de.tum.cit.aet.hephaestus.practices.version.AppliesWhenClause;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.version.ScanDefinition;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.ReviewJobOutput;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedResults;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.NotMetCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReadReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.ReadReceiptStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.WithheldItem;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.AppliesWhenCheck;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedSource;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCapture;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureFacts;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContractVersion;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.submission.adapter.CapturedBoardDescriptor;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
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
    private final ReviewEvidence attemptEvidence = new ReviewJobOutput.AttemptEvidence(job, files);
    private List<ResultCandidate> staged = List.of();
    private final ItemDescriptorRegistry items = new ItemDescriptorRegistry(List.of(new PullRequestItemDescriptor()));
    private final ReviewJobOutput service = new ReviewJobOutput(
            assignments,
            files,
            mapper,
            new ReviewOutputService(verifier, results, mapper, catalogs, membership, items));

    @BeforeEach
    void setup() {
        var assigned = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.admissible(job)).thenReturn(List.of(assigned));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assigned));
        var manifest = new JobFolderIndex(
                new SourceContractVersion("3.3.0"),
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
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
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
                List.of(new SubmittedResultDTO(slug, "2", version, candidate, List.of(), null)),
                List.of(),
                null);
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
                .verifyCandidate(eq(attemptEvidence), any(), eq(ReviewKind.ITEM), any(), any());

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

    /** #50's capture: its diff, and its checkout at the head commit. */
    private void pr50Capture() {
        var whole = new SourceCaptureFacts(Instant.EPOCH, null, null, null);
        var tree = new SourceCaptureFacts(Instant.EPOCH, null, null, PR50_HEAD + ":" + "b".repeat(40));
        var manifest = new JobFolderIndex(
                new SourceContractVersion("3.3.0"),
                "a".repeat(64),
                "scm.pull_request",
                Instant.EPOCH,
                List.of(
                        new SourceCapture(
                                DIFF,
                                new SourceCaptureState.Available(
                                        SourceContentState.EMPTY, SourceCompleteness.COMPLETE, whole, List.of()),
                                EvidenceSnapshotFixtures.citation(DIFF),
                                List.of()),
                        new SourceCapture(
                                TREE,
                                new SourceCaptureState.Available(
                                        SourceContentState.EMPTY, SourceCompleteness.COMPLETE, tree, List.of()),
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
        when(verifier.verifyCandidate(eq(attemptEvidence), any(), any(), any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(3));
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
                List.of(new SubmittedResultDTO("clear-names", "2", "docs:one", candidate, receipts, null)),
                List.of(),
                null);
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

    private static ReadReceipt searched(String version) {
        return searched(version, "ControllerAdvice|ExceptionHandler");
    }

    private static ReadReceipt searched(String version, String pattern) {
        return new ReadReceipt(
                TREE,
                "repos/reviewed/.git/HEAD",
                ".",
                version,
                ReadReceiptStatus.SEARCHED,
                "5".repeat(64),
                null,
                null,
                pattern,
                0);
    }

    /** The diff alone named as searched. */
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

    /** ADR 0086 § Update 2026-11-14 accepts that `bash` reads undeclared sources because admission refuses this. */
    @Test
    void shouldWithholdAResultThatConsultedASourceItsPracticeDoesNotDeclare() {
        pr50Capture();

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
        pr50Capture();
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
                        "3.3.0",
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
                                "3.3.0",
                                List.of(new PracticeReadSource(
                                        level == PracticeLevel.MEMBER
                                                ? DIFF
                                                : new SourceKind("scm.pull-request.comments"),
                                        ReadNeed.REQUIRED)))),
                d.lineNotes(),
                d.guidance(),
                null);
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

    /** No code reads the words of a result to guess what they claim: a search is evidence, not a condition. */
    @ParameterizedTest
    @EnumSource(
            value = ResultOutcome.class,
            names = {"MET", "NOT_MET", "DOES_NOT_APPLY"})
    void shouldAdmitAResultThatSaysTheCheckoutLacksSomethingWithoutASearch(ResultOutcome outcome) {
        pr50Capture();

        prepare(job, pr50ErrorHandling(List.of(), candidate -> absenceOutcome(candidate, outcome)))
                .record(job);

        assertThat(staged)
                .singleElement()
                .satisfies(result -> assertThat(result.outcome()).isEqualTo(outcome));
        verify(membership, never()).withhold(anyLong(), any(), any(), any());
    }

    @Test
    void shouldAdmitAProblemWhoseWordsSoundUnsure() {
        pr50Capture();

        prepare(job, pr50ErrorHandling(List.of(), candidate -> {
                    var reworded = worded("The page parameter reaches subList.").apply(candidate);
                    ((ObjectNode) reworded.path("problems").get(0))
                            .put("summary", "The limit is unverified for 3 of 4 callers")
                            .put("explanation", "The remaining callers were not read.");
                    return reworded;
                }))
                .record(job);

        assertThat(staged)
                .singleElement()
                .satisfies(result -> assertThat(result.outcome()).isEqualTo(ResultOutcome.NOT_MET));
        verify(membership, never()).withhold(anyLong(), any(), any(), any());
    }

    @Test
    void shouldAdmitAnOpenQuestionWithoutInventingAnAbsenceProof() {
        pr50Capture();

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

    @Test
    void shouldLeaveASourceTheCatalogDoesNotKnowToTheVerifierSoItWithholdsOnlyThatPractice() {
        pr50Capture();
        var unknown = new SourceKind("scm.repository.files");
        doThrow(new CandidateEvidenceVerifier.Unverified(
                        CandidateRefusal.SOURCE_UNAVAILABLE, "A warrant names a source that was not captured", null))
                .when(verifier)
                .verifyCandidate(eq(attemptEvidence), any(), eq(ReviewKind.ITEM), any(), any());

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

    @ParameterizedTest
    @ValueSource(strings = {"job", "attempt", "run", "waiting", "capture"})
    void shouldKeepTheWorkerAttemptFenceAroundTheProductWrite(String change) {
        acceptReadReceipts();
        when(verifier.verifyCandidate(eq(attemptEvidence), any(), eq(ReviewKind.ITEM), any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(3));
        var prepared = prepare(job, submission("clear-names", "docs:one"));
        var owned = change.equals("job") ? RuntimeReviewTestData.job() : job;
        switch (change) {
            case "job" -> {
                owned.setCapture(job.getCapture());
                owned.setRunId(job.getRunId());
                ReviewJobFixtures.withStatus(owned, ReviewJobStatus.RUNNING);
            }
            case "attempt" -> RuntimeJobTestData.attempt(job, 1);
            case "run" -> job.setRunId(UUID.randomUUID());
            case "waiting" -> ReviewJobFixtures.withStatus(job, ReviewJobStatus.QUEUED);
            case "capture" -> ((ObjectNode) Objects.requireNonNull(job.getCapture())).put("changed", true);
            default -> throw new AssertionError(change);
        }
        assertThatThrownBy(() -> prepared.record(owned))
                .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
        verifyNoInteractions(results, membership);
    }

    @Test
    void shouldKeepAnAdmissiblePracticeWhenAnotherCandidateBreaksItsContract() {
        acceptReadReceipts();
        when(verifier.verifyCandidate(eq(attemptEvidence), any(), eq(ReviewKind.ITEM), any(), any()))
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
        var malformed =
                new SubmittedResultDTO("other-practice", "2", "docs:one", mapper.createObjectNode(), List.of(), null);
        var prepared = prepare(
                job,
                new AdmissionRequestDTO(
                        3, job.getReviewId(), job.getId(), 0, List.of(valid, malformed), List.of(), null));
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
    void requiresACapturedLinkAndADeclaredReadForAnUnreadIssue() {
        var reason = ReviewStopReason.LINKED_WORK_NOT_ACCESSIBLE;
        var request = new AdmissionRequestDTO(
                3,
                job.getReviewId(),
                job.getId(),
                0,
                List.of(),
                List.of(new RuntimeNonResultDTO("clear-names", reason)),
                null);
        var capture = (ObjectNode) Objects.requireNonNull(job.getCapture());
        capture.putArray("unreadIssues")
                .addObject()
                .put("reference", "other/docs#8")
                .put("reason", "NO_ACCESS");
        assertThatThrownBy(() -> prepare(job, request)).isInstanceOf(ResultsRefusedException.class);
        var kind = new ItemKind("scm.pull_request");
        itemPracticeWith(
                kind,
                DefinitionTestFixtures.definition(kind, "Link", "Read the issue", null),
                new SourceKind("scm.linked-work-items"));
        var links = capture.remove("unreadIssues");
        assertThatThrownBy(() -> service.check(job, request)).isInstanceOf(ResultsRefusedException.class);
        assertThatThrownBy(() -> prepare(job, request)).isInstanceOf(ResultsRefusedException.class);
        capture.set("unreadIssues", links);
        prepare(job, request).record(job);
        verify(membership).fail(eq(1L), any(), eq(job.getId()), eq(reason), any());
        verifyNoInteractions(results);
    }

    @ParameterizedTest
    @EnumSource(
            value = ReviewStopReason.class,
            names = {"BUDGET", "EVIDENCE_TOO_LARGE"})
    void shouldAdmitACompletedPracticeWhenAnotherReachesItsLimit(ReviewStopReason reason) {
        acceptReadReceipts();
        when(verifier.verifyCandidate(eq(attemptEvidence), any(), eq(ReviewKind.ITEM), any(), any()))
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
                List.of(new RuntimeNonResultDTO("other-practice", reason)),
                null);
        var prepared = prepare(job, request);
        verifyNoInteractions(results, membership);
        prepared.record(job);
        verifyNoInteractions(results);
        assertThat(staged)
                .singleElement()
                .satisfies(result -> assertThat(result.practiceId()).isEqualTo(31));
        assertThat(Objects.requireNonNull(job.getCapture()).path("nonResults"))
                .isEqualTo(mapper.valueToTree(request.nonResults()));
        verify(membership).fail(eq(1L), eq(second.id()), eq(job.getId()), eq(reason), any());
    }

    @Test
    void shouldCarryAPracticeThatTheRuntimeDidNotReachBeforeItsDeadlineAsNotRun() {
        acceptReadReceipts();
        when(verifier.verifyCandidate(eq(attemptEvidence), any(), eq(ReviewKind.ITEM), any(), any()))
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
                List.of(new RuntimeNonResultDTO("other-practice", ReviewStopReason.DEADLINE)),
                null);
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
                List.of(new RuntimeNonResultDTO("clear-names", ReviewStopReason.BUDGET)),
                null);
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
                    List.of(new RuntimeNonResultDTO(slug, ReviewStopReason.BUDGET)),
                    null);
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

    private static final SourceKind BOARD_ELEMENTS = new SourceKind("design.work.elements");

    /** What the live Design capture of drill-design-labels left out (FIGMA-DESIGN, JAR b517a490e7). */
    private static final List<String> DESIGN_LIMITS = List.of("HIDDEN", "IMAGE", "PROTOTYPE");

    /** One source captured whole, or with {@code limitations} left out; the verifier passes every citation. */
    private void captureOf(SourceKind source, List<String> limitations) {
        captureOf(manifestOf(
                source, limitations.isEmpty() ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL, limitations));
    }

    private void captureOf(JobFolderIndex manifest) {
        var capture = mapper.createObjectNode();
        capture.set("manifest", mapper.valueToTree(manifest));
        job.setCapture(capture);
        var real = new ClasspathSourceCatalogRegistry(mapper, Clock.systemUTC());
        when(catalogs.requireSource(any())).thenAnswer(invocation -> real.requireSource(invocation.getArgument(0)));
        when(files.registerReadReceipts(eq(job), any(), any(), eq(catalogs)))
                .thenAnswer(invocation -> invocation.getArgument(1));
        when(verifier.verifyCandidate(eq(attemptEvidence), any(), any(), any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(3));
    }

    private static JobFolderIndex manifestOf(
            SourceKind source, SourceCompleteness completeness, List<String> limitations) {
        return new JobFolderIndex(
                new SourceContractVersion("3.3.0"),
                "a".repeat(64),
                "docs.document",
                Instant.EPOCH,
                List.of(new SourceCapture(
                        source,
                        new SourceCaptureState.Available(
                                SourceContentState.NON_EMPTY,
                                completeness,
                                new SourceCaptureFacts(Instant.EPOCH, null, null, null),
                                limitations),
                        EvidenceSnapshotFixtures.citation(source),
                        List.of(new CapturedSource("source/content.json", "application/json", "b".repeat(64), 1)))),
                List.of(),
                List.of(),
                List.of());
    }

    /** A board practice with no special definition: it reads the board's elements, as drill-design-labels does. */
    private void boardPractice() {
        itemPractice(CapturedBoardDescriptor.BOARD, DefinitionTestFixtures.capturedBoard());
    }

    private void itemPracticeWith(ItemKind kind, PracticeDefinition definition, SourceKind extra) {
        var sources = new ArrayList<>(definition.reads().sources());
        sources.add(new PracticeReadSource(extra, ReadNeed.OPTIONAL));
        itemPractice(
                kind,
                new PracticeDefinition(
                        definition.name(),
                        definition.reviewOn(),
                        definition.appliesWhen(),
                        definition.about(),
                        new PracticeReads(definition.reads().contract(), sources),
                        definition.reviewedBy(),
                        definition.criteria(),
                        definition.script(),
                        definition.scan(),
                        definition.lineNotes(),
                        definition.guidance(),
                        null));
    }

    private void itemPractice(ItemKind kind, PracticeDefinition definition) {
        var base = RuntimeReviewTestData.assignment(5L, null);
        var pinned = base.practice();
        var item = base.item();
        var assigned = new ReviewAssignmentSnapshot(
                base.id(),
                new ItemRef(item.workspaceId(), item.itemId(), kind, item.sourceId(), item.parentId(), item.path()),
                base.version(),
                base.developerId(),
                base.practiceSlug(),
                new PinnedPractice(
                        pinned.practiceId(),
                        pinned.practiceVersionId(),
                        definition,
                        pinned.reviewDigest(),
                        pinned.method(),
                        pinned.level()));
        when(assignments.admissible(job)).thenReturn(List.of(assigned));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assigned));
    }

    private AdmissionRequestDTO submitted(JsonNode candidate) {
        return new AdmissionRequestDTO(
                3,
                job.getReviewId(),
                job.getId(),
                0,
                List.of(new SubmittedResultDTO("clear-names", "2", "docs:one", candidate, List.of(), null)),
                List.of(),
                null);
    }

    /** A Not met on the Environmental Impact row with this basis and evidence; the summary is also the explanation. */
    private AdmissionRequestDTO boardNotMet(String summary, String basis, String evidence) {
        var candidate = (ObjectNode) mapper.readTree("""
            {"outcome":"NOT_MET",
             "summary":"%s",
             "explanation":"The map shows user actions in each phase.",
             "citations":[],
             "problems":[{"key":"q1-specific-impact-in-each-row","severity":"MINOR",
               "summary":"The Environmental Impact row describes no specific impact yet",
               "explanation":"%s",
               "citations":[{"sourceKind":"design.work.elements","sourcePath":"inputs/context/snapshot/main.txt",
                 "path":"context/snapshot/main.txt","startLine":4,"endLine":4,
                 "quote":"Row 6, column 1: Environmental Impact"}],
               "basis":%s}],
             "evidence":%s,
             "coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],
               "complete":true}}
            """.formatted(summary, summary, basis, evidence));
        return submitted(candidate);
    }

    private static final String DUTY = """
            {"type":"duty","criterionQuote":"at least one specifically described impact","event":0,
             "explanation":"The row holds a heading only"}""";

    /** The result says what the text that was read shows. The server tells the reader what the capture left out. */
    @ParameterizedTest
    @CsvSource({"IMAGE, NOT_MET", "HIDDEN, NOT_MET", "'', NOT_MET", "HIDDEN, DOES_NOT_APPLY"})
    void shouldAdmitAnAbsenceWhateverTheCaptureOfTheBoardLeftOut(String code, ResultOutcome outcome) {
        boardPractice();
        captureOf(manifestOf(BOARD_ELEMENTS, SourceCompleteness.PARTIAL, code.isEmpty() ? List.of() : List.of(code)));
        var request = boardNotMet("No environmental impact is named", DUTY, """
                {"search":{"consulted":["design.work.elements"],"lookedFor":"an environmental impact entry",
                 "boundary":"the text on the board"}}""");
        var candidate = absenceOutcome((ObjectNode) request.results().getFirst().candidate(), outcome);
        if (outcome == ResultOutcome.DOES_NOT_APPLY)
            ((ObjectNode) candidate.path("evidence").path("inapplicability"))
                    .putArray("consulted")
                    .add(BOARD_ELEMENTS.value());

        assertThat(service.check(job, request)).isEmpty();
        prepare(job, request).record(job);

        verify(membership, never()).withhold(anyLong(), any(), any(), any());
        assertThat(staged).extracting(ResultCandidate::outcome).containsExactly(outcome);
    }

    /** "Every interactive element …" over a capture that left out hidden layers, images and prototypes. */
    @Test
    void shouldAdmitALiveMetThatSaysEveryWhenItsCaptureLeftPartOfTheDesignOut() {
        boardPractice();
        captureOf(BOARD_ELEMENTS, DESIGN_LIMITS);
        var request = submitted(live("e79c4683-c91d-45d3-8cd6-382e9c4664d6"));

        assertThat(service.check(job, request)).isEmpty();
        prepare(job, request).record(job);

        verify(membership, never()).withhold(anyLong(), any(), any(), any());
        assertThat(staged).extracting(ResultCandidate::outcome).containsExactly(ResultOutcome.MET);
    }

    /** A live candidate exactly as the runner submitted it. */
    private ObjectNode live(String reviewId) {
        try (var in = Objects.requireNonNull(getClass().getResourceAsStream("/agent/live-met-results.json"))) {
            return (ObjectNode)
                    mapper.readTree(in).path("candidates").path(reviewId).deepCopy();
        } catch (IOException unreadable) {
            throw new IllegalStateException(unreadable);
        }
    }

    private void assertWithheldAs(CandidateRefusal refusal, String message) {
        verify(membership)
                .withhold(eq(1L), eq(RuntimeReviewTestData.assignment(5L, null).id()), eq(refusal), contains(message));
        assertThat(staged).isEmpty();
    }

    /** Joined here, so that no scanner reads it as a committed key. */
    private static final String KEY = "glpat" + "-" + "a1B2c3D4e5F6g7H8i9J0";

    /** The search and the quote are compared with the work, so they stay exact. The words are what people read. */
    @Test
    void shouldKeepAResultThatNamesASearchedKeyAndStoreItsWordsWithoutTheKey() {
        pr50Capture();
        var quote = "String token = \"" + KEY + "\";";

        prepare(job, pr50ErrorHandling(List.of(searched(PR50_HEAD, KEY)), candidate -> {
                    var reworded = worded("No other file uses " + KEY + ".").apply(candidate);
                    ((ObjectNode) reworded.path("problems")
                                    .get(0)
                                    .path("citations")
                                    .get(0))
                            .put("quote", quote);
                    return reworded;
                }))
                .record(job);

        verify(membership, never()).withhold(anyLong(), any(), any(), any());
        assertThat(staged).singleElement().satisfies(result -> {
            assertThat(result.explanation()).isEqualTo("No other file uses glpat-***.");
            assertThat(result.problems())
                    .singleElement()
                    .satisfies(problem -> assertThat(problem.citations())
                            .singleElement()
                            .extracting(EvidenceCitation::quote)
                            .isEqualTo(quote));
            assertThat(result.coverage())
                    .isInstanceOfSatisfying(
                            HostCoverage.class,
                            host -> assertThat(host.receipts())
                                    .extracting(ReadReceipt::pattern)
                                    .containsExactly(KEY));
        });
    }

    @Test
    void shouldWithholdWithoutTheKeyThatACheckRepeats() {
        pr50Capture();
        doThrow(new CandidateEvidenceVerifier.Unverified(
                        CandidateRefusal.QUOTE_UNVERIFIED, "The lines do not hold " + KEY, null))
                .when(verifier)
                .verifyCandidate(eq(attemptEvidence), any(), any(), any(), any());

        prepare(job, pr50ErrorHandling(List.of(searched(PR50_HEAD)), UnaryOperator.identity()))
                .record(job);

        assertWithheld(CandidateRefusal.QUOTE_UNVERIFIED, "The lines do not hold glpat-***");
    }

    /** A left-out example claims nothing, so its note cannot withhold the problem that stays. */
    @Test
    void shouldJudgeOnlyWhatIsKeptWhenTheVerifierLeavesAnExampleOut() {
        pr50Capture();
        when(verifier.verifyCandidate(eq(attemptEvidence), any(), any(), any(), any()))
                .thenAnswer(invocation -> ((NotMetCandidate) invocation.getArgument(3)).withoutExample());
        var request = pr50ErrorHandling(List.of(), candidate -> {
            var _ = worded("A negative page makes from negative.").apply(candidate);
            candidate
                    .putObject("example")
                    .put("note", "No other file handles a negative page.")
                    .set(
                            "citation",
                            candidate
                                    .path("problems")
                                    .get(0)
                                    .path("citations")
                                    .get(0)
                                    .deepCopy());
            return candidate;
        });

        assertThat(service.check(job, request)).isEmpty();
        prepare(job, request).record(job);

        verify(membership, never()).withhold(anyLong(), any(), any(), any());
        assertThat(staged).singleElement().satisfies(result -> {
            assertThat(result.example()).isNull();
            assertThat(result.problems()).hasSize(1);
        });
    }

    /** Why the session does not hear of a refusal before its result is staged. */
    private static final Map<CandidateRefusal, String> WITHOUT_CORRECTION = Map.ofEntries(
            Map.entry(CandidateRefusal.MALFORMED_CANDIDATE, "The runner refuses the shape when it is submitted."),
            Map.entry(CandidateRefusal.OUTCOME_PROBLEM_MISMATCH, "The runner refuses it when it is submitted."),
            Map.entry(CandidateRefusal.WARRANT_OUTCOME_MISMATCH, "The runner refuses it when it is submitted."),
            Map.entry(CandidateRefusal.RESULT_CITATIONS_REQUIRED, "The runner refuses it when it is submitted."),
            Map.entry(CandidateRefusal.EXAMPLE_OUTCOME_MISMATCH, "The runner refuses it when it is submitted."),
            Map.entry(CandidateRefusal.DUPLICATE_PROBLEM_KEY, "The runner refuses it when it is submitted."),
            Map.entry(CandidateRefusal.BASIS_STATE_UNSUPPORTED, "The runner refuses it when it is submitted."),
            Map.entry(CandidateRefusal.BASIS_REVISION_UNSUPPORTED, "The runner refuses it when it is submitted."),
            Map.entry(CandidateRefusal.UNDECLARED_SOURCE_CITED, "The runner refuses it when it is submitted."),
            Map.entry(CandidateRefusal.BASIS_WITNESS_MISSING, "The runner refuses the witness when it is submitted."),
            Map.entry(CandidateRefusal.MET_COVERAGE_INCOMPLETE, "The runner asks the session to read the rest first."),
            Map.entry(CandidateRefusal.COVERAGE_INCONSISTENT, "The runner writes the receipts, not the session."),
            Map.entry(CandidateRefusal.SOURCE_UNAVAILABLE, "The capture does not hold the source for any answer."),
            Map.entry(CandidateRefusal.UNFINISHED_RUN_CITED, "The cited run has no outcome that an answer could use."),
            Map.entry(CandidateRefusal.DUTY_QUOTE_UNVERIFIED, "No check refuses for it now."),
            Map.entry(CandidateRefusal.CONSULTED_SOURCE_UNREAD, "No check refuses for it now."),
            Map.entry(CandidateRefusal.ABSENCE_NOT_SEARCHED, "No check refuses for it now."),
            Map.entry(CandidateRefusal.ABSENCE_HITS_UNEXPLAINED, "No check refuses for it now."),
            Map.entry(CandidateRefusal.ABSENCE_UNBOUNDED, "No check refuses for it now."),
            Map.entry(CandidateRefusal.MET_ON_INCOMPLETE_CAPTURE, "No check refuses for it now."),
            Map.entry(CandidateRefusal.PROBLEM_UNCONFIRMED, "No check refuses for it now."),
            Map.entry(CandidateRefusal.EXAMPLE_OVERLAPS_PROBLEM, "Admission leaves the example out instead."));

    /** A new refusal either has a correction with its own ask in the runner, or says here why it has none. */
    @ParameterizedTest
    @EnumSource(CandidateRefusal.class)
    void shouldTellTheSessionOfARefusalOrSayWhyNot(CandidateRefusal refusal) throws IOException {
        boolean correctable = ReviewOutputService.CORRECTABLE.contains(refusal);
        assertThat(WITHOUT_CORRECTION.containsKey(refusal))
                .as("%s has a reason to stay without a correction", refusal)
                .isNotEqualTo(correctable);
        if (!correctable) return;
        var runner = Files.readString(Path.of("src/main/resources/agent/pi-runner.ts"));
        var asks = runner.substring(runner.indexOf("const CORRECTION_ASKS"));
        assertThat(asks.substring(0, asks.indexOf("\n};")))
                .as("the runner's ask for %s", refusal)
                .containsPattern("\n\t" + refusal.wireValue() + ":");
    }

    @Test
    void shouldOfferACorrectionForAParserRefusalThatACorrectionCanAnswer() {
        pr50Capture();
        var request = pr50ErrorHandling(List.of(searched(PR50_HEAD)), candidate -> {
            var problems = (ArrayNode) candidate.path("problems");
            ((ObjectNode) problems.get(0).path("basis")).put("head", 3);
            var second = ((ObjectNode) problems.get(0)).deepCopy();
            ((ObjectNode) second.path("basis")).put("head", 5);
            problems.add(second);
            return candidate;
        });

        // One refusal names every basis out of range, so one correction can fix them all.
        assertThat(service.check(job, request))
                .containsExactly(new ReviewOutputService.Refused(
                        CandidateRefusal.BASIS_CITATION_OUT_OF_RANGE,
                        "problem 0: its basis names citation 3, and it has 1;"
                                + " problem 1: its basis names citation 5, and it has 1"));
        verifyNoInteractions(membership, results);
    }

    /** The store refuses a longer detail, and with it the whole stage. The check still gives the correction all of it. */
    @Test
    void shouldStoreNoMoreOfALongRefusalThanTheStoreKeeps() {
        boardPractice();
        captureOf(BOARD_ELEMENTS, List.of());
        var message = "The cited lines context/snapshot/main.txt:1-2 are not within exactly one element; ".repeat(20);
        doThrow(new CandidateEvidenceVerifier.Unverified(CandidateRefusal.CITATION_ELEMENT_UNRESOLVED, message, null))
                .when(verifier)
                .verifyCandidate(eq(attemptEvidence), any(), any(), any(), any());
        var request = boardNotMet("The row names no impact", """
                {"type":"duty","criterionQuote":"at least one specifically named impact","event":0,
                 "explanation":"The row holds a heading only"}""", "{}");

        assertThat(service.check(job, request))
                .containsExactly(
                        new ReviewOutputService.Refused(CandidateRefusal.CITATION_ELEMENT_UNRESOLVED, message));

        prepare(job, request).record(job);
        assertWithheldAs(
                CandidateRefusal.CITATION_ELEMENT_UNRESOLVED,
                message.substring(0, ReviewAssignmentStore.MAX_WITHHOLDING_DETAIL - 1) + "…");
    }

    @Test
    void shouldReturnOnlyTheRefusalsThatACorrectionCanAnswerAndWriteNothing() {
        boardPractice();
        captureOf(BOARD_ELEMENTS, DESIGN_LIMITS);
        doThrow(new CandidateEvidenceVerifier.Unverified(
                        CandidateRefusal.CITATION_ELEMENT_UNRESOLVED,
                        "The cited lines context/snapshot/main.txt:1-13 are not within exactly one element: they cross "
                                + "[12:1] lines 1-1, [12:2] lines 2-2, [12:3] lines 3-3 and 7 more",
                        null))
                .when(verifier)
                .verifyCandidate(eq(attemptEvidence), any(), any(), any(), any());
        var request = submitted(live("e79c4683-c91d-45d3-8cd6-382e9c4664d6"));

        var refusals = service.check(job, request);

        assertThat(refusals)
                .extracting(ReviewOutputService.Refused::reason)
                .containsExactly(CandidateRefusal.CITATION_ELEMENT_UNRESOLVED);
        assertThat(refusals.getFirst().message()).contains("[12:1] lines 1-1");
        verifyNoInteractions(membership, results);

        // A refusal that no correction answers is left to staging.
        reset(verifier);
        doThrow(new CandidateEvidenceVerifier.Unverified(CandidateRefusal.SOURCE_UNAVAILABLE, "Not captured", null))
                .when(verifier)
                .verifyCandidate(eq(attemptEvidence), any(), any(), any(), any());
        assertThat(service.check(job, request)).isEmpty();
    }
}
