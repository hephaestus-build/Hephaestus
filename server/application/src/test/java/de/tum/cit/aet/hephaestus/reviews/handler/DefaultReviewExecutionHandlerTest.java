package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.version.AppliesWhen;
import de.tum.cit.aet.hephaestus.practices.version.AppliesWhenClause;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.version.ReviewOn;
import de.tum.cit.aet.hephaestus.practices.version.ScanDefinition;
import de.tum.cit.aet.hephaestus.reviews.context.AppliesWhenEvaluator;
import de.tum.cit.aet.hephaestus.reviews.context.CapturedInputs;
import de.tum.cit.aet.hephaestus.reviews.context.CopyContents;
import de.tum.cit.aet.hephaestus.reviews.context.ItemEvidenceCapture;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.context.JobFolderIndexBuilder;
import de.tum.cit.aet.hephaestus.reviews.context.KeptCopy;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.ReviewSourceNotReadyException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewWriters;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCaptureDecision;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.ScanItemVersions;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.work.context.CaptureConsentRefusedException;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.work.evidence.AutomatedReviewReadinessReason;
import de.tum.cit.aet.hephaestus.work.evidence.AutomatedReviewReadinessReport;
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
import de.tum.cit.aet.hephaestus.work.evidence.SourceReadinessReason;
import de.tum.cit.aet.hephaestus.work.evidence.UnreadIssue;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCapturedApplicability;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.FileItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.RepositoryItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongPredicate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class DefaultReviewExecutionHandlerTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-10-14T10:00:00Z");
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final ItemSource source = mock(ItemSource.class);
    private final ItemEvidenceCapture context = mock(ItemEvidenceCapture.class);
    private final JobEvidenceFiles files = mock(JobEvidenceFiles.class);
    private final PracticeCatalogInjector catalog = mock(PracticeCatalogInjector.class);
    private final ReviewAssignmentStore members = mock(ReviewAssignmentStore.class);
    private final ReviewWriters writers = mock(ReviewWriters.class);
    private final ReviewMemberAiPolicy memberAi = mock(ReviewMemberAiPolicy.class);
    private final KeptCopies keptCopies = mock(KeptCopies.class);
    // The registered descriptors: the execution check reads the same offered events and roles as authoring.
    private final ItemDescriptorRegistry items = new ItemDescriptorRegistry(List.of(
            new DocumentItemDescriptor(),
            new PullRequestItemDescriptor(),
            new PullRequestReviewItemDescriptor(),
            new FileItemDescriptor(),
            new RepositoryItemDescriptor()));
    private final JsonMapper mapper = new JsonMapper();
    private final PracticeWorkflows workflows = mock(PracticeWorkflows.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ClasspathSourceCatalogRegistry sourceCatalog = new ClasspathSourceCatalogRegistry(mapper, clock);
    private static final ItemRef PULL_REQUEST = new ItemRef(1, 2, new ItemKind("scm.pull_request"), 20L, null, null);
    private final DefaultReviewExecutionHandler handler = new DefaultReviewExecutionHandler(
            assignments,
            new AttemptItems(List.of(source), writers, memberAi),
            context,
            files,
            members,
            items,
            List.of(),
            mapper,
            Clock.fixed(NOW, ZoneOffset.UTC),
            new AppliesWhenEvaluator(List.of(new ScmCapturedApplicability(mapper))),
            sourceCatalog,
            new AttemptCopies(
                    files,
                    keptCopies,
                    new ReadyPracticeInputs(
                            catalog, new PracticeScriptInputs(mapper), new WorkflowInputs(workflows, mapper)),
                    mapper));

    private ReviewJob prepare(boolean available) {
        return prepare(
                ReadNeed.REQUIRED,
                available
                        ? new SourceCaptureState.Available(
                                SourceContentState.EMPTY,
                                SourceCompleteness.COMPLETE,
                                new SourceCaptureFacts(NOW, null, null, "docs:one"))
                        : null);
    }

    /** The assignment that {@link #prepare} loads unless its read is optional. */
    private static ReviewAssignmentSnapshot documentPractice(ReadNeed need) {
        var original = RuntimeReviewTestData.assignment(5L, null);
        return practice(
                original,
                original.item(),
                original.practice().practiceId(),
                original.practiceSlug(),
                new PracticeReads(
                        "3.3.0", List.of(new PracticeReadSource(new SourceKind("docs.document.core"), need))));
    }

    private ReviewJob prepare(ReadNeed need, @Nullable SourceCaptureState state) {
        var job = RuntimeReviewTestData.job();
        var original = RuntimeReviewTestData.assignment(5L, null);
        var primary = new SourceKind(need == ReadNeed.OPTIONAL ? "scm.pull-request.core" : "docs.document.core");
        var assignment = need == ReadNeed.OPTIONAL
                ? practice(
                        original,
                        PULL_REQUEST,
                        original.practice().practiceId(),
                        original.practiceSlug(),
                        new PracticeReads(
                                "3.3.0",
                                List.of(
                                        new PracticeReadSource(primary, ReadNeed.REQUIRED),
                                        new PracticeReadSource(
                                                new SourceKind("scm.pull-request.comments"), ReadNeed.OPTIONAL))))
                : documentPractice(need);
        var review = RuntimeReviewTestData.review(ReviewKind.ITEM, assignment);
        when(assignments.review(job)).thenReturn(review);
        when(assignments.load(job)).thenReturn(List.of(assignment));
        when(source.supports(assignment.item())).thenReturn(true);
        var pinned = mock(ItemSnapshot.class);
        when(source.pin(assignment.item(), assignment.version())).thenReturn(pinned);
        var capturedState = state == null
                ? new SourceCaptureState.NotCollected(SourceAbsenceReason.GOVERNANCE_NOT_EFFECTIVE)
                : state;
        // A source that holds content lists the file that holds it.
        boolean holdsContent = capturedState instanceof SourceCaptureState.Available held
                && held.content() == SourceContentState.NON_EMPTY;
        List<SourceCapture> sources = need == ReadNeed.OPTIONAL
                ? List.of(
                        new SourceCapture(
                                primary,
                                new SourceCaptureState.Available(
                                        SourceContentState.EMPTY,
                                        SourceCompleteness.COMPLETE,
                                        new SourceCaptureFacts(NOW, null, null, "docs:one")),
                                EvidenceSnapshotFixtures.citation(primary),
                                List.of()),
                        new SourceCapture(
                                new SourceKind("scm.pull-request.comments"),
                                capturedState,
                                EvidenceSnapshotFixtures.citation(new SourceKind("scm.pull-request.comments")),
                                List.of()))
                : List.of(new SourceCapture(
                        new SourceKind("docs.document.core"),
                        capturedState,
                        EvidenceSnapshotFixtures.citation(new SourceKind("docs.document.core")),
                        holdsContent
                                ? List.of(new CapturedSource("context/body.txt", "text/plain", "a".repeat(64), 1))
                                : List.of()));
        var manifest = new JobFolderIndex(
                new SourceContractVersion("3.3.0"),
                "a".repeat(64),
                assignment.item().kind().value(),
                NOW,
                sources,
                List.of(),
                List.of(),
                List.of());
        Map<String, byte[]> captured = holdsContent
                ? Map.of("context/body.txt", LeftOutWords.MARKER.getBytes(StandardCharsets.UTF_8))
                : Map.of();
        when(context.prepare(eq(pinned), any())).thenReturn(new PreparedEvidence(captured, manifest));
        if (need == ReadNeed.OPTIONAL
                || (state instanceof SourceCaptureState.Available available
                        && (need != ReadNeed.COMPLETE || available.readsAsComplete())))
            lenient()
                    .when(source.record(eq(pinned), any()))
                    .thenReturn(mapper.createObjectNode().put("title", "Captured document"));
        when(files.prepare(eq(job), any(), any(), any(), any()))
                .thenReturn(new PreparedJobInputs(Map.of(), List.of(), List.of(), manifest, null));
        return job;
    }

    @Test
    void capturesAndStagesAnItemWithoutAProviderSpecificHandler() {
        var job = prepare(true);
        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNotNull();
        }
        verify(files).beginPersonCapture(job);
        verify(catalog).inject(any(), any(), eq(Map.of()));
        assertDecision(job, ReviewPracticeStatus.READY);
    }

    @Test
    void shouldLeaveAPracticeThatKeptItsResultOutOfTheSandbox() {
        var job = prepare(true);
        long practiceId = RuntimeReviewTestData.assignment(5L, null).practice().practiceId();
        when(members.capture(eq(1L), eq(job.getReviewId()), eq(job.getId()), eq(job.getAttempt()), any(), any()))
                .thenReturn(Set.of(practiceId));

        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNotNull();
        }

        verify(catalog).inject(any(), eq(List.of()), eq(Map.of()));
        verify(files)
                .prepare(
                        eq(job),
                        any(),
                        argThat(report ->
                                report != null && report.decisions().stream().noneMatch(report::runs)),
                        any(),
                        any());
        verify(source, never()).record(any(), any());
    }

    @Test
    void shouldStageTheRunOfAPackageWithTheJobAndThePracticesThatAreStillOpen() {
        var job = prepare(true);
        var document = RuntimeReviewTestData.assignment(5L, null);
        var reads = new PracticeReads("3.2.0", List.of(read("docs.document.core", ReadNeed.REQUIRED)));
        var kept = practice(document, document.item(), 31, "clear-names", reads);
        var open = practice(document, document.item(), 41, "names-risk", reads);
        when(assignments.load(job)).thenReturn(List.of(kept, open));
        when(assignments.review(job))
                .thenReturn(new ReviewSnapshot(
                        job.getReviewId(),
                        kept.item().workspaceId(),
                        kept.item(),
                        ReviewKind.ITEM,
                        kept.version(),
                        ReviewOrigin.REQUEST,
                        1,
                        List.of(kept.practice(), open.practice()),
                        List.of(new WorkflowInvocation(
                                50,
                                List.of(
                                        kept.practice().practiceId(),
                                        open.practice().practiceId()))),
                        null,
                        null));
        when(members.capture(eq(1L), eq(job.getReviewId()), eq(job.getId()), eq(job.getAttempt()), any(), any()))
                .thenReturn(Set.of(kept.practice().practiceId()));
        var packaged = new PinnedWorkflow.Workflow(
                50,
                "hand-off",
                1,
                "Hand-off",
                "d".repeat(64),
                true,
                List.of(),
                Map.of("names-risk", List.of("review-agent")));
        when(workflows.pinned(1L, Set.of(open.practice().practiceVersionId())))
                .thenReturn(Map.of(open.practice().practiceVersionId(), new PinnedWorkflow("names-risk", packaged)));
        when(workflows.files(1L, 50)).thenReturn(Map.of("workflow.ts", "export {};"));

        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNotNull();
        }

        ArgumentCaptor<PreparedEvidence> captured = ArgumentCaptor.captor();
        verify(files).prepare(eq(job), captured.capture(), any(), any(), any());
        var run = mapper.readTree(captured.getValue().files().get("inputs/workflows/0/run.json"));
        assertThat(run.path("assignments")).singleElement().satisfies(assignment -> {
            assertThat(assignment.path("slug").asString()).isEqualTo("names-risk");
            assertThat(assignment.path("key").asString())
                    .isEqualTo(CanonicalDigest.sha256Hex(
                                    job.getId() + ":41:" + open.item().itemId())
                            .substring(0, 32));
        });
    }

    @Test
    void shouldPassUnreadIssuesFromCaptureToTheNextAttempt() {
        var job = RuntimeReviewTestData.job();
        var kind = new SourceKind("scm.linked-work-items");
        var assignment = reading(61L, "read-the-issue", kind.value());
        when(assignments.load(job)).thenReturn(List.of(assignment));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        var strict = strictHandler(job, PULL_REQUEST);
        var unread = List.of(new UnreadIssue("org/docs#7", UnreadIssue.Reason.NOT_OPENED));
        var state = new SourceCaptureState.Available(
                SourceContentState.NON_EMPTY,
                SourceCompleteness.PARTIAL,
                new SourceCaptureFacts(NOW, null, null, null, unread),
                List.of("UNREAD"));
        var links = """
                {"workItems":[],"otherRepositories":[{"reference":"org/docs#7","closing":true}]}
                """.getBytes(StandardCharsets.UTF_8);
        var contribution = new CaptureContribution(
                Map.of("context/linked_work_items.json", links),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(kind, state),
                Map.of(),
                null,
                Map.of(),
                List.of(),
                List.of(),
                List.of());
        doAnswer(call -> {
                    CaptureRequest request = call.getArgument(1);
                    return request.sources().contains(kind) ? contribution : CaptureContribution.empty();
                })
                .when(source)
                .capture(any(), any());

        strict.prepareInputs(job).close();
        ArgumentCaptor<JobEvidenceFiles.Captured> published = ArgumentCaptor.captor();
        verify(files).prepare(eq(job), any(), any(), published.capture(), any());
        var inputs = published.getValue().inputs();
        assertThat(inputs.unreadIssues()).isEqualTo(unread);

        var copy = new KeptCopy(
                UUID.randomUUID(),
                new CopyContents("c".repeat(64), Set.of(), NOW, List.of(), Map.of(), Map.of()),
                List.of(),
                Set.of(assignment.practice().practiceId()));
        when(keptCopies.usable(job, List.of(assignment))).thenReturn(Optional.of(new KeptCopies.Kept(copy, inputs)));
        when(files.reuse(eq(job), eq(copy), any(), any(), any(), any()))
                .thenReturn(Optional.of(new PreparedJobInputs(Map.of(), List.of(), List.of(), null, null)));
        strict.prepareInputs(job).close();
        verify(files).reuse(eq(job), eq(copy), any(), eq(unread), any(), any());
    }

    @Test
    void shouldReadNoSourceAgainWhenTheKeptCopyIsUsable() {
        var job = prepare(true);
        var assignment = documentPractice(ReadNeed.REQUIRED);
        var item = mapper.createObjectNode().put("title", "Captured document");
        var copy = keptCopy(job, assignment, item);
        var rebuilt = new PreparedJobInputs(Map.of(), List.of(), List.of(), null, null);
        when(files.reuse(eq(job), eq(copy), any(), any(), any(), any())).thenReturn(Optional.of(rebuilt));

        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared).isSameAs(rebuilt);
        }

        verify(catalog).inject(any(), eq(List.of(assignment)), eq(Map.of()));
        ArgumentCaptor<Map<String, byte[]>> attemptFiles = ArgumentCaptor.captor();
        verify(files).reuse(eq(job), eq(copy), attemptFiles.capture(), any(), any(), any());
        assertThat(attemptFiles.getValue()).containsKey(SandboxLayout.TASK_ENVELOPE_FILENAME);
        verify(context, never()).prepare(any(), any());
        verify(source, never()).record(any(), any());
        verify(files, never()).beginPersonCapture(any());
        verify(members, never()).capture(anyLong(), any(), any(), anyInt(), any(), any());
    }

    @Test
    void shouldCaptureAgainWhenTheKeptCopyDoesNotBuildHere() {
        var job = prepare(true);
        var assignment = documentPractice(ReadNeed.REQUIRED);
        var copy = keptCopy(job, assignment, mapper.createObjectNode());
        when(files.reuse(eq(job), eq(copy), any(), any(), any(), any())).thenReturn(Optional.empty());
        var next = UUID.randomUUID();
        when(files.beginPersonCapture(job)).thenReturn(next);

        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).as("the new capture").isNotNull();
        }

        verify(members).capture(eq(1L), eq(job.getReviewId()), eq(job.getId()), eq(job.getAttempt()), eq(next), any());
    }

    /** Its decision names the copy that it was made on, so a new copy for the other practices leaves it alone. */
    @Test
    void shouldLeaveAPracticeThatDidNotApplyToAnEarlierCopyOutOfTheNextOne() {
        var job = prepare(true);
        var open = documentPractice(ReadNeed.REQUIRED);
        var absent = practice(
                open,
                open.item(),
                99L,
                "swift-only",
                open.practice().definition().reads(PracticeLevel.ITEM));
        when(assignments.load(job)).thenReturn(List.of(absent, open));
        var capture = mapper.createObjectNode();
        capture.withObject("readiness")
                .withObject("applicability")
                .withObject("swift-only")
                .put("absent", true);
        job.setCapture(capture);

        handler.prepareInputs(job).close();

        verify(keptCopies).usable(job, List.of(open));
        assertThat(recordedDecisions(job))
                .singleElement()
                .satisfies(decision -> assertThat(decision.practiceId())
                        .isEqualTo(open.practice().practiceId()));
    }

    private KeptCopy keptCopy(ReviewJob job, ReviewAssignmentSnapshot assignment, JsonNode item) {
        var copy = new KeptCopy(
                UUID.randomUUID(),
                new CopyContents("c".repeat(64), Set.of(), NOW, List.of(), Map.of(), Map.of()),
                List.of(),
                Set.of(assignment.practice().practiceId()));
        var readiness = KeptCopiesTest.captured(assignment.practiceSlug()).readiness();
        when(keptCopies.usable(job, List.of(assignment)))
                .thenReturn(Optional.of(
                        new KeptCopies.Kept(copy, new CapturedInputs(item, Map.of(), NOW, readiness, null))));
        return copy;
    }

    @Test
    void shouldNeitherCaptureNorRunAPracticeThatAnEarlierAttemptWithheld() {
        var job = prepare(true);
        long practiceId = RuntimeReviewTestData.assignment(5L, null).practice().practiceId();
        when(members.endedPractices(1L, job.getReviewId(), job.getId())).thenReturn(Set.of(practiceId));

        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared.automatedReviewReadinessReport()).isNull();
            assertThat(prepared.filesOnDisk()).isEmpty();
        }

        verify(members, never()).capture(anyLong(), any(), any(), anyInt(), any(), any());
        verify(context, never()).prepare(any(), any());
        verifyNoInteractions(catalog);
    }

    /** A person's refusal is a decision about the work's readers, so it is a withholding, never a failure. */
    @Test
    void shouldWithholdThePracticeThatReadsTheSourceAContributorHasNotAllowed() {
        var job = prepare(true);
        var original = RuntimeReviewTestData.assignment(5L, null);
        refuseCapture(new SourceKind("docs.document.core"));
        storeEndsWithheldPractices(job);

        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNull();
            assertThat(prepared.automatedReviewReadinessReport()).isNull();
        }

        assertThat(recordedDecisions(job)).singleElement().satisfies(decision -> {
            assertThat(decision.practiceId()).isEqualTo(original.practice().practiceId());
            assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.WITHHELD);
            assertThat(decision.reason()).isEqualTo(ReviewWithholdings.CONSENT_WITHHELD);
            assertThat(decision.facts().path("practiceSlug").asString()).isEqualTo(original.practiceSlug());
        });
        verify(files).abortPersonCapture(job);
        verify(files, never()).prepare(any(), any(), any(), any(), any());
    }

    /** The writer chose after the review was planned, and no practice needs to be about them. */
    @Test
    void shouldReadNothingWhenTheWritersAiChoiceNowRefusesTheWork() {
        var job = prepare(true);
        when(memberAi.choiceExcludesModel(job, 5L)).thenReturn(true);
        when(writers.refusing(eq(source), any(), any()))
                .thenAnswer(call -> call.<LongPredicate>getArgument(2).test(5L) ? Set.of(5L) : Set.of());

        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNull();
            assertThat(prepared.automatedReviewReadinessReport()).isNull();
        }

        assertThat(recordedDecisions(job)).singleElement().satisfies(decision -> {
            assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.WITHHELD);
            assertThat(decision.reason()).isEqualTo(ReviewWithholdings.CONSENT_WITHHELD);
        });
        verifyNoInteractions(keptCopies);
        verify(context, never()).prepare(any(), any());
        verify(files, never()).prepare(any(), any(), any(), any(), any());
    }

    /** One person's refusal covers the sources that hold their work, so a practice that reads others is reviewed. */
    @Test
    void shouldReviewThePracticesThatDoNotReadTheRefusedSource() {
        var job = RuntimeReviewTestData.job();
        var diff = reading(61L, "read-the-diff", "scm.pull-request.diff");
        var comments = reading(62L, "read-the-comments", "scm.pull-request.comments");
        when(assignments.load(job)).thenReturn(List.of(diff, comments));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, diff));
        var strict = strictHandler(job, PULL_REQUEST);
        refuseSource(PullRequestContentSource.DIFF);
        storeEndsWithheldPractices(job);

        try (var prepared = strict.prepareInputs(job)) {
            assertThat(Objects.requireNonNull(prepared.automatedReviewReadinessReport())
                            .decisions())
                    .singleElement()
                    .satisfies(decision -> {
                        assertThat(decision.practiceSlug()).isEqualTo(comments.practiceSlug());
                        assertThat(decision.ready()).isTrue();
                    });
            // The comments practice was captured again without the refused source.
            assertThat(Objects.requireNonNull(prepared.folderIndex()).sources())
                    .extracting(capture -> capture.kind().value())
                    .containsExactlyInAnyOrder("scm.pull-request.comments", "scm.pull-request.core");
        }

        var decisions = allRecordedDecisions(job);
        assertThat(decisions).hasSize(2);
        assertThat(decisions)
                .filteredOn(decision -> decision.practiceId() == 61L)
                .singleElement()
                .satisfies(decision -> {
                    assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.WITHHELD);
                    assertThat(decision.reason()).isEqualTo(ReviewWithholdings.CONSENT_WITHHELD);
                });
        assertThat(decisions)
                .filteredOn(decision -> decision.practiceId() == 62L)
                .singleElement()
                .satisfies(decision -> {
                    assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.READY);
                    assertThat(decision.reason()).isNull();
                });
        verify(files, times(2)).beginPersonCapture(job);
        verify(files, times(1)).abortPersonCapture(job);
        verify(catalog).inject(any(), eq(List.of(comments)), eq(Map.of()));
    }

    /** A practice that reads several sources is withheld whole when any one is refused. */
    @Test
    void shouldWithholdAPracticeWhoseReadsIncludeTheRefusedSourceAmongOthers() {
        var job = RuntimeReviewTestData.job();
        var both = practice(
                RuntimeReviewTestData.assignment(5L, null),
                PULL_REQUEST,
                63L,
                "read-both",
                new PracticeReads(
                        "3.3.0",
                        List.of(
                                read("scm.pull-request.core", ReadNeed.REQUIRED),
                                read("scm.pull-request.comments", ReadNeed.OPTIONAL),
                                read("scm.pull-request.diff", ReadNeed.OPTIONAL))));
        when(assignments.load(job)).thenReturn(List.of(both));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, both));
        var strict = strictHandler(job, PULL_REQUEST);
        refuseSource(PullRequestContentSource.DIFF);
        storeEndsWithheldPractices(job);

        try (var prepared = strict.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNull();
        }

        assertThat(recordedDecisions(job)).singleElement().satisfies(decision -> {
            assertThat(decision.practiceId()).isEqualTo(63L);
            assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.WITHHELD);
            assertThat(decision.reason()).isEqualTo(ReviewWithholdings.CONSENT_WITHHELD);
        });
        verify(catalog, never()).inject(any(), any(), any());
    }

    /** A named refusal that reaches the handler inside another exception still withholds the practice that reads it. */
    @Test
    void shouldFindANamedConsentRefusalWrappedInAnotherException() {
        var job = prepare(true);
        var original = RuntimeReviewTestData.assignment(5L, null);
        var refusal = new ItemCaptureException(
                ItemCaptureCode.CONSENT_WITHHELD, "A contributor has withheld permission to process this work");
        doThrow(new IllegalStateException(
                        "The capture failed",
                        new CaptureConsentRefusedException(new SourceKind("docs.document.core"), refusal)))
                .when(context)
                .prepare(any(), any());
        storeEndsWithheldPractices(job);

        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNull();
        }

        assertThat(recordedDecisions(job)).singleElement().satisfies(decision -> {
            assertThat(decision.practiceId()).isEqualTo(original.practice().practiceId());
            assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.WITHHELD);
            assertThat(decision.reason()).isEqualTo(ReviewWithholdings.CONSENT_WITHHELD);
        });
        verify(files).abortPersonCapture(job);
    }

    /** A refusal that names no source cannot show which practices it covers, so the attempt fails, withholding none. */
    @Test
    void shouldFailOnAConsentRefusalThatNamesNoSource() {
        var job = prepare(true);
        doThrow(new IllegalStateException(
                        "The capture failed",
                        new ItemCaptureException(
                                ItemCaptureCode.CONSENT_WITHHELD,
                                "A contributor has withheld permission to process this work")))
                .when(context)
                .prepare(any(), any());
        storeEndsWithheldPractices(job);

        assertThatThrownBy(() -> handler.prepareInputs(job)).isInstanceOf(IllegalStateException.class);

        verify(members, never()).capture(anyLong(), any(), any(), anyInt(), any(), any());
        verify(files).abortPersonCapture(job);
    }

    /** A refusal that no open practice reads would repeat on every pass, so it ends the attempt as a failure. */
    @Test
    void shouldFailWhenNoOpenPracticeReadsTheRefusedSource() {
        var job = prepare(true);
        refuseCapture(PullRequestContentSource.DIFF);

        assertThatThrownBy(() -> handler.prepareInputs(job)).isInstanceOf(CaptureConsentRefusedException.class);

        verify(members, never()).capture(anyLong(), any(), any(), anyInt(), any(), any());
        verify(files).abortPersonCapture(job);
    }

    /** The item itself cannot be read when its channel or a participant has not allowed it, so no practice runs. */
    @Test
    void shouldWithholdEveryOpenPracticeWhenThePinnedItemIsRefusedForConsent() {
        var job = prepare(true);
        var original = RuntimeReviewTestData.assignment(5L, null);
        doThrow(new ItemCaptureException(ItemCaptureCode.CONSENT_WITHHELD, "A participant's consent is not active"))
                .when(source)
                .pin(any(), any());

        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNull();
            assertThat(prepared.automatedReviewReadinessReport()).isNull();
        }

        assertThat(recordedDecisions(job)).singleElement().satisfies(decision -> {
            assertThat(decision.practiceId()).isEqualTo(original.practice().practiceId());
            assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.WITHHELD);
            assertThat(decision.reason()).isEqualTo(ReviewWithholdings.CONSENT_WITHHELD);
        });
        verifyNoInteractions(keptCopies);
        verify(files, never()).beginPersonCapture(job);
        verify(context, never()).prepare(any(), any());
    }

    /** A pin that failed for any other reason still ends the attempt as a preparation failure. */
    @Test
    void shouldNotWithholdWhenThePinFailedForAnyOtherReason() {
        var job = prepare(true);
        doThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Thread is no longer stored"))
                .when(source)
                .pin(any(), any());

        assertThatThrownBy(() -> handler.prepareInputs(job)).isInstanceOf(ItemCaptureException.class);

        verify(members, never()).capture(anyLong(), any(), any(), anyInt(), any(), any());
    }

    /** A capture that failed for any other reason still ends the attempt as a preparation failure. */
    @Test
    void shouldNotWithholdWhenTheCaptureFailedForAnyOtherReason() {
        var job = prepare(true);
        doThrow(new ItemCaptureException(ItemCaptureCode.CAPTURE_FAILED, "The capture failed"))
                .when(context)
                .prepare(any(), any());

        assertThatThrownBy(() -> handler.prepareInputs(job))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.CAPTURE_FAILED));

        verify(members, never()).capture(anyLong(), any(), any(), anyInt(), any(), any());
        verify(files).abortPersonCapture(job);
    }

    /**
     * A scan's practice of the item itself is judged as the item: its capture is whole, with no file grant and no
     * version composer, and the runner gets the item's scope.
     */
    @Test
    void shouldCaptureTheItemWholeWhenAScanJudgesAPracticeOfTheItemItself() {
        var job = prepare(true);
        var assignment = RuntimeReviewTestData.assignment(null, null);
        when(assignments.load(job)).thenReturn(List.of(assignment));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.SCAN, assignment));
        var itemHandler = new DefaultReviewExecutionHandler(
                assignments,
                new AttemptItems(List.of(source), writers, memberAi),
                context,
                files,
                members,
                items,
                List.of(),
                mapper,
                Clock.fixed(NOW, ZoneOffset.UTC),
                new AppliesWhenEvaluator(List.of(new ScmCapturedApplicability(mapper))),
                sourceCatalog,
                new AttemptCopies(
                        files,
                        keptCopies,
                        new ReadyPracticeInputs(
                                new PracticeCatalogInjector(mapper),
                                new PracticeScriptInputs(mapper),
                                new WorkflowInputs(mock(PracticeWorkflows.class), mapper)),
                        mapper));

        try (var prepared = itemHandler.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNotNull();
        }

        ArgumentCaptor<CaptureRequest> request = ArgumentCaptor.captor();
        verify(context).prepare(any(), request.capture());
        assertThat(request.getValue().scanPaths())
                .as("the whole item, not a file's grant")
                .isNull();
        ArgumentCaptor<PreparedEvidence> captured = ArgumentCaptor.captor();
        verify(files).prepare(eq(job), captured.capture(), any(), any(), any());
        var staged = captured.getValue().files();
        assertThat(mapper.readTree(staged.get(SandboxLayout.PRACTICES_PREFIX + "index.json"))
                        .get(0)
                        .has("contextPaths"))
                .isFalse();
        var script =
                mapper.readTree(staged.get(SandboxLayout.PRACTICE_SCRIPT_PRACTICES_PREFIX + "clear-names.inputs.json"));
        assertThat(script.path("scope").path("kind").asString()).isEqualTo("ITEM");
        assertThat(script.path("about").isNull()).isTrue();
        assertDecision(job, ReviewPracticeStatus.READY);
    }

    @Test
    void scanStagesTheVersionBoundGrantInsteadOfExpandingCapturedFiles() {
        var job = prepare(true);
        var assignment = PracticeCatalogInjectorTest.scanAssignment();
        when(assignments.load(job)).thenReturn(List.of(assignment));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.SCAN, assignment));
        var composer = mock(ScanItemVersions.class);
        when(composer.kinds()).thenReturn(Set.of(assignment.item().kind()));
        when(composer.contextPaths(assignment.item(), assignment.version(), List.of("docs/*.md")))
                .thenReturn(List.of("docs/rules.md"));
        var scanHandler = new DefaultReviewExecutionHandler(
                assignments,
                new AttemptItems(List.of(source), writers, memberAi),
                context,
                files,
                members,
                items,
                List.of(composer),
                mapper,
                Clock.fixed(NOW, ZoneOffset.UTC),
                new AppliesWhenEvaluator(List.of(new ScmCapturedApplicability(mapper))),
                sourceCatalog,
                new AttemptCopies(
                        files,
                        keptCopies,
                        new ReadyPracticeInputs(
                                new PracticeCatalogInjector(mapper),
                                new PracticeScriptInputs(mapper),
                                new WorkflowInputs(mock(PracticeWorkflows.class), mapper)),
                        mapper));
        try (var prepared = scanHandler.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNotNull();
        }
        ArgumentCaptor<PreparedEvidence> captured = ArgumentCaptor.captor();
        verify(files).prepare(eq(job), captured.capture(), any(), any(), any());
        var staged = captured.getValue().files();
        var index = mapper.readTree(staged.get(SandboxLayout.PRACTICES_PREFIX + "index.json"))
                .get(0);
        assertThat(index.path("contextPaths")).isEqualTo(mapper.valueToTree(List.of("docs/rules.md")));
        ArgumentCaptor<CaptureRequest> request = ArgumentCaptor.captor();
        verify(context).prepare(any(), request.capture());
        assertThat(request.getValue().scanPaths()).containsExactly("docs/rules.md");
        var script =
                mapper.readTree(staged.get(SandboxLayout.PRACTICE_SCRIPT_PRACTICES_PREFIX + "clear-names.inputs.json"));
        assertThat(script.path("scope").path("version").asString())
                .isEqualTo(assignment.version().value());
        assertThat(script.path("about").isNull()).isTrue();
    }

    @Test
    void shouldRefuseAScanWithoutItsDomainVersionComposer() {
        var job = RuntimeReviewTestData.job();
        var assignment = PracticeCatalogInjectorTest.scanAssignment();
        when(assignments.load(job)).thenReturn(List.of(assignment));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.SCAN, assignment));
        when(source.supports(assignment.item())).thenReturn(true);
        when(source.pin(assignment.item(), assignment.version())).thenReturn(mock(ItemSnapshot.class));
        assertThatThrownBy(() -> handler.prepareInputs(job))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The scan item needs exactly one version composer");
        verifyNoInteractions(context, files);
    }

    @Test
    void captureRefusalRecordsWithheldAndNeverInventsAResult() {
        var job = prepare(false);
        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNotNull();
        }
        assertThat(recordedDecisions(job)).singleElement().satisfies(decision -> {
            assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.WITHHELD);
            assertThat(decision.reason()).isEqualTo(ReviewStopReason.READINESS_REFUSED.name());
        });
        verify(files)
                .prepare(
                        eq(job),
                        any(),
                        argThat(report ->
                                report != null && report.decisions().stream().noneMatch(report::runs)),
                        any(),
                        any());
        verify(catalog).inject(any(), eq(List.of()), eq(Map.of()));
        verify(source, never()).record(any(), any());
        verify(files, never()).abortPersonCapture(job);
    }

    private ReviewJob prepareApplicability(boolean available, Set<String> paths) {
        var job = prepare(true);
        var oldAssignment = RuntimeReviewTestData.assignment(5L, null);
        var old = oldAssignment.practice();
        var kind = new ItemKind("scm.pull_request");
        var d = DefinitionTestFixtures.definition(
                kind, old.definition().name(), old.definition().criteria(), null);
        var oldItem = oldAssignment.item();
        var item = new ItemRef(
                oldItem.workspaceId(), oldItem.itemId(), kind, oldItem.sourceId(), oldItem.parentId(), oldItem.path());
        var definition = new PracticeDefinition(
                d.name(),
                d.reviewOn(),
                new AppliesWhen(
                        List.of(new AppliesWhenClause(List.of("**/*.swift"), null, null, null)),
                        "The change touches no Swift file."),
                d.about(),
                new PracticeReads(
                        "3.3.0",
                        List.of(new PracticeReadSource(new SourceKind("scm.pull-request.diff"), ReadNeed.REQUIRED))),
                d.reviewedBy(),
                d.criteria(),
                d.script(),
                d.scan(),
                d.lineNotes(),
                d.guidance(),
                null);
        var assignment = new ReviewAssignmentSnapshot(
                oldAssignment.id(),
                item,
                oldAssignment.version(),
                oldAssignment.developerId(),
                oldAssignment.practiceSlug(),
                new PinnedPractice(
                        old.practiceId(),
                        old.practiceVersionId(),
                        definition,
                        old.reviewDigest(),
                        old.method(),
                        old.level()));
        when(assignments.load(job)).thenReturn(List.of(assignment));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        when(source.supports(item)).thenReturn(true);
        var diff = new SourceKind("scm.pull-request.diff");
        SourceCaptureState state = available
                ? new SourceCaptureState.Available(
                        SourceContentState.NON_EMPTY,
                        SourceCompleteness.COMPLETE,
                        new SourceCaptureFacts(NOW, null, null, "base:head"))
                : new SourceCaptureState.Unavailable(SourceAbsenceReason.NO_PROVIDER);
        var manifest = new JobFolderIndex(
                new SourceContractVersion("3.3.0"),
                "a".repeat(64),
                assignment.item().kind().value(),
                NOW,
                List.of(new SourceCapture(
                        diff,
                        state,
                        EvidenceSnapshotFixtures.citation(diff),
                        available
                                ? List.of(new CapturedSource(
                                        "context/change.json", "application/json", "a".repeat(64), 1))
                                : List.of())),
                List.of(),
                List.of(),
                List.of());
        var pinned = mock(ItemSnapshot.class);
        when(source.pin(assignment.item(), assignment.version())).thenReturn(pinned);
        var captured = available
                ? Map.of(
                        "context/change.json",
                        mapper.writeValueAsBytes(mapper.createObjectNode()
                                .put("base_sha", "a".repeat(40))
                                .put("head_sha", "b".repeat(40))
                                .put("diff", "+changed();\n")
                                .set("changed_paths", mapper.valueToTree(paths))))
                : Map.<String, byte[]>of();
        when(context.prepare(eq(pinned), any())).thenReturn(new PreparedEvidence(captured, manifest));
        when(source.record(eq(pinned), any()))
                .thenReturn(mapper.createObjectNode().put("title", "Captured change"));
        when(files.prepare(eq(job), any(), any(), any(), any()))
                .thenAnswer(
                        call -> new PreparedJobInputs(Map.of(), List.of(), List.of(), manifest, call.getArgument(2)));
        return job;
    }

    @Test
    void shouldExcludeAProvenNonmatchingPracticeFromTheSandboxWithoutRefusingCapture() {
        var job = prepareApplicability(true, Set.of("src/Main.java"));
        try (var prepared = handler.prepareInputs(job)) {
            var report = prepared.automatedReviewReadinessReport();
            assertThat(report).isNotNull();
            assertThat(report.decisions().getFirst().ready()).isTrue();
            assertThat(Objects.requireNonNull(report.applicability().get("clear-names"))
                            .absent())
                    .isTrue();
            assertThat(Objects.requireNonNull(report.applicability().get("clear-names"))
                            .otherwise())
                    .isEqualTo("The change touches no Swift file.");
        }
        verify(catalog).inject(any(), eq(List.of()), eq(Map.of()));
        assertDecision(job, ReviewPracticeStatus.READY);
    }

    @Test
    void shouldReviewThePracticeWhenAChangedPathMatches() {
        var job = prepareApplicability(true, Set.of("src/App.swift"));
        try (var prepared = handler.prepareInputs(job)) {
            var report = prepared.automatedReviewReadinessReport();
            assertThat(report).isNotNull();
            assertThat(Objects.requireNonNull(report.applicability().get("clear-names"))
                            .absent())
                    .isFalse();
        }
        ArgumentCaptor<List<ReviewAssignmentSnapshot>> staged = ArgumentCaptor.captor();
        verify(catalog).inject(any(), staged.capture(), eq(Map.of()));
        assertThat(staged.getValue())
                .singleElement()
                .satisfies(assignment -> assertThat(assignment.practiceSlug()).isEqualTo("clear-names"));
    }

    @Test
    void shouldKeepTheCaptureFailureWhenTheApplicabilitySourceIsUnavailable() {
        var job = prepareApplicability(false, Set.of());
        handler.prepareInputs(job).close();
        assertDecision(job, ReviewPracticeStatus.WITHHELD);
        var facts = ArgumentCaptor.forClass(PreparedEvidence.class);
        var report = ArgumentCaptor.forClass(AutomatedReviewReadinessReport.class);
        verify(files).prepare(eq(job), facts.capture(), report.capture(), any(), any());
        assertThat(report.getValue().applicability()).isEmpty();
        assertThat(report.getValue().decisions().getFirst().reasonCodes())
                .contains(AutomatedReviewReadinessReason.DECLARED_EVIDENCE_INSUFFICIENT);
    }

    private ReviewCaptureDecision assertDecision(ReviewJob job, ReviewPracticeStatus expected) {
        ArgumentCaptor<List<ReviewCaptureDecision>> decisions = ArgumentCaptor.captor();
        verify(members)
                .capture(
                        eq(1L),
                        eq(job.getReviewId()),
                        eq(job.getId()),
                        eq(job.getAttempt()),
                        any(),
                        decisions.capture());
        var decision = decisions.getValue().getFirst();
        assertThat(decision.status()).isEqualTo(expected);
        return decision;
    }

    @ParameterizedTest
    @EnumSource(
            value = SourceAbsenceReason.class,
            names = {"REPOSITORY_FETCH_FAILED", "REVIEW_VERSION_UNAVAILABLE"})
    void shouldRunAvailablePracticesAndWithholdOnlyRequiredRepositoryReads(SourceAbsenceReason reason) {
        var job = RuntimeReviewTestData.job();
        var original = RuntimeReviewTestData.assignment(5L, null);
        var core = new SourceKind("scm.pull-request.core");
        var tree = new SourceKind("scm.repository.tree");
        var available = practice(
                original,
                PULL_REQUEST,
                original.practice().practiceId(),
                original.practiceSlug(),
                new PracticeReads("3.3.0", List.of(new PracticeReadSource(core, ReadNeed.REQUIRED))));
        var withheld = practice(
                original,
                PULL_REQUEST,
                41L,
                "repository-practice",
                new PracticeReads("3.3.0", List.of(new PracticeReadSource(tree, ReadNeed.REQUIRED))));
        when(assignments.load(job)).thenReturn(List.of(available, withheld));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, available));
        when(source.supports(available.item())).thenReturn(true);
        var snapshot = mock(ItemSnapshot.class);
        when(source.pin(available.item(), available.version())).thenReturn(snapshot);
        when(source.record(eq(snapshot), any()))
                .thenReturn(mapper.createObjectNode().put("title", "Captured work"));
        var manifest = new JobFolderIndex(
                new SourceContractVersion("3.3.0"),
                "a".repeat(64),
                available.item().kind().value(),
                NOW,
                List.of(
                        new SourceCapture(
                                core,
                                new SourceCaptureState.Available(
                                        SourceContentState.EMPTY,
                                        SourceCompleteness.COMPLETE,
                                        new SourceCaptureFacts(NOW, null, null, "base:head")),
                                EvidenceSnapshotFixtures.citation(core),
                                List.of()),
                        new SourceCapture(
                                tree,
                                new SourceCaptureState.Unavailable(reason),
                                EvidenceSnapshotFixtures.citation(tree),
                                List.of())),
                List.of(),
                List.of(),
                List.of());
        when(context.prepare(eq(snapshot), any())).thenReturn(new PreparedEvidence(Map.of(), manifest));
        when(files.prepare(eq(job), any(), any(), any(), any()))
                .thenReturn(new PreparedJobInputs(Map.of(), List.of(), List.of(), manifest, null));

        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNotNull();
        }

        ArgumentCaptor<List<ReviewCaptureDecision>> decisions = ArgumentCaptor.captor();
        verify(members)
                .capture(
                        eq(1L),
                        eq(job.getReviewId()),
                        eq(job.getId()),
                        eq(job.getAttempt()),
                        any(),
                        decisions.capture());
        assertThat(decisions.getValue())
                .satisfiesExactly(
                        decision -> assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.READY), decision -> {
                            assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.WITHHELD);
                            assertThat(decision.facts()
                                            .path("sourceChecks")
                                            .get(0)
                                            .path("reasonCodes"))
                                    .isEqualTo(mapper.valueToTree(
                                            List.of(SourceReadinessReason.SOURCE_NOT_AVAILABLE.name(), reason.name())));
                        });
        verify(catalog).inject(any(), eq(List.of(available)), eq(Map.of()));
    }

    /**
     * ADR 0086 § Update 2026-11-17: a result depends on the sources its practice declares, the item's record that every
     * practice's inputs carry, and the change and the checkout. A source it does not declare can change without ending
     * it.
     */
    @Test
    void shouldRecordForEachPracticeOnlyItsOwnSourcesWithTheItemRecordAndTheCheckout() {
        var job = RuntimeReviewTestData.job();
        var original = RuntimeReviewTestData.assignment(5L, null);
        var core = new SourceKind("scm.pull-request.core");
        var tree = new SourceKind("scm.repository.tree");
        var threads = new SourceKind("scm.review-threads");
        var readsCore = practice(
                original,
                PULL_REQUEST,
                original.practice().practiceId(),
                original.practiceSlug(),
                new PracticeReads("3.3.0", List.of(new PracticeReadSource(core, ReadNeed.REQUIRED))));
        var readsThreads = practice(
                original,
                PULL_REQUEST,
                41L,
                "discussion-practice",
                new PracticeReads("3.3.0", List.of(new PracticeReadSource(threads, ReadNeed.REQUIRED))));
        when(assignments.load(job)).thenReturn(List.of(readsCore, readsThreads));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, readsCore));
        when(source.supports(readsCore.item())).thenReturn(true);
        var snapshot = mock(ItemSnapshot.class);
        when(source.pin(readsCore.item(), readsCore.version())).thenReturn(snapshot);
        when(source.record(eq(snapshot), any()))
                .thenReturn(mapper.createObjectNode().put("title", "Captured work"));
        var manifest = new JobFolderIndex(
                new SourceContractVersion("3.3.0"),
                "a".repeat(64),
                readsCore.item().kind().value(),
                NOW,
                List.of(
                        new SourceCapture(
                                core,
                                new SourceCaptureState.Available(
                                        SourceContentState.EMPTY,
                                        SourceCompleteness.COMPLETE,
                                        new SourceCaptureFacts(NOW, null, null, null)),
                                EvidenceSnapshotFixtures.citation(core),
                                List.of()),
                        new SourceCapture(
                                tree,
                                new SourceCaptureState.Available(
                                        SourceContentState.EMPTY,
                                        SourceCompleteness.COMPLETE,
                                        new SourceCaptureFacts(NOW, null, null, "head")),
                                EvidenceSnapshotFixtures.citation(tree),
                                List.of()),
                        new SourceCapture(
                                threads,
                                new SourceCaptureState.Available(
                                        SourceContentState.EMPTY,
                                        SourceCompleteness.COMPLETE,
                                        new SourceCaptureFacts(NOW, null, null, null)),
                                EvidenceSnapshotFixtures.citation(threads),
                                List.of())),
                List.of(),
                List.of(),
                List.of());
        when(context.prepare(eq(snapshot), any())).thenReturn(new PreparedEvidence(Map.of(), manifest));
        when(files.prepare(eq(job), any(), any(), any(), any()))
                .thenReturn(new PreparedJobInputs(Map.of(), List.of(), List.of(), manifest, null));

        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNotNull();
        }

        ArgumentCaptor<List<ReviewCaptureDecision>> decisions = ArgumentCaptor.captor();
        verify(members)
                .capture(
                        eq(1L),
                        eq(job.getReviewId()),
                        eq(job.getId()),
                        eq(job.getAttempt()),
                        any(),
                        decisions.capture());
        assertThat(decisions.getValue())
                .hasSize(2)
                .allSatisfy(decision -> assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.READY));
        // A bot's comment changes the discussion: it ends the result of the practice that reads the discussion, and
        // never the result of a practice that does not.
        assertThat(fingerprinted(decisions.getValue(), readsCore))
                .containsExactlyInAnyOrder(core.value(), tree.value());
        assertThat(fingerprinted(decisions.getValue(), readsThreads))
                .as("its own source, the item's record, and the checkout that every session reads")
                .containsExactlyInAnyOrder(threads.value(), core.value(), tree.value());
    }

    private static List<String> fingerprinted(
            List<ReviewCaptureDecision> decisions, ReviewAssignmentSnapshot practice) {
        return List.copyOf(decisions.stream()
                .filter(decision -> decision.practiceId() == practice.practice().practiceId())
                .findFirst()
                .orElseThrow()
                .facts()
                .path(ReviewCaptureDecision.SOURCE_FINGERPRINTS)
                .propertyNames());
    }

    /**
     * A first attempt whose practices read the diff and not the repository, as a merge review of the issue-traceability
     * group alone: merge-confirms-the-linked-issue-outcome and defers-review-asks-into-tracked-work read the diff, and
     * merges-only-after-approval reads neither. It captures what they declare and no checkout; the sandbox derives the
     * change view from the captured diff (pi-change.spec.ts).
     */
    @Test
    void shouldCaptureOnlyTheDeclaredSourcesForAFirstAttemptWhosePracticesReadTheDiffButNotTheRepository() {
        var job = RuntimeReviewTestData.job();
        var original = RuntimeReviewTestData.assignment(5L, null);
        var core = new SourceKind("scm.pull-request.core");
        var diff = new SourceKind("scm.pull-request.diff");
        var reads = new PracticeReads(
                "3.3.0",
                List.of(
                        new PracticeReadSource(core, ReadNeed.REQUIRED),
                        new PracticeReadSource(diff, ReadNeed.REQUIRED)));
        var confirmsOutcome =
                practice(original, PULL_REQUEST, original.practice().practiceId(), original.practiceSlug(), reads);
        var defersAsks = practice(original, PULL_REQUEST, 42L, "defers-review-asks-into-tracked-work", reads);
        var onlyAfterApproval = practice(
                original,
                PULL_REQUEST,
                43L,
                "merges-only-after-approval",
                new PracticeReads("3.3.0", List.of(new PracticeReadSource(core, ReadNeed.REQUIRED))));
        when(assignments.load(job)).thenReturn(List.of(confirmsOutcome, defersAsks, onlyAfterApproval));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, confirmsOutcome));
        when(source.supports(confirmsOutcome.item())).thenReturn(true);
        var snapshot = mock(ItemSnapshot.class);
        when(source.pin(confirmsOutcome.item(), confirmsOutcome.version())).thenReturn(snapshot);
        when(source.record(eq(snapshot), any()))
                .thenReturn(mapper.createObjectNode().put("title", "Captured work"));
        var manifest = new JobFolderIndex(
                new SourceContractVersion("3.3.0"),
                "a".repeat(64),
                confirmsOutcome.item().kind().value(),
                NOW,
                List.of(core, diff).stream()
                        .map(kind -> new SourceCapture(
                                kind,
                                new SourceCaptureState.Available(
                                        SourceContentState.EMPTY,
                                        SourceCompleteness.COMPLETE,
                                        new SourceCaptureFacts(NOW, null, null, "head")),
                                EvidenceSnapshotFixtures.citation(kind),
                                List.of()))
                        .toList(),
                List.of(),
                List.of(),
                List.of());
        when(context.prepare(eq(snapshot), any())).thenReturn(new PreparedEvidence(Map.of(), manifest));
        when(files.prepare(eq(job), any(), any(), any(), any()))
                .thenReturn(new PreparedJobInputs(Map.of(), List.of(), List.of(), manifest, null));

        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNotNull();
        }

        ArgumentCaptor<CaptureRequest> request = ArgumentCaptor.captor();
        verify(context).prepare(eq(snapshot), request.capture());
        assertThat(request.getValue().sources())
                .as("nothing beyond what the practices declare: no checkout, no consent of the repository's committers")
                .containsExactlyInAnyOrder(core, diff);
        ArgumentCaptor<List<ReviewCaptureDecision>> decisions = ArgumentCaptor.captor();
        verify(members)
                .capture(
                        eq(1L),
                        eq(job.getReviewId()),
                        eq(job.getId()),
                        eq(job.getAttempt()),
                        any(),
                        decisions.capture());
        assertThat(decisions.getValue())
                .as("a diff without a tree is a normal input: every practice runs")
                .hasSize(3)
                .allSatisfy(decision -> assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.READY));
    }

    @Test
    void optionalCaptureAbsenceDoesNotWithholdAnOtherwiseReadyPractice() {
        var job = prepare(ReadNeed.OPTIONAL, null);
        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNotNull();
        }
        assertDecision(job, ReviewPracticeStatus.READY);
    }

    @Test
    void aCompleteReadCannotTurnAPartialCaptureIntoACleanClaim() {
        var partial = new SourceCaptureState.Available(
                SourceContentState.EMPTY,
                SourceCompleteness.PARTIAL,
                new SourceCaptureFacts(NOW, null, null, "docs:one"),
                List.of("The capture did not include every comment."));
        var job = prepare(ReadNeed.COMPLETE, partial);
        handler.prepareInputs(job).close();
        assertDecision(job, ReviewPracticeStatus.WITHHELD);
    }

    @Test
    void shouldRunAPracticeThatNeedsASourceCompleteWhenItLacksOnlyRefusedWords() {
        var job = prepare(ReadNeed.COMPLETE, wordsLeftOut(List.of(LeftOutWords.LIMITATION)));
        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNotNull();
        }
        var facts = assertDecision(job, ReviewPracticeStatus.READY).facts();
        assertThat(ReviewCaptureDecision.notRead(facts, List.of()))
                .as("the document is the reviewed work, so its gap shows although the result names no source")
                .isEqualTo("Part of the work was not read.");
    }

    @Test
    void shouldWithholdThatPracticeWhenTheSourceLacksAnythingBesidesRefusedWords() {
        var job =
                prepare(ReadNeed.COMPLETE, wordsLeftOut(List.of("DISCUSSION_NOT_READ_WHOLE", LeftOutWords.LIMITATION)));
        handler.prepareInputs(job).close();
        assertDecision(job, ReviewPracticeStatus.WITHHELD);
    }

    private static SourceCaptureState wordsLeftOut(List<String> limitations) {
        return new SourceCaptureState.Available(
                SourceContentState.NON_EMPTY,
                SourceCompleteness.PARTIAL,
                new SourceCaptureFacts(NOW, null, null, "docs:one"),
                limitations);
    }

    @Test
    void shouldStageSavedBytesOnceAndGoOnWithTheirCopyOnAnotherAttempt() {
        var job = RuntimeReviewTestData.job();
        var assignment = documentPractice(ReadNeed.REQUIRED);
        var document = new SourceKind("docs.document.core");
        var state = new SourceCaptureState.Available(
                SourceContentState.EMPTY,
                SourceCompleteness.COMPLETE,
                new SourceCaptureFacts(NOW, null, null, "docs:one"));
        var manifest = new JobFolderIndex(
                new SourceContractVersion("3.2.0"),
                "a".repeat(64),
                assignment.item().kind().value(),
                NOW,
                List.of(new SourceCapture(document, state, EvidenceSnapshotFixtures.citation(document), List.of())),
                List.of(),
                List.of(),
                List.of());
        var expiry = NOW.plusSeconds(600);
        var work = "saved work".getBytes(StandardCharsets.UTF_8);
        var saved = new SavedTrialInputs.Prepared(
                new PreparedEvidence(Map.of("context/saved.txt", work), manifest),
                mapper.createObjectNode().put("title", "Saved title"));
        savedTrial(job, assignment);
        when(assignments.checkSavedTrial(job)).thenReturn(expiry);
        when(assignments.prepareSavedTrial(job)).thenReturn(saved);
        when(files.prepare(eq(job), any(), any(), any(), eq(expiry)))
                .thenAnswer(call -> new PreparedJobInputs(Map.of(), List.of(), List.of(), manifest, null));
        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isEqualTo(manifest);
        }
        var copy = keptCopy(job, assignment, mapper.createObjectNode());
        var rebuilt = new PreparedJobInputs(Map.of(), List.of(), List.of(), manifest, null);
        when(files.reuse(eq(job), eq(copy), any(), any(), any(), eq(expiry))).thenReturn(Optional.of(rebuilt));
        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared).isSameAs(rebuilt);
        }
        ArgumentCaptor<PreparedEvidence> captured = ArgumentCaptor.captor();
        verify(files).prepare(eq(job), captured.capture(), any(), any(), eq(expiry));
        assertThat(captured.getValue().files().get("context/saved.txt")).isEqualTo(work);
        assertThat(captured.getValue().files()).doesNotContainKey("copy/inputs.json");
        verify(files).beginPersonCapture(job);
        verify(source, never()).pin(any(), any());
        verify(source, never()).record(any(), any());
        verifyNoInteractions(context);
    }

    @Test
    void shouldNotAskForTheKeptCopyWhenTheTrialMayNotReadItsCase() {
        var job = RuntimeReviewTestData.job();
        savedTrial(job, documentPractice(ReadNeed.REQUIRED));
        var paused = new ReviewSourceNotReadyException("Access to this case is paused.");
        when(assignments.checkSavedTrial(job)).thenThrow(paused);

        assertThatThrownBy(() -> handler.prepareInputs(job)).isSameAs(paused);

        verifyNoInteractions(keptCopies, files);
    }

    private void savedTrial(ReviewJob job, ReviewAssignmentSnapshot assignment) {
        when(assignments.review(job))
                .thenReturn(new ReviewSnapshot(
                        assignment.id().reviewId(),
                        1,
                        assignment.item(),
                        ReviewKind.TRIAL,
                        assignment.version(),
                        ReviewOrigin.TRIAL,
                        1,
                        List.of(assignment.practice())));
        when(assignments.load(job)).thenReturn(List.of(assignment));
        when(source.supports(assignment.item())).thenReturn(true);
        when(assignments.savedTrial(job)).thenReturn(true);
    }

    /** A trial can review another developer's work. What an earlier review said about that work is not among its files. */
    @Test
    void shouldStageOnlyTheWorkAndThePracticeForATrial() {
        var job = prepare(true);
        var original = RuntimeReviewTestData.assignment(5L, null);
        var assignment = practice(
                original,
                original.item(),
                original.practice().practiceId(),
                original.practiceSlug(),
                new PracticeReads("3.3.0", List.of(read("docs.document.core", ReadNeed.REQUIRED))));
        when(assignments.load(job)).thenReturn(List.of(assignment));
        when(assignments.review(job))
                .thenReturn(new ReviewSnapshot(
                        assignment.id().reviewId(),
                        1,
                        assignment.item(),
                        ReviewKind.TRIAL,
                        assignment.version(),
                        ReviewOrigin.TRIAL,
                        1,
                        List.of(assignment.practice())));
        var trial = new DefaultReviewExecutionHandler(
                assignments,
                new AttemptItems(List.of(source), writers, memberAi),
                context,
                files,
                members,
                items,
                List.of(),
                mapper,
                Clock.fixed(NOW, ZoneOffset.UTC),
                new AppliesWhenEvaluator(List.of(new ScmCapturedApplicability(mapper))),
                sourceCatalog,
                new AttemptCopies(
                        files,
                        keptCopies,
                        new ReadyPracticeInputs(
                                new PracticeCatalogInjector(mapper),
                                new PracticeScriptInputs(mapper),
                                new WorkflowInputs(mock(PracticeWorkflows.class), mapper)),
                        mapper));

        try (var prepared = trial.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNotNull();
        }

        ArgumentCaptor<PreparedEvidence> captured = ArgumentCaptor.captor();
        verify(files).prepare(eq(job), captured.capture(), any(), any(), any());
        var staged = captured.getValue().files();
        var inputs = SandboxLayout.PRACTICE_SCRIPT_PRACTICES_PREFIX + "clear-names.inputs.json";
        assertThat(staged)
                .containsOnlyKeys(
                        SandboxLayout.TASK_ENVELOPE_FILENAME,
                        SandboxLayout.PRACTICES_PREFIX + "index.json",
                        SandboxLayout.PRACTICES_PREFIX + "clear-names.md",
                        inputs);
        assertThat(mapper.readTree(staged.get(inputs)).propertyNames())
                .containsExactlyInAnyOrder("contractVersion", "kind", "item", "about", "practice", "scope", "review");
    }

    private static ReviewAssignmentSnapshot practice(
            ReviewAssignmentSnapshot original, ItemRef item, long practiceId, String slug, PracticeReads reads) {
        var old = original.practice();
        var d = old.definition();
        var definition = new PracticeDefinition(
                d.name(),
                d.reviewOn(),
                d.appliesWhen(),
                d.about(),
                reads,
                d.reviewedBy(),
                d.criteria(),
                d.script(),
                d.scan(),
                d.lineNotes(),
                d.guidance(),
                null);
        return new ReviewAssignmentSnapshot(
                new ReviewAssignmentId(original.id().reviewId(), practiceId, item.itemId()),
                item,
                original.version(),
                original.developerId(),
                slug,
                new PinnedPractice(
                        practiceId, practiceId + 1, definition, old.reviewDigest(), old.method(), old.level()));
    }

    private static PracticeReadSource read(String source, ReadNeed need) {
        return new PracticeReadSource(new SourceKind(source), need);
    }

    /** The retained legacy practice: one optional read is absent from the 3.0.0 catalog. */
    private static ReviewAssignmentSnapshot legacyWikiPractice(ReviewAssignmentSnapshot original) {
        return practice(
                original,
                PULL_REQUEST,
                41L,
                "keep-linked-wiki-docs-consistent",
                new PracticeReads(
                        "3.3.0",
                        List.of(
                                read("scm.pull-request.core", ReadNeed.COMPLETE),
                                read("scm.pull-request.diff", ReadNeed.COMPLETE),
                                read("scm.linked-work-items", ReadNeed.OPTIONAL),
                                read("scm.repository.tree", ReadNeed.OPTIONAL),
                                read("outline.documents", ReadNeed.OPTIONAL))));
    }

    /** A handler behind the real capture boundary and the real 3.0.0 source catalog. */
    private DefaultReviewExecutionHandler strictHandler(ReviewJob job, ItemRef item) {
        when(source.supports(item)).thenReturn(true);
        var snapshot = ItemFixtures.snapshot(item, Map.of()).build();
        when(source.pin(eq(item), any())).thenReturn(snapshot);
        when(source.capture(eq(snapshot), any())).thenAnswer(call -> CaptureContribution.empty());
        when(source.record(eq(snapshot), any()))
                .thenReturn(mapper.createObjectNode().put("title", "Captured work"));
        when(files.prepare(eq(job), any(), any(), any(), any())).thenAnswer(call -> {
            PreparedEvidence evidence = call.getArgument(1);
            return new PreparedJobInputs(Map.of(), List.of(), List.of(), evidence.manifest(), call.getArgument(2));
        });
        return new DefaultReviewExecutionHandler(
                assignments,
                new AttemptItems(List.of(source), writers, memberAi),
                new ItemEvidenceCapture(
                        List.of(source), sourceCatalog, new JobFolderIndexBuilder(sourceCatalog, mapper, clock)),
                files,
                members,
                items,
                List.of(),
                mapper,
                clock,
                new AppliesWhenEvaluator(List.of(new ScmCapturedApplicability(mapper))),
                sourceCatalog,
                new AttemptCopies(
                        files,
                        keptCopies,
                        new ReadyPracticeInputs(
                                catalog,
                                new PracticeScriptInputs(mapper),
                                new WorkflowInputs(mock(PracticeWorkflows.class), mapper)),
                        mapper));
    }

    /** A practice on the pull request that reads its core record and, optionally, one more source. */
    private static ReviewAssignmentSnapshot reading(long practiceId, String slug, String source) {
        return practice(
                RuntimeReviewTestData.assignment(5L, null),
                PULL_REQUEST,
                practiceId,
                slug,
                new PracticeReads(
                        "3.3.0",
                        List.of(read("scm.pull-request.core", ReadNeed.REQUIRED), read(source, ReadNeed.OPTIONAL))));
    }

    /** The item's source refuses {@code refused} for a person's consent and captures every other source. */
    private void refuseSource(SourceKind refused) {
        doAnswer(call -> {
                    CaptureRequest request = call.getArgument(1);
                    if (request.sources().contains(refused)) {
                        throw new ItemCaptureException(
                                ItemCaptureCode.CONSENT_WITHHELD,
                                "A contributor has withheld permission to process this work");
                    }
                    return CaptureContribution.empty();
                })
                .when(source)
                .capture(any(), any());
    }

    /** The capture boundary reports that {@code refused} stopped for a person's consent. */
    private void refuseCapture(SourceKind refused) {
        var refusal = new ItemCaptureException(
                ItemCaptureCode.CONSENT_WITHHELD, "A contributor has withheld permission to process this work");
        doThrow(new CaptureConsentRefusedException(refused, refusal))
                .when(context)
                .prepare(any(), any());
    }

    /** The store ends a practice once capture records it withheld, so a later pass reads only the open ones. */
    private void storeEndsWithheldPractices(ReviewJob job) {
        var ended = new HashSet<Long>();
        when(members.endedPractices(1L, job.getReviewId(), job.getId())).thenAnswer(call -> Set.copyOf(ended));
        when(members.capture(eq(1L), eq(job.getReviewId()), eq(job.getId()), anyInt(), any(), any()))
                .thenAnswer(call -> {
                    List<ReviewCaptureDecision> decisions = call.getArgument(5);
                    decisions.stream()
                            .filter(decision -> decision.status() == ReviewPracticeStatus.WITHHELD)
                            .forEach(decision -> ended.add(decision.practiceId()));
                    return Set.<Long>of();
                });
    }

    private List<ReviewCaptureDecision> allRecordedDecisions(ReviewJob job) {
        ArgumentCaptor<List<ReviewCaptureDecision>> decisions = ArgumentCaptor.captor();
        verify(members, atLeastOnce())
                .capture(
                        eq(1L),
                        eq(job.getReviewId()),
                        eq(job.getId()),
                        eq(job.getAttempt()),
                        any(),
                        decisions.capture());
        return decisions.getAllValues().stream().flatMap(List::stream).toList();
    }

    private List<ReviewCaptureDecision> recordedDecisions(ReviewJob job) {
        ArgumentCaptor<List<ReviewCaptureDecision>> decisions = ArgumentCaptor.captor();
        verify(members)
                .capture(
                        eq(1L),
                        eq(job.getReviewId()),
                        eq(job.getId()),
                        eq(job.getAttempt()),
                        any(),
                        decisions.capture());
        return decisions.getValue();
    }

    @Test
    void shouldReviewValidPracticesAndWithholdOneWhoseOptionalReadTheCatalogDoesNotKnow() {
        var job = RuntimeReviewTestData.job();
        var original = RuntimeReviewTestData.assignment(5L, null);
        var valid = practice(
                original,
                PULL_REQUEST,
                original.practice().practiceId(),
                original.practiceSlug(),
                new PracticeReads("3.3.0", List.of(read("scm.pull-request.core", ReadNeed.REQUIRED))));
        var legacy = legacyWikiPractice(original);
        when(assignments.load(job)).thenReturn(List.of(valid, legacy));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, valid));

        try (var prepared = strictHandler(job, PULL_REQUEST).prepareInputs(job)) {
            var report = Objects.requireNonNull(prepared.automatedReviewReadinessReport());
            assertThat(report.decisions()).singleElement().satisfies(decision -> {
                assertThat(decision.practiceSlug()).isEqualTo(valid.practiceSlug());
                assertThat(decision.ready()).isTrue();
            });
            // Only the valid practice's read is captured; the withheld practice's reads are not.
            assertThat(Objects.requireNonNull(prepared.folderIndex()).sources())
                    .extracting(capture -> capture.kind().value())
                    .containsExactly("scm.pull-request.core");
        }
        assertThat(recordedDecisions(job))
                .satisfiesExactlyInAnyOrder(
                        decision -> {
                            assertThat(decision.practiceId())
                                    .isEqualTo(valid.practice().practiceId());
                            assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.READY);
                        },
                        decision -> {
                            assertThat(decision.practiceId()).isEqualTo(41L);
                            assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.WITHHELD);
                            assertThat(decision.reason()).isEqualTo(ReviewWithholdings.SOURCE_CONTRACT_UNSUPPORTED);
                            assertThat(decision.facts().path("unsupportedSources"))
                                    .isEqualTo(mapper.readTree(
                                            "[{\"source\":\"outline.documents\",\"need\":\"OPTIONAL\"}]"));
                            assertThat(decision.facts().path("itemKind").asString())
                                    .isEqualTo("scm.pull_request");
                        });
        verify(catalog).inject(any(), eq(List.of(valid)), eq(Map.of()));
    }

    @Test
    void shouldWithholdPracticesPinnedToAnotherSourceContractOrItemKind() {
        var job = RuntimeReviewTestData.job();
        var original = RuntimeReviewTestData.assignment(5L, null);
        var valid = practice(
                original,
                PULL_REQUEST,
                original.practice().practiceId(),
                original.practiceSlug(),
                new PracticeReads("3.3.0", List.of(read("scm.pull-request.core", ReadNeed.REQUIRED))));
        var olderContract = practice(
                original,
                PULL_REQUEST,
                51L,
                "older-contract",
                new PracticeReads("1.3.0", List.of(read("scm.pull-request.core", ReadNeed.REQUIRED))));
        var otherItemKind = practice(
                original,
                PULL_REQUEST,
                61L,
                "issue-practice",
                new PracticeReads("3.3.0", List.of(read("scm.issue.core", ReadNeed.REQUIRED))));
        when(assignments.load(job)).thenReturn(List.of(valid, olderContract, otherItemKind));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, valid));

        try (var prepared = strictHandler(job, PULL_REQUEST).prepareInputs(job)) {
            assertThat(Objects.requireNonNull(prepared.automatedReviewReadinessReport())
                            .decisions())
                    .extracting(decision -> decision.practiceSlug())
                    .containsExactly(valid.practiceSlug());
        }
        var decisions = recordedDecisions(job);
        var older = decisions.stream()
                .filter(d -> d.practiceId() == 51L)
                .findFirst()
                .orElseThrow();
        assertThat(older.reason()).isEqualTo(ReviewWithholdings.SOURCE_CONTRACT_UNSUPPORTED);
        assertThat(older.facts().path("sourceContract").asString()).isEqualTo("1.3.0");
        assertThat(older.facts().path("currentSourceContract").asString()).isEqualTo("3.3.0");
        var issue = decisions.stream()
                .filter(d -> d.practiceId() == 61L)
                .findFirst()
                .orElseThrow();
        assertThat(issue.status()).isEqualTo(ReviewPracticeStatus.WITHHELD);
        assertThat(issue.facts()
                        .path("unsupportedSources")
                        .get(0)
                        .path("source")
                        .asString())
                .isEqualTo("scm.issue.core");
    }

    @Test
    void shouldWithholdWithoutCapturingWhenNoAssignedPracticeCanBeCaptured() {
        var job = RuntimeReviewTestData.job();
        var legacy = legacyWikiPractice(RuntimeReviewTestData.assignment(5L, null));
        when(assignments.load(job)).thenReturn(List.of(legacy));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, legacy));
        var strict = strictHandler(job, PULL_REQUEST);

        try (var prepared = strict.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNull();
            assertThat(prepared.automatedReviewReadinessReport()).isNull();
        }
        assertThat(recordedDecisions(job)).singleElement().satisfies(decision -> {
            assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.WITHHELD);
            assertThat(decision.reason()).isEqualTo(ReviewWithholdings.SOURCE_CONTRACT_UNSUPPORTED);
        });
        verify(source, never()).pin(any(), any());
        verify(files, never()).beginPersonCapture(job);
    }

    @Test
    void shouldAssessAScanAgainstItsScanReads() {
        var job = RuntimeReviewTestData.job();
        var original = PracticeCatalogInjectorTest.scanAssignment();
        var d = original.practice().definition();
        var scan = Objects.requireNonNull(d.scan());
        var definition = new PracticeDefinition(
                d.name(),
                d.reviewOn(),
                d.appliesWhen(),
                d.about(),
                d.reads(),
                d.reviewedBy(),
                d.criteria(),
                d.script(),
                new ScanDefinition(
                        scan.itemKind(),
                        scan.include(),
                        scan.exclude(),
                        scan.context(),
                        new PracticeReads("3.3.0", List.of(read("outline.documents", ReadNeed.OPTIONAL)))),
                d.lineNotes(),
                d.guidance(),
                null);
        var p = original.practice();
        var assignment = new ReviewAssignmentSnapshot(
                original.id(),
                original.item(),
                original.version(),
                original.developerId(),
                original.practiceSlug(),
                new PinnedPractice(
                        p.practiceId(),
                        p.practiceVersionId(),
                        definition,
                        p.reviewDigest(),
                        p.method(),
                        PracticeLevel.MEMBER));
        when(assignments.load(job)).thenReturn(List.of(assignment));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.SCAN, assignment));
        var strict = strictHandler(job, assignment.item());

        strict.prepareInputs(job).close();
        assertThat(recordedDecisions(job))
                .singleElement()
                .satisfies(decision ->
                        assertThat(decision.reason()).isEqualTo(ReviewWithholdings.SOURCE_CONTRACT_UNSUPPORTED));
        verify(source, never()).pin(any(), any());
    }

    private static final ItemRef PULL_REQUEST_REVIEW =
            new ItemRef(1, 2, new ItemKind("scm.pull_request_review"), 21L, 20L, null);

    /** A practice on the item that reads its core record and declares these review events and About role. */
    private static ReviewAssignmentSnapshot declaring(
            ItemRef item, long practiceId, String slug, List<String> events, @Nullable AboutRole about) {
        var original = practice(
                RuntimeReviewTestData.assignment(5L, null),
                item,
                practiceId,
                slug,
                new PracticeReads("3.3.0", List.of(read("scm.pull-request.core", ReadNeed.REQUIRED))));
        var p = original.practice();
        var definition = DefinitionTestFixtures.withAbout(
                DefinitionTestFixtures.withReviewOn(
                        p.definition(),
                        new ReviewOn(events.stream().map(ItemEventName::new).toList(), Map.of())),
                about);
        return new ReviewAssignmentSnapshot(
                original.id(),
                item,
                original.version(),
                original.developerId(),
                slug,
                new PinnedPractice(
                        p.practiceId(), p.practiceVersionId(), definition, p.reviewDigest(), p.method(), p.level()));
    }

    /** A stored pull request practice about the author that only a submitted review could select automatically. */
    private static ReviewAssignmentSnapshot legacyReviewThoroughness() {
        return declaring(
                PULL_REQUEST,
                71L,
                "review-thoroughness",
                List.of("scm.pull_request_review.submitted"),
                AboutRole.AUTHOR);
    }

    @Test
    void shouldWithholdAPullRequestPracticeBoundToAReviewEventAndRequestedReviewTheValidOnes() {
        var job = RuntimeReviewTestData.job();
        // Requested reviews bypass event selection: neither valid practice needs its event to have occurred.
        var opened = declaring(PULL_REQUEST, 81L, "describe-the-change", List.of("scm.pull_request.opened"), null);
        var author = declaring(PULL_REQUEST, 82L, "link-the-issue", List.of(), AboutRole.AUTHOR);
        var legacy = legacyReviewThoroughness();
        when(assignments.load(job)).thenReturn(List.of(opened, legacy, author));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, opened));

        try (var prepared = strictHandler(job, PULL_REQUEST).prepareInputs(job)) {
            assertThat(Objects.requireNonNull(prepared.automatedReviewReadinessReport())
                            .decisions())
                    .extracting(decision -> decision.practiceSlug())
                    .containsExactlyInAnyOrder(opened.practiceSlug(), author.practiceSlug());
        }
        var decisions = recordedDecisions(job);
        assertThat(decisions)
                .filteredOn(decision -> decision.practiceId() != 71L)
                .extracting(decision -> decision.status())
                .containsExactly(ReviewPracticeStatus.READY, ReviewPracticeStatus.READY);
        assertThat(decisions)
                .filteredOn(decision -> decision.practiceId() == 71L)
                .singleElement()
                .satisfies(decision -> {
                    assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.WITHHELD);
                    assertThat(decision.reason()).isEqualTo(ReviewWithholdings.ITEM_CAPABILITY_UNSUPPORTED);
                    assertThat(decision.facts().path("itemKind").asString()).isEqualTo("scm.pull_request");
                    assertThat(decision.facts().path("unofferedEvents"))
                            .isEqualTo(mapper.readTree("[\"scm.pull_request_review.submitted\"]"));
                    // The pull request offers an author: only the event is unsupported.
                    assertThat(decision.facts().hasNonNull("unofferedAbout")).isFalse();
                });
        // The withheld practice is not staged for the model.
        verify(catalog).inject(any(), eq(List.of(opened, author)), eq(Map.of()));
    }

    @Test
    void shouldReviewAStoredPracticeBoundToAnOfferedEventThatAuthoringNoLongerBinds() {
        var job = RuntimeReviewTestData.job();
        // The pull request descriptor offers this event but authoring cannot bind it; the stored version stays
        // reviewable on request, and the event need not have occurred.
        var linked = declaring(
                PULL_REQUEST,
                101L,
                "close-linked-issues",
                List.of("scm.pull_request.linked_issue_updated"),
                AboutRole.AUTHOR);
        when(assignments.load(job)).thenReturn(List.of(linked));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, linked));

        try (var prepared = strictHandler(job, PULL_REQUEST).prepareInputs(job)) {
            assertThat(Objects.requireNonNull(prepared.automatedReviewReadinessReport())
                            .decisions())
                    .singleElement()
                    .satisfies(decision -> assertThat(decision.ready()).isTrue());
        }
        assertThat(recordedDecisions(job)).singleElement().satisfies(decision -> {
            assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.READY);
            assertThat(decision.reason()).isNull();
        });
        verify(catalog).inject(any(), eq(List.of(linked)), eq(Map.of()));
    }

    @Test
    void shouldReviewAReviewPracticeAboutTheReviewerAndWithholdOneAboutTheAuthor() {
        var job = RuntimeReviewTestData.job();
        var reviewer = declaring(
                PULL_REQUEST_REVIEW,
                91L,
                "review-thoroughness",
                List.of("scm.pull_request_review.submitted"),
                AboutRole.REVIEWER);
        var author = declaring(
                PULL_REQUEST_REVIEW,
                92L,
                "author-review",
                List.of("scm.pull_request_review.submitted"),
                AboutRole.AUTHOR);
        when(assignments.load(job)).thenReturn(List.of(reviewer, author));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, reviewer));

        try (var prepared = strictHandler(job, PULL_REQUEST_REVIEW).prepareInputs(job)) {
            assertThat(Objects.requireNonNull(prepared.automatedReviewReadinessReport())
                            .decisions())
                    .singleElement()
                    .satisfies(decision -> assertThat(decision.practiceSlug()).isEqualTo(reviewer.practiceSlug()));
        }
        assertThat(recordedDecisions(job))
                .satisfiesExactlyInAnyOrder(
                        decision -> {
                            assertThat(decision.practiceId()).isEqualTo(91L);
                            assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.READY);
                        },
                        decision -> {
                            assertThat(decision.practiceId()).isEqualTo(92L);
                            assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.WITHHELD);
                            assertThat(decision.reason()).isEqualTo(ReviewWithholdings.ITEM_CAPABILITY_UNSUPPORTED);
                            assertThat(decision.facts().path("unofferedEvents").isEmpty())
                                    .isTrue();
                            assertThat(decision.facts().path("unofferedAbout").asString())
                                    .isEqualTo("AUTHOR");
                        });
        verify(catalog).inject(any(), eq(List.of(reviewer)), eq(Map.of()));
    }

    @Test
    void shouldWithholdWithoutCapturingWhenEveryPracticeDeclaresWhatItsItemKindDoesNotOffer() {
        var job = RuntimeReviewTestData.job();
        var legacy = legacyReviewThoroughness();
        when(assignments.load(job)).thenReturn(List.of(legacy));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, legacy));
        var strict = strictHandler(job, PULL_REQUEST);

        try (var prepared = strict.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNull();
            assertThat(prepared.automatedReviewReadinessReport()).isNull();
        }
        assertThat(recordedDecisions(job)).singleElement().satisfies(decision -> {
            assertThat(decision.status()).isEqualTo(ReviewPracticeStatus.WITHHELD);
            assertThat(decision.reason()).isEqualTo(ReviewWithholdings.ITEM_CAPABILITY_UNSUPPORTED);
        });
        verify(source, never()).pin(any(), any());
        verify(files, never()).beginPersonCapture(job);
        verify(catalog, never()).inject(any(), any(), any());
    }
}
