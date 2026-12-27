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
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.metrics.SourceGapMeters;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.Candidate;
import de.tum.cit.aet.hephaestus.reviews.review.admission.candidate.CandidateParser;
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
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.WithheldItem;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentItemDescriptor;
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
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.FileItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.RepositoryItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.submission.adapter.TeamBoardDescriptor;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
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
    private final ItemDescriptorRegistry items = new ItemDescriptorRegistry(List.of(
            new ThreadItemDescriptor(),
            new DocumentItemDescriptor(),
            new FileItemDescriptor(),
            new IssueItemDescriptor(),
            new PullRequestItemDescriptor(),
            new PullRequestReviewItemDescriptor(),
            new RepositoryItemDescriptor(),
            new TeamBoardDescriptor()));
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ReviewJobOutput service = new ReviewJobOutput(
            assignments,
            files,
            mapper,
            new ReviewOutputService(verifier, results, mapper, catalogs, membership, items),
            new SourceGapMeters(meters));

    @BeforeEach
    void setup() {
        var assigned = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.admissible(job)).thenReturn(List.of(assigned));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assigned));
        var manifest = new JobFolderIndex(
                new SourceContractVersion("3.2.0"),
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
                new SourceContractVersion("3.2.0"),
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
        when(verifier.verifyCandidate(eq(attemptEvidence), any(), any(), any(), any()))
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
                        "3.2.0",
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
                                "3.2.0",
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
        assertThat(gapsOf(DIFF)).containsExactly("none");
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
                NAMED
                        + ", but no search of the whole checkout names what it says is absent: \"No @ControllerAdvice exists in the checkout.\"");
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
                NAMED
                        + ", but no search of the whole checkout names what it says is absent: \"No other tests cover AuthService.\"."
                        + " The search \"test\" does not count, because each of its words is too short, too general, or starts or ends with _ or -");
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
                NAMED
                        + ", but no search of the whole checkout names what it says is absent: \"The repository has no retries.\"");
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

        assertWithheldAs(
                CandidateRefusal.ABSENCE_NOT_SEARCHED,
                "That names a whole category, and no search of words can show that one is absent");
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
                    NAMED + ", but no search of the whole checkout names what it says is absent: \"" + prerequisite
                            + "\"");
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
        pr50Capture(SourceCompleteness.COMPLETE, List.of("SOMETHING_LEFT_OUT", "FILE_TOO_LARGE"));

        prepare(job, pr50ErrorHandling(List.of(searched(PR50_HEAD)), UnaryOperator.identity()))
                .record(job);

        assertWithheld(
                CandidateRefusal.SOURCE_UNAVAILABLE,
                "The result names " + DIFF.value() + " as consulted, but its capture left part of it out"
                        + " (SOMETHING_LEFT_OUT, FILE_TOO_LARGE), so it cannot show that something is absent");
        assertThat(gapsOf(DIFF)).containsExactlyInAnyOrder("something_left_out", "file_too_large");
    }

    /** A code that is no constant can hold stored text, so it must not become a label. */
    @Test
    void shouldCountAGapUnderOtherWhenItsCodeIsNoConstant() {
        pr50Capture(SourceCompleteness.COMPLETE, List.of("src/secret.txt"));

        prepare(job, pr50ErrorHandling(List.of(searched(PR50_HEAD)), UnaryOperator.identity()))
                .record(job);

        assertThat(gapsOf(DIFF)).containsExactly("other");
    }

    @Test
    void shouldWithholdAClaimAboutTheCheckoutWhenTheCaptureLeftFilesOutOfIt() {
        pr50Capture(SourceCompleteness.PARTIAL);

        prepare(job, pr50ErrorHandling(List.of(searched(PR50_HEAD)), UnaryOperator.identity()))
                .record(job);

        assertWithheld(
                CandidateRefusal.SOURCE_UNAVAILABLE,
                NAMED + ", but the capture does not hold the whole checkout (submodule_excluded),"
                        + " so no search can show that");
        assertThat(gapsOf(TREE)).containsExactly("submodule_excluded");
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

    private static final SourceKind TEAM_ELEMENTS = new SourceKind("team.work.elements");
    private static final SourceKind TEAM_SUPPORTING = new SourceKind("team.work.supporting");
    private static final SourceKind DOCUMENT = new SourceKind("docs.document.core");
    /** What the live Design capture of drill-design-labels left out (FIGMA-DESIGN, JAR b517a490e7). */
    private static final List<String> DESIGN_LIMITS = List.of("HIDDEN", "IMAGE", "PROTOTYPE");

    /** One source captured whole, or with {@code limitations} left out; the verifier passes every citation. */
    private void captureOf(SourceKind source, List<String> limitations) {
        captureOf(manifestOf(
                source, limitations.isEmpty() ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL, limitations));
    }

    /** The board's elements and its supporting files, each captured whole or with its limitations left out. */
    private void captureOfBoard(List<String> elements, List<String> supporting) {
        var both = manifestOf(TEAM_ELEMENTS, SourceCompleteness.COMPLETE, List.of());
        var captures = new ArrayList<SourceCapture>();
        for (var source : List.of(TEAM_ELEMENTS, TEAM_SUPPORTING)) {
            var limitations = source.equals(TEAM_ELEMENTS) ? elements : supporting;
            captures.add(manifestOf(
                            source,
                            limitations.isEmpty() ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL,
                            limitations)
                    .sources()
                    .getFirst());
        }
        captureOf(new JobFolderIndex(
                both.contractVersion(),
                both.catalogDigest(),
                both.itemKind(),
                both.capturedAt(),
                captures,
                both.refusals(),
                both.files(),
                both.citableTexts()));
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
                new SourceContractVersion("3.2.0"),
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

    /** A team practice with no special definition: it reads the team's elements, as drill-design-labels does. */
    private void teamPractice() {
        itemPractice(TeamBoardDescriptor.BOARD, DefinitionTestFixtures.teamBoard());
    }

    /** The team board practice, also reading the team's supporting files. */
    private void teamPracticeWithSupporting() {
        itemPracticeWith(TeamBoardDescriptor.BOARD, DefinitionTestFixtures.teamBoard(), TEAM_SUPPORTING);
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

    /**
     * A Not met on a journey map that says the Environmental Impact row names no impact, searched over the board's
     * text. The summary is also the problem's explanation; each test names the unread kinds there and in the boundary,
     * or leaves them out.
     */
    private AdmissionRequestDTO missingImpact(String summary, String boundary) {
        return boardNotMet(summary, """
                {"type":"duty","criterionQuote":"at least one specifically described impact","event":0,
                 "explanation":"The row holds a heading only"}""", """
                {"search":{"consulted":["team.work.elements"],"lookedFor":"an environmental impact entry",
                 "boundary":"%s"}}""".formatted(boundary));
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
               "citations":[{"sourceKind":"team.work.elements","sourcePath":"inputs/context/snapshot/main.txt",
                 "path":"context/snapshot/main.txt","startLine":4,"endLine":4,
                 "quote":"Row 6, column 1: Environmental Impact"}],
               "basis":%s}],
             "evidence":%s,
             "coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],
               "complete":true}}
            """.formatted(summary, summary, basis, evidence));
        return submitted(candidate);
    }

    @Test
    void shouldAdmitAnAbsenceOverABoardWhoseImagesItNamesAsTheLimit() {
        teamPractice();
        captureOf(TEAM_ELEMENTS, List.of("IMAGE", "WIDGET"));
        var request = missingImpact(
                "Among the text on the board, no environmental impact is named; images and widgets were not read",
                "the text on the board; 2 images and 1 widget were not read");

        assertThat(service.check(job, request)).isEmpty();
        prepare(job, request).record(job);

        verify(membership, never()).withhold(anyLong(), any(), any(), any());
        assertThat(staged)
                .singleElement()
                .satisfies(result -> assertThat(result.outcome()).isEqualTo(ResultOutcome.NOT_MET));
    }

    private static final String DUTY = """
            {"type":"duty","criterionQuote":"at least one specifically described impact","event":0,
             "explanation":"The row holds a heading only"}""";
    private static final String INTRODUCED = """
            {"type":"introduced","head":0,"explanation":"The row names a feeling where the criteria ask for an impact"}""";

    /** A duty that the board lacks is an absence: over unread images it needs a search whose boundary names them. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "No environmental impact is named",
                "Among the text on the board, no environmental impact is named; images were not read"
            })
    void shouldOfferACorrectionForADutyThatTheBoardLacksWithoutASearch(String summary) {
        teamPractice();
        captureOf(TEAM_ELEMENTS, List.of("IMAGE"));
        var request = boardNotMet(summary, DUTY, "{}");

        assertThat(service.check(job, request)).singleElement().satisfies(refused -> {
            assertThat(refused.reason()).isEqualTo(CandidateRefusal.ABSENCE_UNBOUNDED);
            assertThat(refused.message())
                    .isEqualTo(
                            "The result says that what team.work.elements shows lacks what a duty of the criteria asks for, but"
                                    + " its capture did not read images, and the result names no search of it whose boundary"
                                    + " names them");
        });
    }

    @Test
    void shouldAdmitADutyThatTheBoardLacksWhenItsSearchNamesTheImagesItDidNotRead() {
        teamPractice();
        captureOf(TEAM_ELEMENTS, List.of("IMAGE"));
        var request = boardNotMet(
                "Among the text on the board, no environmental impact is named; images were not read", DUTY, """
                {"search":{"consulted":["team.work.elements"],"lookedFor":"an environmental impact entry",
                 "boundary":"the text on the board; images were not read"}}""");

        assertThat(service.check(job, request)).isEmpty();
        prepare(job, request).record(job);

        verify(membership, never()).withhold(anyLong(), any(), any(), any());
        assertThat(staged)
                .singleElement()
                .satisfies(result -> assertThat(result.outcome()).isEqualTo(ResultOutcome.NOT_MET));
    }

    /**
     * A drawing, a hidden, excluded or other node, or a note over a table in no one cell can hold what the duty asks
     * for, so no wording makes it true.
     */
    @ParameterizedTest
    @ValueSource(strings = {"DRAWING", "HIDDEN", "EXCLUDED", "NOT_CAPTURED", "NOT_PLACED"})
    void shouldWithholdADutyThatTheBoardLacksWhenItsCaptureLeftOutMoreThanUnreadContent(String code) {
        teamPractice();
        captureOf(TEAM_ELEMENTS, List.of("IMAGE", code));
        var request = boardNotMet(
                "Among the text on the board, no environmental impact is named; images were not read", DUTY, "{}");

        assertThat(service.check(job, request)).isEmpty();
        prepare(job, request).record(job);

        assertWithheldAs(
                CandidateRefusal.SOURCE_UNAVAILABLE,
                "The result says that what team.work.elements shows lacks what a duty of the criteria asks for, but its capture"
                        + " left part of it out");
    }

    /** A problem with what the board holds speaks only for the lines it cites, as on any other work. */
    @ParameterizedTest
    @ValueSource(strings = {"IMAGE", "DRAWING", "HIDDEN"})
    void shouldAdmitAProblemWithWhatTheBoardHoldsWhateverItsCaptureLeftOut(String code) {
        teamPractice();
        captureOf(TEAM_ELEMENTS, List.of(code));
        var request = boardNotMet("The Environmental Impact row names a feeling", INTRODUCED, "{}");

        assertThat(service.check(job, request)).isEmpty();
        prepare(job, request).record(job);

        verify(membership, never()).withhold(anyLong(), any(), any(), any());
        assertThat(staged)
                .singleElement()
                .satisfies(result -> assertThat(result.outcome()).isEqualTo(ResultOutcome.NOT_MET));
    }

    @Test
    void shouldRequireABoundedSearchOfUncitedSupportingImages() {
        teamPracticeWithSupporting();
        captureOfBoard(List.of(), List.of("IMAGE"));
        var request = boardNotMet("No environmental impact is named", DUTY, "{}");

        assertThat(service.check(job, request)).singleElement().satisfies(refused -> {
            assertThat(refused.reason()).isEqualTo(CandidateRefusal.ABSENCE_UNBOUNDED);
            assertThat(refused.message()).contains("team.work.supporting", "part of the work", "images");
        });

        var bounded = boardNotMet("No environmental impact is named in the text. Images were not read.", DUTY, """
                {"search":{"consulted":["team.work.supporting"],"lookedFor":"an environmental impact entry",
                 "boundary":"the supporting text, excluding images"}}""");
        assertThat(service.check(job, bounded)).isEmpty();
        prepare(job, bounded).record(job);
        assertThat(staged).extracting(ResultCandidate::outcome).containsExactly(ResultOutcome.NOT_MET);
    }

    @Test
    void shouldIgnoreAnUncitedSupportingSourceThatOnlyAnotherPracticeReads() {
        teamPractice();
        captureOfBoard(List.of(), List.of("IMAGE"));

        prepare(job, boardNotMet("No environmental impact is named", DUTY, "{}"))
                .record(job);

        assertThat(staged).extracting(ResultCandidate::outcome).containsExactly(ResultOutcome.NOT_MET);
    }

    @ParameterizedTest
    @EnumSource(
            value = ResultOutcome.class,
            names = {"MET", "NOT_MET"})
    void shouldAdmitAMetOrAnIntroducedProblemDespiteUncitedSupportingImages(ResultOutcome outcome) {
        teamPracticeWithSupporting();
        captureOfBoard(List.of(), List.of("IMAGE"));
        var request = boardNotMet("The row names a feeling", INTRODUCED, "{}");
        absenceOutcome((ObjectNode) request.results().getFirst().candidate(), outcome);

        prepare(job, request).record(job);

        assertThat(staged).extracting(ResultCandidate::outcome).containsExactly(outcome);
    }

    private AdmissionRequestDTO missingPlan(SourceKind cited, boolean searched) {
        var candidate = (ObjectNode) mapper.readTree("""
            {"outcome":"NOT_MET","summary":"No test plan is given",
             "explanation":"The discussion covers the change.","citations":[],
             "problems":[{"severity":"MINOR","summary":"The test plan is missing",
               "explanation":"The discussion omits the test plan.",
               "citations":[{"sourceKind":"%s","sourcePath":"inputs/context/text.txt","path":"context/text.txt",
                 "startLine":1,"endLine":1,"quote":"Update the labels"}],
               "basis":{"type":"duty","criterionQuote":"Give a test plan","event":0,
                 "explanation":"The change needs a test plan."}}],
             "evidence":{},
             "coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """.formatted(cited.value()));
        if (searched)
            candidate
                    .putObject("evidence")
                    .putObject("search")
                    .put("lookedFor", "a test plan")
                    .put("boundary", "the captured messages")
                    .putArray("consulted")
                    .add(cited.value());
        return submitted(candidate);
    }

    @ParameterizedTest
    @CsvSource({
        "scm.pull_request, scm.pull-request.comments, DISCUSSION_NOT_READ_WHOLE, false",
        "scm.pull_request, scm.pull-request.comments, DISCUSSION_NOT_READ_WHOLE, true",
        "scm.pull_request, scm.pull-request.comments, WORDS_LEFT_OUT, false",
        "scm.pull_request, scm.pull-request.comments, WORDS_LEFT_OUT, true",
        "scm.issue, scm.issue.comments, COMMENTS_NOT_READ_WHOLE, false",
        "scm.issue, scm.issue.comments, COMMENTS_NOT_READ_WHOLE, true",
        "chat.thread, slack.conversation.thread, '', false",
        "chat.thread, slack.conversation.thread, '', true"
    })
    void shouldWithholdADutyOverATruncatedDiscussion(String item, String source, String gap, boolean searched) {
        var kind = new ItemKind(item);
        var discussion = new SourceKind(source);
        var definition = DefinitionTestFixtures.definition(kind, "Test plan", "Give a test plan", null);
        if (discussion.equals(recordOf(kind))) itemPractice(kind, definition);
        else itemPracticeWith(kind, definition, discussion);
        captureOf(manifestOf(discussion, SourceCompleteness.PARTIAL, gap.isEmpty() ? List.of() : List.of(gap)));

        prepare(job, missingPlan(discussion, searched)).record(job);

        assertWithheldAs(CandidateRefusal.SOURCE_UNAVAILABLE, source);
    }

    /** A duty speaks for the discussion the practice reads, even when it cites only the record. */
    @ParameterizedTest
    @CsvSource({
        "scm.pull_request, scm.pull-request.diff, CHANGED_FILE_NOT_CAPTURED, true",
        "scm.pull_request, scm.pull-request.comments, DISCUSSION_NOT_READ_WHOLE, true",
        "scm.pull_request, scm.review-threads, DISCUSSION_NOT_READ_WHOLE, true",
        "scm.pull_request, scm.general-review-comments, DISCUSSION_NOT_READ_WHOLE, true",
        "scm.pull_request, scm.general-review-comments, WORDS_LEFT_OUT, true",
        "scm.pull_request, scm.pull-request.checks, CHECK_RUNS_NOT_OBSERVED, false",
        "scm.pull_request, scm.linked-work-items, LINKED_WORK_NOT_READ, false",
        "scm.pull_request_review, scm.pull-request.comments, DISCUSSION_NOT_READ_WHOLE, true",
        "scm.pull_request_review, scm.review-threads, DISCUSSION_NOT_READ_WHOLE, true",
        "scm.pull_request_review, scm.general-review-comments, DISCUSSION_NOT_READ_WHOLE, true",
        "scm.issue, scm.issue.comments, COMMENT_COUNT_UNKNOWN, true",
        "scm.issue, scm.issue.comments, COMMENTS_NOT_READ_WHOLE, true",
        "scm.issue, scm.issue.comments, WORDS_LEFT_OUT, true"
    })
    void shouldCheckOnlyTheItemsOwnUncitedSources(String item, String source, String gap, boolean withheld) {
        var kind = new ItemKind(item);
        var extra = new SourceKind(source);
        itemPracticeWith(kind, DefinitionTestFixtures.definition(kind, "Test plan", "Give a test plan", null), extra);
        var record = recordOf(kind);
        captureOfSources(kind, record, List.of(), extra, List.of(gap));

        prepare(job, missingPlan(record, false)).record(job);

        if (withheld) assertWithheldAs(CandidateRefusal.SOURCE_UNAVAILABLE, source);
        else assertThat(staged).extracting(ResultCandidate::outcome).containsExactly(ResultOutcome.NOT_MET);
    }

    /** Every practice's inputs carry the record, so a duty speaks for it even when the practice reads only the diff. */
    @Test
    void shouldWithholdADutyOverAPartialRecordThatThePracticeDoesNotDeclare() {
        var kind = new ItemKind("scm.pull_request");
        var diff = new SourceKind("scm.pull-request.diff");
        var definition = DefinitionTestFixtures.definition();
        itemPractice(
                kind,
                new PracticeDefinition(
                        definition.name(),
                        definition.reviewOn(),
                        definition.appliesWhen(),
                        definition.about(),
                        new PracticeReads(
                                definition.reads().contract(),
                                List.of(new PracticeReadSource(diff, ReadNeed.REQUIRED))),
                        definition.reviewedBy(),
                        definition.criteria(),
                        definition.script(),
                        definition.scan(),
                        definition.lineNotes(),
                        definition.guidance(),
                        null));
        captureOfSources(kind, recordOf(kind), List.of("RETAINED_BODY_UNKNOWN"), diff, List.of());

        var request = missingPlan(diff, false);
        var prepared = prepare(job, request);
        assertThat(meters.find(PracticeMetrics.RESULT_SOURCE_GAPS).counters()).isEmpty();
        prepared.record(job);

        assertWithheldAs(CandidateRefusal.SOURCE_UNAVAILABLE, "scm.pull-request.core");
        assertThat(meters.get(PracticeMetrics.RESULT_SOURCE_GAPS)
                        .tags(
                                "item",
                                kind.value(),
                                "source",
                                "scm.pull-request.core",
                                "gap",
                                "retained_body_unknown",
                                "declared",
                                "false")
                        .counter()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void shouldCountNoGapWhenTheAttemptRollsBack() {
        pr50Capture(SourceCompleteness.COMPLETE, List.of("CHANGED_FILE_NOT_CAPTURED"));
        var prepared = prepare(job, pr50ErrorHandling(List.of(searched(PR50_HEAD)), UnaryOperator.identity()));

        TransactionSynchronizationManager.initSynchronization();
        try {
            prepared.record(job);
            assertWithheldAs(CandidateRefusal.SOURCE_UNAVAILABLE, "CHANGED_FILE_NOT_CAPTURED");
            assertThat(gapsOf(DIFF)).isEmpty();
            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
            assertThat(gapsOf(DIFF)).isEmpty();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    /** A trial runs for the team that writes a practice, so a result it withholds costs nobody feedback. */
    @Test
    void shouldNotCountTheGapOfATrial() {
        pr50Capture(SourceCompleteness.COMPLETE, List.of("CHANGED_FILE_NOT_CAPTURED"));
        var review = RuntimeReviewTestData.review(ReviewKind.ITEM, RuntimeReviewTestData.assignment(5L, null));
        when(assignments.review(job))
                .thenReturn(new ReviewSnapshot(
                        review.id(),
                        review.workspaceId(),
                        review.item(),
                        ReviewKind.TRIAL,
                        review.version(),
                        ReviewOrigin.TRIAL,
                        review.rolloutRevision(),
                        review.practices()));

        prepare(job, pr50ErrorHandling(List.of(searched(PR50_HEAD)), UnaryOperator.identity()))
                .record(job);

        assertWithheldAs(CandidateRefusal.SOURCE_UNAVAILABLE, "CHANGED_FILE_NOT_CAPTURED");
        assertThat(gapsOf(DIFF)).isEmpty();
    }

    /** The gap labels counted for one source, each of them once. */
    private List<String> gapsOf(SourceKind source) {
        var counters = meters.find(PracticeMetrics.RESULT_SOURCE_GAPS)
                .tag("source", source.value())
                .counters();
        assertThat(counters).allSatisfy(counter -> assertThat(counter.count()).isEqualTo(1));
        return counters.stream()
                .map(counter -> Objects.requireNonNull(counter.getId().getTag("gap")))
                .toList();
    }

    private SourceKind recordOf(ItemKind kind) {
        return items.descriptorFor(kind).orElseThrow().evidence().recordSource();
    }

    /** A capture of two sources of the item, each complete unless it names limitations. */
    private void captureOfSources(
            ItemKind kind, SourceKind first, List<String> firstGaps, SourceKind second, List<String> secondGaps) {
        var one = manifestOf(
                first, firstGaps.isEmpty() ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL, firstGaps);
        var two = manifestOf(
                second, secondGaps.isEmpty() ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL, secondGaps);
        captureOf(new JobFolderIndex(
                one.contractVersion(),
                one.catalogDigest(),
                kind.value(),
                one.capturedAt(),
                List.of(one.sources().getFirst(), two.sources().getFirst()),
                List.of(),
                List.of(),
                List.of()));
    }

    /** A duty cites the board and its supporting file: only the one whose capture is partial needs a search. */
    @Test
    void shouldAskForASearchOnlyOfTheCitedSourceWhoseCaptureIsPartial() {
        teamPracticeWithSupporting();
        captureOfBoard(List.of(), List.of("IMAGE"));
        var request = boardNotMet("No environmental impact is named", DUTY, "{}");
        var problem = (ObjectNode)
                request.results().getFirst().candidate().path("problems").get(0);
        ((ArrayNode) problem.path("citations"))
                .addObject()
                .put("sourceKind", TEAM_SUPPORTING.value())
                .put("sourcePath", "inputs/context/supporting/brief.txt")
                .put("path", "context/supporting/brief.txt")
                .put("startLine", 1)
                .put("endLine", 1)
                .put("quote", "Brief: the station serves the whole street");

        assertThat(service.check(job, request)).singleElement().satisfies(refused -> {
            assertThat(refused.reason()).isEqualTo(CandidateRefusal.ABSENCE_UNBOUNDED);
            assertThat(refused.message()).startsWith("The result says that what team.work.supporting shows lacks");
        });
    }

    /** A practice that does not declare the board never read it, so no search can bound its partial capture. */
    @Test
    void shouldWithholdADutyOverAPartialBoardThatThePracticeDoesNotDeclare() {
        var definition = DefinitionTestFixtures.teamBoard();
        itemPractice(
                TeamBoardDescriptor.BOARD,
                new PracticeDefinition(
                        definition.name(),
                        definition.reviewOn(),
                        definition.appliesWhen(),
                        definition.about(),
                        new PracticeReads(
                                definition.reads().contract(),
                                List.of(new PracticeReadSource(TEAM_SUPPORTING, ReadNeed.REQUIRED))),
                        definition.reviewedBy(),
                        definition.criteria(),
                        definition.script(),
                        definition.scan(),
                        definition.lineNotes(),
                        definition.guidance(),
                        null));
        captureOfBoard(List.of("IMAGE"), List.of());
        var request = boardNotMet("No environmental impact is named", DUTY, "{}");
        var problem = (ObjectNode)
                request.results().getFirst().candidate().path("problems").get(0);
        problem.putArray("citations")
                .addObject()
                .put("sourceKind", TEAM_SUPPORTING.value())
                .put("sourcePath", "inputs/context/supporting/brief.txt")
                .put("path", "context/supporting/brief.txt")
                .put("startLine", 1)
                .put("endLine", 1)
                .put("quote", "Brief: the station serves the whole street");

        prepare(job, request).record(job);

        assertWithheldAs(CandidateRefusal.SOURCE_UNAVAILABLE, "team.work.elements");
    }

    /** A search of another source does not bound the duty's claim about the board. */
    @Test
    void shouldAskForASearchOfTheBoardWhenTheResultSearchedOnlyAnotherSource() {
        teamPracticeWithSupporting();
        captureOfBoard(List.of("IMAGE"), List.of());
        var request = boardNotMet(
                "Among the text on the board, no environmental impact is named; images were not read", DUTY, """
                {"search":{"consulted":["team.work.supporting"],"lookedFor":"an environmental impact entry",
                 "boundary":"the supporting files; images were not read"}}""");

        assertThat(service.check(job, request)).singleElement().satisfies(refused -> {
            assertThat(refused.reason()).isEqualTo(CandidateRefusal.ABSENCE_UNBOUNDED);
            assertThat(refused.message())
                    .startsWith("The result says that what team.work.elements shows lacks")
                    .endsWith("the result names no search of it whose boundary names them");
        });
    }

    /** Each place must name each kind: the boundary for admission, the reader's text for the team. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "No environmental impact is named | the text on the board; images were not read | images",
                "Among the text, no environmental impact is named; images were not read | the text on the board"
                        + " | images",
                "Among the text, no environmental impact is named; images were not read"
                        + " | the text on the board; images were not read | widgets",
                "Among the text, no environmental impact is named; images were not read"
                        + " | the text on the board; images were not read | embeds"
            })
    void shouldOfferACorrectionForAnAbsenceOverUnreadContentThatItDoesNotName(
            String summary, String boundary, String unnamed) {
        teamPractice();
        captureOf(
                TEAM_ELEMENTS,
                switch (unnamed) {
                    case "widgets" -> List.of("IMAGE", "WIDGET");
                    case "embeds" -> List.of("IMAGE", "EMBED");
                    default -> List.of("IMAGE");
                });
        var request = missingImpact(summary, boundary);

        assertThat(service.check(job, request)).singleElement().satisfies(refused -> {
            assertThat(refused.reason()).isEqualTo(CandidateRefusal.ABSENCE_UNBOUNDED);
            assertThat(refused.message())
                    .isEqualTo("The result names team.work.elements as consulted, but its capture did not read "
                            + unnamed + ", and the result does not name them as the limit of what it says is absent");
        });
        prepare(job, request).record(job);
        assertWithheldAs(CandidateRefusal.ABSENCE_UNBOUNDED, "did not read " + unnamed);
    }

    /** A drawing can be the arrow that a claim calls absent, and a hidden layer can hold any text. */
    @ParameterizedTest
    @ValueSource(strings = {"DRAWING", "HIDDEN", "NOT_CAPTURED"})
    void shouldWithholdAnAbsenceOverABoardThatLeftOutMoreThanUnreadContent(String code) {
        teamPractice();
        captureOf(TEAM_ELEMENTS, List.of("IMAGE", code));
        var request = missingImpact(
                "Among the text, no environmental impact is named; images were not read",
                "the text on the board; images were not read");

        assertThat(service.check(job, request)).isEmpty();
        prepare(job, request).record(job);
        assertWithheldAs(
                CandidateRefusal.SOURCE_UNAVAILABLE,
                "The result names team.work.elements as consulted, but its capture left part of it out");
    }

    /** A warrant speaks for the whole work, so it cannot bound itself to the text even when it names the images. */
    @Test
    void shouldWithholdAnInapplicabilityWarrantOverABoardWithUnreadImages() {
        teamPractice();
        captureOf(TEAM_ELEMENTS, List.of("IMAGE"));
        var request = missingImpact(
                "Among the text, the map has no impact rows; images were not read",
                "the text on the board; images were not read");
        var candidate =
                absenceOutcome((ObjectNode) request.results().getFirst().candidate(), ResultOutcome.DOES_NOT_APPLY);
        ((ObjectNode) candidate.path("evidence").path("inapplicability"))
                .put("ruledOutBy", "Among the text on the board, no row is an impact row; images were not read")
                .putArray("consulted")
                .add(TEAM_ELEMENTS.value());

        prepare(job, request).record(job);
        assertWithheldAs(
                CandidateRefusal.SOURCE_UNAVAILABLE,
                "The result names team.work.elements as consulted, but its capture left part of it out");
    }

    @Test
    void shouldAdmitAUniversalMetOverTheTextThatNamesTheImagesItDidNotRead() {
        var bounded = universalMet(
                TEAM_ELEMENTS, "Every phase among the text on the board has a user action; images were not read");
        var unbounded = universalMet(TEAM_ELEMENTS, "Every phase has a user action");
        var images = CapturedEvidence.of(manifestOf(TEAM_ELEMENTS, SourceCompleteness.PARTIAL, List.of("IMAGE")));
        var drawings =
                CapturedEvidence.of(manifestOf(TEAM_ELEMENTS, SourceCompleteness.PARTIAL, List.of("IMAGE", "DRAWING")));

        assertThat(AnswerCheck.incompleteCapture(bounded, images)).isNull();
        assertThat(AnswerCheck.incompleteCapture(unbounded, images)).contains("team.work.elements left out IMAGE");
        assertThat(AnswerCheck.incompleteCapture(bounded, drawings))
                .contains("team.work.elements left out IMAGE, DRAWING");
    }

    /** A live candidate exactly as the runner submitted it. */
    private ObjectNode live(String reviewId) {
        try (var in =
                Objects.requireNonNull(getClass().getResourceAsStream("/agent/live-met-on-incomplete-capture.json"))) {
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

    @ParameterizedTest
    @ValueSource(
            strings = {
                "e79c4683-c91d-45d3-8cd6-382e9c4664d6",
                "0c7c78eb-702f-4709-be22-91fcca7bb32d",
                "3b98c377-594a-4555-93a8-c19152d91ded",
                "210843f3-7b53-4fb4-9735-e5426680946c",
                "74c6214f-2abd-4931-86d2-8fe9dbf95708"
            })
    void shouldWithholdALiveUniversalMetWhenItsCaptureLeftPartOfTheDesignOut(String reviewId) {
        teamPractice();
        captureOf(TEAM_ELEMENTS, DESIGN_LIMITS);
        var request = submitted(live(reviewId));

        assertThat(service.check(job, request))
                .extracting(ReviewOutputService.Refused::reason)
                .containsExactly(CandidateRefusal.MET_ON_INCOMPLETE_CAPTURE);
        verifyNoInteractions(membership, results);
        prepare(job, request).record(job);

        assertWithheldAs(
                CandidateRefusal.MET_ON_INCOMPLETE_CAPTURE, "team.work.elements left out HIDDEN, IMAGE, PROTOTYPE.");
    }

    @Test
    void shouldAdmitTheCorrectedCouldNotDetermineOnTheSameIncompleteCapture() {
        teamPractice();
        captureOf(TEAM_ELEMENTS, DESIGN_LIMITS);
        var corrected = live("e79c4683-c91d-45d3-8cd6-382e9c4664d6");
        corrected
                .put("outcome", "COULD_NOT_DETERMINE")
                .put("summary", "The capture does not show whether every interactive element has a text label")
                .put(
                        "explanation",
                        "The Button carries the label Borrow, but the capture left hidden layers, images and"
                                + " prototypes out.");
        corrected.remove("example");
        corrected
                .putArray("citations")
                .addObject()
                .put("sourceKind", TEAM_ELEMENTS.value())
                .put("sourcePath", "inputs/context/snapshot/main.txt")
                .put("path", "context/snapshot/main.txt")
                .put("startLine", 8)
                .put("endLine", 8)
                .put("quote", "Button");
        ((ObjectNode) corrected.path("evidence"))
                .putArray("openQuestions")
                .addObject()
                .put("openQuestion", "Does a hidden layer, image or prototype hold an unlabelled control?")
                .put("wouldSettleIt", "A capture of the design with no limitation");
        var request = submitted(corrected);

        assertThat(service.check(job, request)).isEmpty();
        prepare(job, request).record(job);

        verify(membership, never()).withhold(anyLong(), any(), any(), any());
        assertThat(staged)
                .singleElement()
                .satisfies(result -> assertThat(result.outcome()).isEqualTo(ResultOutcome.COULD_NOT_DETERMINE));
    }

    /** What the runner states itself when its reviews of a team's work came to three different outcomes. */
    @Test
    void shouldAdmitTheRunnersOwnResultForReviewsThatDisagreed() throws IOException {
        teamPractice();
        captureOf(TEAM_ELEMENTS, DESIGN_LIMITS);
        var unsettled = live("e79c4683-c91d-45d3-8cd6-382e9c4664d6");
        unsettled
                .put("outcome", "COULD_NOT_DETERMINE")
                .put("summary", runnerText("summary"))
                .put("explanation", runnerText("explanation"));
        unsettled.remove("example");
        ((ArrayNode) unsettled.path("citations")).remove(1);
        unsettled
                .putObject("evidence")
                .putArray("openQuestions")
                .addObject()
                .put("openQuestion", runnerText("openQuestion"))
                .put("wouldSettleIt", runnerText("wouldSettleIt"));
        var request = submitted(unsettled);

        assertThat(service.check(job, request)).isEmpty();
        prepare(job, request).record(job);

        verify(membership, never()).withhold(anyLong(), any(), any(), any());
        assertThat(staged)
                .singleElement()
                .satisfies(result -> assertThat(result.outcome()).isEqualTo(ResultOutcome.COULD_NOT_DETERMINE));
    }

    /** A text of `PASSES_UNSETTLED` in the runner. */
    private static String runnerText(String key) throws IOException {
        var text = Pattern.compile("\\b" + key + ":\\s*\"([^\"]+)\"")
                .matcher(Files.readString(Path.of("src/main/resources/agent/pi-review-passes.ts")));
        assertThat(text.find()).as(key).isTrue();
        return text.group(1);
    }

    /**
     * The default holds for a practice with no special definition. The words decide: a universal ("every", "only", "the
     * one", "fully") or an absence ("no", "nobody", "free of") speaks for the whole capture; a claim about the cited
     * element does not. Every word counts, also in a statement of what the review did not examine. Emphasis, inline
     * code and a hyphen do not hide a marker; only "no-op" and "all-in-…" are no markers. A typographic apostrophe reads
     * as a plain one. The refusal names the marker and quotes its segment. {@code -} marks a Met that is admitted.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '"',
            value = {
                "The Borrow button carries the visible label Borrow | - | -",
                "Every interactive element has a visible text label | Every"
                        + " | Every interactive element has a visible text label",
                "The design's one interactive element is labelled | 's one"
                        + " | The design's one interactive element is labelled",
                "No interactive element lacks a text label | No | No interactive element lacks a text label",
                "The label Clear names is present on the button | - | -",
                "The review did not examine any hidden layer | any | The review did not examine any hidden layer",
                "Every control has a label, which was not examined for the hidden layers | Every"
                        + " | Every control has a label",
                "All tests pass, not that the review ran them | All | All tests pass",
                "`all` buttons are labelled | all | `all` buttons are labelled",
                "_every_ button is labelled | every | _every_ button is labelled",
                "The buttons are fully-labelled | fully | The buttons are fully-labelled",
                "The step is a no-op on the all-in-one layout | - | -",
                "The review did not inspect the footer, every other button is labelled | every"
                        + " | every other button is labelled",
                "Without searching, no element lacks a label | Without | Without searching",
                "The review did not inspect the footer and every other button is labelled | every"
                        + " | every other button is labelled",
                "The review did not inspect the footer so every button is fine | every | every button is fine",
                "The review could not examine hidden layers and each is labelled | each | each is labelled",
                "The review didn’t establish every file | every | The review didn't establish every file",
                "The button is free-standing and labelled | - | -",
                "The form is completely labelled | completely | The form is completely labelled",
                "The screens are fully labelled | fully | The screens are fully labelled",
                "The layout is entirely consistent | entirely | The layout is entirely consistent",
                "The label shows anywhere the button appears | anywhere | The label shows anywhere the button appears",
                "Everyone can read the label | Everyone | Everyone can read the label",
                "Anybody can read the label | Anybody | Anybody can read the label",
                "Nobody misses the label | Nobody | Nobody misses the label",
                "Zero controls are unlabelled | Zero | Zero controls are unlabelled",
                "The design is free of unlabelled controls | free of | The design is free of unlabelled controls"
            })
    void shouldDecideByItsOwnWordsWhetherAMetSpeaksForTheWholeCapture(String summary, String marker, String clause) {
        captureOf(DOCUMENT, List.of("HIDDEN"));
        var request = submission("clear-names", "docs:one");
        ((ObjectNode) request.results().getFirst().candidate())
                .put("summary", summary)
                .put("explanation", "The button on line 1 reads Clear names.");

        prepare(job, request).record(job);

        if (marker.equals("-")) {
            verify(membership, never()).withhold(anyLong(), any(), any(), any());
            assertThat(staged)
                    .singleElement()
                    .satisfies(result -> assertThat(result.outcome()).isEqualTo(ResultOutcome.MET));
        } else {
            assertWithheldAs(
                    CandidateRefusal.MET_ON_INCOMPLETE_CAPTURE,
                    "The Met says \"" + marker + "\" in \"" + clause + "\", which speaks for all of what it judges");
            assertWithheldAs(CandidateRefusal.MET_ON_INCOMPLETE_CAPTURE, "docs.document.core left out HIDDEN.");
        }
    }

    @Test
    void shouldQuoteAboutAHundredAndTwentyCharactersOfALongSegmentCutOnlyBetweenWords() {
        // No comma or joining word: each of those starts a new segment, and a short segment is quoted whole.
        var segment = "The design shows its primary navigation at the top of the screen where the header of each screen"
                + " carries a visible text label that matches what it does for the people who use the app every day"
                + " on small phones";

        var claim = Objects.requireNonNull(WholeScopeClaims.claim(segment));

        assertThat(claim.marker()).isEqualTo("each");
        assertThat(claim.clause()).contains("each screen").startsWith("…").endsWith("…");
        assertThat(claim.clause().length()).isLessThanOrEqualTo(WholeScopeClaims.QUOTED + 2);
        var words = claim.clause().substring(1, claim.clause().length() - 1);
        assertThat(" " + segment + " ").contains(" " + words + " ");
    }

    @Test
    void shouldNeverCutASurrogatePairWhenNoWhitespaceIsNearTheCut() {
        var emoji = new String(Character.toChars(0x1F600));
        var segment = emoji.repeat(60) + " every control " + emoji.repeat(60);

        var claim = Objects.requireNonNull(WholeScopeClaims.claim(segment));

        assertThat(claim.clause()).isEqualTo("…every control…");
    }

    @Test
    void shouldRecordTheVerifiersRefusalFirstForAUniversalMetWithAFabricatedQuoteOnAPartialCapture() {
        captureOf(DOCUMENT, List.of("HIDDEN"));
        doThrow(new CandidateEvidenceVerifier.Unverified(
                        CandidateRefusal.QUOTE_UNVERIFIED, "The cited lines do not hold the quote", null))
                .when(verifier)
                .verifyCandidate(eq(attemptEvidence), any(), any(), any(), any());
        var request = submission("clear-names", "docs:one");
        ((ObjectNode) request.results().getFirst().candidate())
                .put("summary", "Every interactive element has a visible text label");

        assertThat(service.check(job, request))
                .extracting(ReviewOutputService.Refused::reason)
                .containsExactly(CandidateRefusal.QUOTE_UNVERIFIED, CandidateRefusal.MET_ON_INCOMPLETE_CAPTURE);
        prepare(job, request).record(job);

        assertWithheldAs(CandidateRefusal.QUOTE_UNVERIFIED, "The cited lines do not hold the quote");
    }

    private Candidate universalMet(SourceKind source, String summary) {
        return CandidateParser.parse(mapper.readTree("""
            {"outcome":"MET","summary":"%s",
             "explanation":"The record on line 1 shows it.",
             "citations":[{"sourceKind":"%s","sourcePath":"context/record.md",
               "path":"record.md","startLine":1,"endLine":1,"quote":"Done"}],
             "evidence":{},"coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],
               "complete":true}}
            """.formatted(summary, source.value())));
    }

    /**
     * A partial or unknown capture counts even when it names no code: a truncated Slack thread and a cut list of checks
     * are partial without one. The message then says that the capture is partial, never "left out PARTIAL". Linked work
     * items are always partial, so a universal Met about them is refused and the correction bounds it.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "scm.linked-work-items | Every linked issue states its acceptance criteria | PARTIAL"
                        + " | the capture of scm.linked-work-items is partial.",
                "scm.linked-work-items | Every linked issue states its acceptance criteria | UNKNOWN"
                        + " | the capture of scm.linked-work-items is of unknown completeness.",
                "slack.conversation.thread | Every message is resolved | PARTIAL"
                        + " | the capture of slack.conversation.thread is partial.",
                "scm.pull-request.checks | All checks pass | PARTIAL | the capture of scm.pull-request.checks is partial."
            })
    void shouldRefuseAUniversalMetOnAPartialCaptureThatNamesNoCode(
            String source, String summary, SourceCompleteness completeness, String gap) {
        var kind = new SourceKind(source);

        var refused = AnswerCheck.incompleteCapture(
                universalMet(kind, summary), CapturedEvidence.of(manifestOf(kind, completeness, List.of())));

        assertThat(refused).contains(gap).doesNotContain("left out PARTIAL").doesNotContain("left out UNKNOWN");
        assertThat(AnswerCheck.incompleteCapture(
                        universalMet(kind, summary),
                        CapturedEvidence.of(manifestOf(kind, SourceCompleteness.COMPLETE, List.of()))))
                .as("a whole capture shows a universal")
                .isNull();
        assertThat(AnswerCheck.incompleteCapture(
                        universalMet(kind, "The record on line 1 is done"),
                        CapturedEvidence.of(manifestOf(kind, completeness, List.of()))))
                .as("a Met bounded to its citation")
                .isNull();
    }

    @Test
    void shouldNameTheCodesThatACaptureLeftOut() {
        var linked = new SourceKind("scm.linked-work-items");

        assertThat(AnswerCheck.incompleteCapture(
                        universalMet(linked, "Every linked issue states its acceptance criteria"),
                        CapturedEvidence.of(manifestOf(
                                linked, SourceCompleteness.PARTIAL, List.of("BODY_TRUNCATED", "BODY_TRUNCATED")))))
                .contains("scm.linked-work-items left out BODY_TRUNCATED.");
    }

    /**
     * A Met or a Not met that speaks for the whole of a source also speaks for the words that the capture left out of
     * it. A result about the messages it cites stays admitted, and another gap still leaves a Not met alone.
     */
    @Test
    void shouldRefuseAWholeScopeResultOverLeftOutWordsButAdmitOneAboutWhatItRead() {
        var comments = new SourceKind("scm.pull-request.comments");
        var wordsLeftOut =
                CapturedEvidence.of(manifestOf(comments, SourceCompleteness.PARTIAL, List.of(LeftOutWords.LIMITATION)));
        var truncated = CapturedEvidence.of(
                manifestOf(comments, SourceCompleteness.PARTIAL, List.of("DISCUSSION_NOT_READ_WHOLE")));
        String gap = "scm.pull-request.comments left out " + LeftOutWords.LIMITATION + ".";

        assertThat(AnswerCheck.incompleteCapture(universalMet(comments, "Every message is resolved"), wordsLeftOut))
                .startsWith("The Met says")
                .contains(gap);
        assertThat(AnswerCheck.incompleteCapture(notMet(comments, "No reply answers the question"), wordsLeftOut))
                .startsWith("The Not met says")
                .contains(gap);
        assertThat(AnswerCheck.incompleteCapture(universalMet(comments, "The record on line 1 is done"), wordsLeftOut))
                .as("a Met bounded to its citation")
                .isNull();
        assertThat(AnswerCheck.incompleteCapture(notMet(comments, "The question on line 1 is open"), wordsLeftOut))
                .as("a Not met bounded to its citation")
                .isNull();
        assertThat(AnswerCheck.incompleteCapture(notMet(comments, "No reply answers the question"), truncated))
                .as("a Not met over another gap")
                .isNull();
    }

    private Candidate notMet(SourceKind source, String summary) {
        return CandidateParser.parse(mapper.readTree("""
            {"outcome":"NOT_MET","summary":"%s",
             "explanation":"The record on line 1 shows it.","citations":[],
             "problems":[{"severity":"MAJOR","summary":"The question is open",
               "explanation":"The record on line 1 asks a question.",
               "citations":[{"sourceKind":"%s","sourcePath":"context/record.md",
                 "path":"record.md","startLine":1,"endLine":1,"quote":"Done"}],
               "basis":{"type":"introduced","head":0,"explanation":"The question is in this thread."},
               "nextStep":"Answer the question."}],
             "evidence":{},"coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],
               "complete":true}}
            """.formatted(summary, source.value())));
    }

    @Test
    void shouldOfferACorrectionForAnAbsenceThatNoSearchNamesOrWhoseMatchesTheResultLeavesUnexplained() {
        pr50Capture(SourceCompleteness.COMPLETE);
        var unsearched = pr50ErrorHandling(
                List.of(searched(PR50_HEAD, "(?i)zzz_absent_marker")),
                candidate -> absenceOutcome(candidate, ResultOutcome.MET));
        var unexplained = pr50ErrorHandling(
                List.of(searched(PR50_HEAD, "ControllerAdvice|ExceptionHandler", 2)),
                candidate -> absenceOutcome(candidate, ResultOutcome.MET));

        assertThat(service.check(job, unsearched)).singleElement().satisfies(refused -> {
            assertThat(refused.reason()).isEqualTo(CandidateRefusal.ABSENCE_NOT_SEARCHED);
            assertThat(refused.message()).contains("no search of the whole checkout names");
        });
        assertThat(service.check(job, unexplained))
                .extracting(ReviewOutputService.Refused::reason)
                .containsExactly(CandidateRefusal.ABSENCE_HITS_UNEXPLAINED);
        verifyNoInteractions(membership, results);
    }

    private static Stream<Arguments> searchesThatDoNotCount() {
        return Stream.of(
                Arguments.of(
                        "No design record exists in the repository.",
                        "charts/base|ADR|design record",
                        "a slash and a space"),
                Arguments.of(
                        "The repository has no container build file.",
                        "podman compose|buildpack|pack_files",
                        "a space"),
                Arguments.of("No code handles an expired badge.", "badge.*expired", "a dot and the character \"*\""),
                Arguments.of("Nothing in the project catches QueueClosed.", "(queue|Queue)Closed", "a bracket"),
                Arguments.of(
                        "The repository has no retry limit.", "retry\\s+limit", "a backslash and the character \"+\""),
                Arguments.of("No other file uses settings.yaml.", "settings.yaml", "a dot"));
    }

    @ParameterizedTest
    @MethodSource("searchesThatDoNotCount")
    void shouldNameTheClaimAndTheSearchThatDidNotCountWhenItWithholdsAnAbsence(
            String absence, String pattern, String reason) {
        pr50Capture(SourceCompleteness.COMPLETE);
        var request = pr50ErrorHandling(List.of(searched(PR50_HEAD, "(?i)" + pattern)), worded(absence));
        String message = WORDED + ", but no search of the whole checkout names what it says is absent: \"" + absence
                + "\". The search \"" + pattern + "\" does not count, because it holds " + reason;

        assertThat(service.check(job, request))
                .containsExactly(new ReviewOutputService.Refused(CandidateRefusal.ABSENCE_NOT_SEARCHED, message));
        verifyNoInteractions(membership, results);

        prepare(job, request).record(job);
        assertThat(staged).isEmpty();
        assertWithheld(CandidateRefusal.ABSENCE_NOT_SEARCHED, message);
    }

    @ParameterizedTest
    @ValueSource(strings = {"(?i)zzz_absent_marker", "(?i)mail queue|badge printer"})
    void shouldStillWithholdAnAbsenceWhenItsOnlySearchWasForSomethingElse(String pattern) {
        pr50Capture(SourceCompleteness.COMPLETE);

        prepare(
                        job,
                        pr50ErrorHandling(
                                List.of(searched(PR50_HEAD, pattern)),
                                worded("No design record exists in the repository.")))
                .record(job);

        assertWithheldAs(CandidateRefusal.ABSENCE_NOT_SEARCHED, "No design record exists in the repository.");
    }

    /** Joined here, so that no scanner reads it as a committed key. */
    private static final String KEY = "glpat" + "-" + "a1B2c3D4e5F6g7H8i9J0";

    /** The search and the quote are compared with the work, so they stay exact. The words are what people read. */
    @Test
    void shouldKeepAResultThatNamesASearchedKeyAndStoreItsWordsWithoutTheKey() {
        pr50Capture(SourceCompleteness.COMPLETE);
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

    /** The refusal quotes 100 characters of the search, and that cut goes through the key. */
    @Test
    void shouldWithholdWithoutTheKeyOfASearchThatTheMessageCuts() {
        pr50Capture(SourceCompleteness.COMPLETE);
        String folder = "a".repeat(80);
        String absence = "No design record exists in the repository.";

        prepare(job, pr50ErrorHandling(List.of(searched(PR50_HEAD, folder + "/" + KEY)), worded(absence)))
                .record(job);

        assertThat(staged).isEmpty();
        assertWithheld(
                CandidateRefusal.ABSENCE_NOT_SEARCHED,
                WORDED + ", but no search of the whole checkout names what it says is absent: \"" + absence
                        + "\". The search \"" + folder + "/glpat-***\" does not count, because it holds a slash");
    }

    @Test
    void shouldWithholdWithoutTheKeyThatACheckRepeats() {
        pr50Capture(SourceCompleteness.COMPLETE);
        doThrow(new CandidateEvidenceVerifier.Unverified(
                        CandidateRefusal.QUOTE_UNVERIFIED, "The lines do not hold " + KEY, null))
                .when(verifier)
                .verifyCandidate(eq(attemptEvidence), any(), any(), any(), any());

        prepare(job, pr50ErrorHandling(List.of(searched(PR50_HEAD)), UnaryOperator.identity()))
                .record(job);

        assertWithheld(CandidateRefusal.QUOTE_UNVERIFIED, "The lines do not hold glpat-***");
    }

    /** The store refuses a longer detail, and that would stop the whole attempt. */
    @Test
    void shouldKeepTheRefusalWithinTheStoredLengthWhenTheClaimAndTheSearchesAreLong() {
        pr50Capture(SourceCompleteness.COMPLETE);
        var searches = IntStream.range(0, 20)
                .mapToObj(search -> searched(PR50_HEAD, search + "\uD83D\uDE42\uD83D\uDE80\uD83E\uDDED".repeat(80)))
                .toList();
        String absence = "No design record exists in the repository" + ", its pages or its archive".repeat(20);

        var refusals = service.check(job, pr50ErrorHandling(searches, worded(absence)));

        assertThat(refusals).singleElement().satisfies(refused -> {
            assertThat(refused.message())
                    .contains("No design record exists in the repository", "\uD83D\uDE42…\" does not count")
                    .endsWith("17 more do not count")
                    .hasSizeLessThanOrEqualTo(1000);
            assertThat(refused.message().codePoints())
                    .as("no half of a character")
                    .noneMatch(point -> Character.getType(point) == Character.SURROGATE);
        });
    }

    @Test
    void shouldOfferACorrectionWhenAClaimAboutTheCheckoutHasNoSearchOfIt() {
        pr50Capture(SourceCompleteness.COMPLETE);

        assertThat(service.check(job, pr50ErrorHandling(List.of(), UnaryOperator.identity())))
                .containsExactly(
                        new ReviewOutputService.Refused(CandidateRefusal.CONSULTED_SOURCE_UNREAD, NAMED + UNSEARCHED));
        verifyNoInteractions(membership, results);
    }

    /** A left-out example claims nothing, so its note cannot withhold the problem that stays. */
    @Test
    void shouldJudgeOnlyWhatIsKeptWhenTheVerifierLeavesAnExampleOut() {
        pr50Capture(SourceCompleteness.COMPLETE);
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
        pr50Capture(SourceCompleteness.COMPLETE);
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
        teamPractice();
        captureOf(TEAM_ELEMENTS, List.of());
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

    /** The duty differs from the pinned criteria by one word: one correction, and still no admission without it. */
    @Test
    void shouldOfferACorrectionForADutyQuoteThatTheCriteriaDoNotHoldAndWithholdItWhenItStays() {
        teamPractice();
        captureOf(TEAM_ELEMENTS, List.of());
        var message = "problems.0.basis.criterionQuote is absent from the pinned criteria and questions";
        doThrow(new CandidateEvidenceVerifier.Unverified(CandidateRefusal.DUTY_QUOTE_UNVERIFIED, message, null))
                .when(verifier)
                .verifyCandidate(eq(attemptEvidence), any(), any(), any(), any());
        var request = boardNotMet("The row names no impact", """
                {"type":"duty","criterionQuote":"at least one specifically named impact","event":0,
                 "explanation":"The row holds a heading only"}""", "{}");

        assertThat(service.check(job, request))
                .containsExactly(new ReviewOutputService.Refused(CandidateRefusal.DUTY_QUOTE_UNVERIFIED, message));
        verifyNoInteractions(membership, results);

        prepare(job, request).record(job);
        assertThat(staged).isEmpty();
        assertWithheldAs(CandidateRefusal.DUTY_QUOTE_UNVERIFIED, message);
    }

    @Test
    void shouldAdmitAUniversalMetOnAWholeCapture() {
        captureOf(DOCUMENT, List.of());
        var request = submission("clear-names", "docs:one");
        ((ObjectNode) request.results().getFirst().candidate())
                .put("summary", "Every interactive element has a visible text label");

        prepare(job, request).record(job);

        verify(membership, never()).withhold(anyLong(), any(), any(), any());
        assertThat(staged)
                .singleElement()
                .satisfies(result -> assertThat(result.outcome()).isEqualTo(ResultOutcome.MET));
    }

    @Test
    void shouldAdmitANotMetThatSpeaksForTheWholeOfAnIncompleteCapture() {
        captureOf(DOCUMENT, List.of("HIDDEN"));
        var notMet = mapper.readTree("""
            {"outcome":"NOT_MET","summary":"Not every interactive element has a text label",
             "explanation":"No label names the icon on line 1.","citations":[],
             "problems":[{"severity":"MAJOR","summary":"The icon has no text label",
               "explanation":"The icon on line 1 carries no visible text.",
               "citations":[{"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body",
                 "startLine":1,"endLine":1,"quote":"Clear names"}],
               "basis":{"type":"introduced","head":0,"explanation":"The icon is in the submitted version."},
               "nextStep":"Add a visible label beside the icon."}],
             "evidence":{},
             "coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """);

        prepare(job, submitted(notMet)).record(job);

        verify(membership, never()).withhold(anyLong(), any(), any(), any());
        assertThat(staged)
                .singleElement()
                .satisfies(result -> assertThat(result.outcome()).isEqualTo(ResultOutcome.NOT_MET));
    }

    @Test
    void shouldWithholdAProblemWhenItsSummaryStatesAPartThatTheReviewDidNotCheck() {
        captureOf(DOCUMENT, List.of("HIDDEN"));
        var notMet = mapper.readTree("""
            {"outcome":"NOT_MET","summary":"The guide's time limit does not hold",
             "explanation":"The guide says every pull ends within its limit.","citations":[],
             "problems":[{"severity":"MAJOR",
               "summary":"The universal time-limit claim is unverified for 38 of 40 connectors",
               "explanation":"The remaining 38 transports were not read.",
               "citations":[{"sourceKind":"docs.document.core","sourcePath":"context/body.txt","path":"document/body",
                 "startLine":1,"endLine":1,"quote":"Clear names"}],
               "basis":{"type":"introduced","head":0,"explanation":"The claim is in the submitted version."}}],
             "evidence":{},
             "coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """);
        var request = submitted(notMet);

        assertThat(service.check(job, request))
                .extracting(ReviewOutputService.Refused::reason)
                .containsExactly(CandidateRefusal.PROBLEM_UNCONFIRMED);
        verifyNoInteractions(membership, results);
        prepare(job, request).record(job);

        assertWithheldAs(
                CandidateRefusal.PROBLEM_UNCONFIRMED,
                "Problem 1 says \"The universal time-limit claim is unverified for 38 of 40 connectors\"");
    }

    @Test
    void shouldReturnOnlyTheRefusalsThatACorrectionCanAnswerAndWriteNothing() {
        teamPractice();
        captureOf(TEAM_ELEMENTS, DESIGN_LIMITS);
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
                .containsExactly(
                        CandidateRefusal.CITATION_ELEMENT_UNRESOLVED, CandidateRefusal.MET_ON_INCOMPLETE_CAPTURE);
        assertThat(refusals.getFirst().message()).contains("[12:1] lines 1-1");
        verifyNoInteractions(membership, results);

        // A refusal that no correction answers is left to staging.
        reset(verifier);
        doThrow(new CandidateEvidenceVerifier.Unverified(CandidateRefusal.SOURCE_UNAVAILABLE, "Not captured", null))
                .when(verifier)
                .verifyCandidate(eq(attemptEvidence), any(), any(), any(), any());
        var bounded = live("e79c4683-c91d-45d3-8cd6-382e9c4664d6")
                .put("summary", "The Button carries the visible text label Borrow")
                .put("explanation", "The Button on line 8 reads Borrow on line 9.");
        bounded.remove("example");
        assertThat(service.check(job, submitted(bounded))).isEmpty();
    }
}
