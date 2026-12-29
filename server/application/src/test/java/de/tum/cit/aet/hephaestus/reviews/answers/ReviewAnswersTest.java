package de.tum.cit.aet.hephaestus.reviews.answers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.reviews.chat.ChatCitationVerifier;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.handler.AnswerAdmission;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.reviews.review.admission.ReviewEvidence;
import de.tum.cit.aet.hephaestus.reviews.scm.domain.item.ScmCitationVerifier;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerdict;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerifier;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedSource;
import de.tum.cit.aet.hephaestus.work.evidence.CitationCapabilities;
import de.tum.cit.aet.hephaestus.work.evidence.CitationRequirement;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCapture;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureFacts;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCatalog;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContract;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContractVersion;
import de.tum.cit.aet.hephaestus.work.evidence.SourceExtent;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.evidence.capture.FolderSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import jakarta.validation.Validator;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ReviewAnswersTest extends BaseUnitTest {
    private static final SourceKind DOC = new SourceKind("docs.document.core");
    private static final SourceKind DIFF = new SourceKind("scm.pull-request.diff");
    private static final SourceKind TREE = new SourceKind("scm.repository.tree");
    private static final SourceKind THREAD = new SourceKind("chat.thread.core");
    private static final String HEAD = "b".repeat(40);
    private static final String BASE = "a".repeat(40);

    @TempDir
    Path folder;

    private final JsonMapper json = new JsonMapper();
    private final ObjectNode snapshot = json.createObjectNode();
    private final ReviewEvidence files = mock(ReviewEvidence.class);
    private final ClasspathSourceCatalogRegistry catalogs = mock(ClasspathSourceCatalogRegistry.class);
    private final List<CitableText> texts = new ArrayList<>();
    private final List<FolderSource> paths = new ArrayList<>();

    @Test
    void refusesAMissingOrAmbiguousPracticeEndBeforeReadingAnyWork() {
        var job = RuntimeReviewTestData.job();
        var identity = new ResultAdmissionService.AdmissionIdentity(job.getId(), 1, 0, job.getRunId());
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        var admission = mock(AnswerAdmission.class);
        doAnswer(call -> {
                    BiFunction<ReviewJob, ReviewAssignmentSnapshot, AnswerAdmission.PracticeEnd> check =
                            call.getArgument(4);
                    var _ = check.apply(job, assignment);
                    return null;
                })
                .when(admission)
                .saveAnswer(eq(identity), eq(assignment.practiceSlug()), any(), any(), any());
        var answers = new ReviewAnswers(
                List.of(),
                catalogs,
                json,
                admission,
                mock(ResultAdmissionService.class),
                mock(ReviewJobAssignments.class),
                mock(EvidenceFileReads.class),
                mock(Validator.class),
                mock(ItemDescriptorRegistry.class));
        var result =
                new Answer.Result(assignment.practiceSlug(), "5", ResultOutcome.MET, "Clear", null, null, null, null);
        var failure = new Answer.Failure(Answer.FailureReason.WORKFLOW_FAILED, "The workflow failed.", null);
        var facts = WorkflowFacts.empty();
        for (var end : List.of(
                new Answer.End(null, null, null),
                new Answer.End(List.of(result), facts, failure),
                new Answer.End(List.of(result), null, null),
                new Answer.End(null, facts, failure))) {
            assertThatThrownBy(() -> answers.save(identity, assignment.practiceSlug(), end, () -> {}))
                    .isInstanceOf(JobDeliveryException.class)
                    .hasMessage("Give results with their facts or one failure.");
        }
        for (var results : List.of(List.<Answer.Result>of(), List.of(result, result))) {
            var end = new Answer.End(results, facts, null);
            assertThatThrownBy(() -> answers.save(identity, assignment.practiceSlug(), end, () -> {}))
                    .isInstanceOf(JobDeliveryException.class)
                    .hasMessage("Give one result per person.");
        }
    }

    @Test
    void matchesTypographyAndRejectsAnInventedQuote() throws IOException {
        var assignment = document(DOC);
        register(DOC, "doc.txt", "doc.txt", "Heading\n“That works” — Jane&apos;s check.\n");
        var captured = captured(assignment.item().kind(), List.of()).new Capture(files, assignment);
        var place = captured.locate(new Answer.Evidence("doc.txt", 1, "+2| \"That works\" - Jane's check.", "call"));
        assertThat(place.startLine()).isEqualTo(2);
        assertThat(place.quote()).isEqualTo("“That works” — Jane&apos;s check.");
        assertThat(place.call()).isEqualTo("call");
        assertThatThrownBy(() -> captured.locate(new Answer.Evidence("doc.txt", 2, "never written", null)))
                .isInstanceOf(JobDeliveryException.class)
                .hasMessageContaining("That works");
    }

    @Test
    void refusesToQuoteTheMarkerThatReplacedAWritersWords() throws IOException {
        var item = new ItemRef(1, 2, new ItemKind("chat.thread"), 9L, null, null);
        var assignment = assignment(item, new ItemVersion("thread:1", null), 7L, THREAD);
        register(THREAD, "thread.txt", "thread.txt", "Visible words.\n" + LeftOutWords.MARKER);
        var captured = captured(item.kind(), List.of(LeftOutWords.LIMITATION)).new Capture(files, assignment);

        assertThat(captured.locate(new Answer.Evidence("thread.txt", 1, "Visible words.", null))
                        .quote())
                .isEqualTo("Visible words.");
        assertThatThrownBy(() -> captured.locate(new Answer.Evidence("thread.txt", 2, "may not read", null)))
                .isInstanceOf(JobDeliveryException.class);
    }

    @Test
    void aPersonFromAnotherWorkspaceIsNotAFrozenHolder() throws IOException {
        var item = new ItemRef(1, 2, new ItemKind("chat.thread"), 9L, null, null);
        var assignment = assignment(item, new ItemVersion("thread:1", null), 7L, THREAD);
        register(THREAD, "thread.txt", "thread.txt", "Read this");
        var captured = captured(item.kind(), List.of()).new Capture(files, assignment);
        var answer = new Answer.Result("clear-names", "8", ResultOutcome.MET, "Clear", null, null, null, null);
        assertThatThrownBy(() -> captured.candidate(answer, WorkflowFacts.empty()))
                .isInstanceOf(JobDeliveryException.class)
                .hasMessageContaining("person");
    }

    @Test
    void namesNobodyWhenTwoPeopleWroteTheSameWordsAndTheLineIsUnknown() throws IOException {
        var assignment = document(DOC);
        register(DOC, "doc.txt", "doc.txt", "I agree.\nNo.\nI agree.\n");
        var verifier = documents();
        when(verifier.writer(any(), anyInt(), any())).thenReturn("identity-7");
        var answers = captured(assignment.item().kind(), List.of(), verifier);
        var input = json.createObjectNode();
        input.putArray("people")
                .addObject()
                .put("id", "7")
                .putArray("identities")
                .add("identity-7");
        snapshot.putObject("program")
                .putObject("files")
                .put("review.json", Base64.getEncoder().encodeToString(json.writeValueAsBytes(input)));
        var captured = answers.new Capture(files, assignment);

        assertThat(captured.locate(new Answer.Evidence("doc.txt", 3, "I agree.", null))
                        .by())
                .isEqualTo("7");
        assertThat(captured.locate(new Answer.Evidence("doc.txt", 2, "I agree.", null))
                        .by())
                .isNull();
    }

    @Test
    void refusesAQuoteThatTheVerifierOfTheWorkRefuses() throws IOException {
        var assignment = document(DOC);
        register(DOC, "doc.txt", "doc.txt", "A line of an older version.\n");
        var verifier = documents();
        when(verifier.verify(any()))
                .thenReturn(CitationVerdict.refused(List.of(
                        new CitationRefusal(0, CandidateRefusal.QUOTE_UNVERIFIED, "Quote the reviewed version."))));
        var captured = captured(assignment.item().kind(), List.of(), verifier).new Capture(files, assignment);

        assertThatThrownBy(
                        () -> captured.locate(new Answer.Evidence("doc.txt", 1, "A line of an older version.", null)))
                .isInstanceOf(JobDeliveryException.class)
                .hasMessage("Quote the reviewed version.");
    }

    @Test
    void keepsALongProblemWholeInItsExplanation() throws IOException {
        var assignment = document(DOC);
        register(DOC, "doc.txt", "doc.txt", "The plan has no owner.\n");
        var captured = captured(assignment.item().kind(), List.of()).new Capture(files, assignment);
        var what = "a".repeat(161);

        var problem = captured.candidate(problem(what), WorkflowFacts.empty())
                .problems()
                .getFirst();

        assertThat(problem.summary()).hasSize(160).endsWith("…");
        assertThat(problem.explanation()).isEqualTo(what + "\n\nNobody will do it.");
        assertThatThrownBy(() -> captured.candidate(problem("a".repeat(1_001)), WorkflowFacts.empty()))
                .isInstanceOf(JobDeliveryException.class)
                .hasMessageContaining("1000");
    }

    private static Answer.Result problem(String what) {
        var evidence = List.of(new Answer.Evidence("doc.txt", 1, "The plan has no owner.", null));
        return new Answer.Result(
                "clear-names",
                null,
                ResultOutcome.NOT_MET,
                "The plan names nobody.",
                null,
                List.of(new Answer.Problem(what, "Nobody will do it.", Severity.MINOR, evidence, null)),
                null,
                null);
    }

    private static CitationVerifier documents() {
        var verifier = mock(CitationVerifier.class);
        when(verifier.kinds()).thenReturn(Set.of(new ItemKind("docs.document")));
        lenient().when(verifier.verify(any())).thenReturn(new CitationVerdict(List.of(), Map.of()));
        return verifier;
    }

    @Test
    void addedLineUsesTheCapturedMergeBaseWhenTheTargetIsAhead() throws IOException {
        var item = new ItemRef(1, 2, new ItemKind("scm.pull_request"), 9L, null, null);
        var assignment = assignment(item, ScmVersion.pullRequest(BASE, HEAD, "Improve logs", ""), null, DIFF);
        String diff = """
                diff --git a/log.txt b/log.txt
                --- a/log.txt
                +++ b/log.txt
                @@ -1,2 +1,2 @@
                 existing
                -remove this
                +add that
                """;
        var change = json.createObjectNode()
                .put("base_sha", "c".repeat(40))
                .put("head_sha", HEAD)
                .put("diff", diff);
        register(DIFF, "context/change.json", "context/change.json", json.writeValueAsString(change));
        register(DIFF, "log.txt", "context/citable/new/log.txt", "existing\nadd that\n", CitationSide.NEW, HEAD);
        var captured = captured(item.kind(), List.of()).new Capture(files, assignment);
        assertThat(captured.locate(new Answer.Evidence("log.txt", 2, "add that", "call"))
                        .change())
                .isEqualTo("added");
        assertThat(captured.locate(new Answer.Evidence("log.txt", 1, "existing", "call"))
                        .change())
                .isEqualTo("unchanged");
    }

    private static ReviewAssignmentSnapshot document(SourceKind source) {
        return assignment(
                new ItemRef(1, 2, new ItemKind("docs.document"), 9L, null, null),
                new ItemVersion("docs:1", null),
                null,
                source);
    }

    private static ReviewAssignmentSnapshot assignment(
            ItemRef item, ItemVersion version, @Nullable Long person, SourceKind source) {
        return assignment(item, version, person, source, ReadNeed.REQUIRED);
    }

    private static ReviewAssignmentSnapshot assignment(
            ItemRef item, ItemVersion version, @Nullable Long person, SourceKind source, ReadNeed need) {
        var level = item.path() == null ? PracticeLevel.ITEM : PracticeLevel.MEMBER;
        var definition = mock(PracticeDefinition.class);
        lenient()
                .when(definition.reads(level))
                .thenReturn(new PracticeReads("3.2.0", List.of(new PracticeReadSource(source, need))));
        var practice = mock(PinnedPractice.class);
        lenient().when(practice.definition()).thenReturn(definition);
        lenient().when(practice.level()).thenReturn(level);
        lenient().when(practice.practiceVersionId()).thenReturn(32L);
        return new ReviewAssignmentSnapshot(
                new ReviewAssignmentId(UUID.randomUUID(), 31, 2),
                item,
                version,
                person == null ? List.of() : List.of(person),
                "clear-names",
                practice);
    }

    private void register(SourceKind source, String path, String staged, String body) throws IOException {
        register(source, path, staged, body, CitationSide.NEW, null);
    }

    private void register(
            SourceKind source, String path, String staged, String body, CitationSide side, @Nullable String commit)
            throws IOException {
        String digest = CanonicalDigest.sha256Hex(body);
        var target = folder.resolve(staged);
        Files.createDirectories(target.getParent());
        Files.writeString(target, body);
        paths.add(new FolderSource(
                source,
                new CapturedSource(staged, "text/plain", digest, body.getBytes(StandardCharsets.UTF_8).length)));
        texts.add(new CitableText(source.value(), path, side, commit, staged, digest));
        lenient().when(files.readText(staged, digest)).thenReturn(Optional.of(body));
    }

    private ReviewAnswers captured(ItemKind kind, List<String> limitations, CitationVerifier... verifiers) {
        return captured(kind, limitations, true, verifiers);
    }

    private ReviewAnswers captured(
            ItemKind kind, List<String> limitations, boolean installVerifier, CitationVerifier... verifiers) {
        return captured(kind, limitations, null, installVerifier, verifiers);
    }

    private ReviewAnswers captured(
            ItemKind kind,
            List<String> limitations,
            @Nullable SourceExtent extent,
            boolean installVerifier,
            CitationVerifier... verifiers) {

        var catalog = mock(SourceCatalog.class);
        lenient().when(catalogs.current()).thenReturn(catalog);
        var sources = paths.stream()
                .map(FolderSource::kind)
                .distinct()
                .map(source -> {
                    var contract = mock(SourceContract.class);
                    var capability = new CitationCapabilities(
                            source.equals(DIFF) ? CitationRequirement.OPTIONAL : CitationRequirement.FORBIDDEN,
                            source.equals(DIFF) || source.equals(TREE)
                                    ? CitationRequirement.OPTIONAL
                                    : CitationRequirement.FORBIDDEN);
                    lenient().when(catalog.source(source)).thenReturn(Optional.of(contract));
                    lenient().when(contract.appliesTo(kind.value())).thenReturn(true);
                    lenient().when(contract.citation()).thenReturn(capability);
                    lenient().when(catalogs.requireSource(source)).thenReturn(contract);
                    lenient()
                            .when(catalogs.isSourceUsePermitted(source, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                            .thenReturn(true);
                    return new SourceCapture(
                            source,
                            new SourceCaptureState.Available(
                                    SourceContentState.NON_EMPTY,
                                    limitations.isEmpty() ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL,
                                    new SourceCaptureFacts(Instant.EPOCH, null, null, null),
                                    limitations,
                                    extent),
                            capability,
                            paths.stream()
                                    .filter(path -> path.kind().equals(source))
                                    .map(FolderSource::file)
                                    .toList());
                })
                .toList();
        var manifest = new JobFolderIndex(
                new SourceContractVersion("3.2.0"),
                "a".repeat(64),
                kind.value(),
                Instant.EPOCH,
                sources,
                List.of(),
                paths,
                texts);
        snapshot.set("manifest", json.valueToTree(manifest));
        when(files.capture()).thenReturn(snapshot);
        lenient().when(files.workspaceId()).thenReturn(1L);
        lenient().when(files.verificationDirectory()).thenReturn(new EvidenceDirectory("inputs/", folder));
        var installed = new ArrayList<>(List.of(verifiers));
        if (installVerifier && installed.isEmpty()) {
            var chat = new ChatCitationVerifier(json);
            if (chat.kinds().contains(kind)) installed.add(chat);
            else {
                var adapter = new ScmCitationVerifier(json);
                if (adapter.kinds().contains(kind)) {
                    var scm = spy(adapter);
                    lenient()
                            .doReturn(new CitationVerdict(List.of(), Map.of()))
                            .when(scm)
                            .verify(any());
                    installed.add(scm);
                }
            }
        }
        return new ReviewAnswers(
                installed,
                catalogs,
                json,
                mock(AnswerAdmission.class),
                mock(ResultAdmissionService.class),
                mock(ReviewJobAssignments.class),
                mock(EvidenceFileReads.class),
                mock(Validator.class),
                new ItemDescriptorRegistry(List.of(new ThreadItemDescriptor(), new PullRequestReviewItemDescriptor())));
    }
}
