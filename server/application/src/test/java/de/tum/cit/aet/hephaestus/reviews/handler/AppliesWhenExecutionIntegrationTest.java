package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.practices.catalog.BundledPracticeCatalogLoader;
import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.version.AppliesWhen;
import de.tum.cit.aet.hephaestus.practices.version.AppliesWhenClause;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.AppliesWhenEvaluator;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptInputs;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.context.ItemEvidenceCapture;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.context.JobFolderIndexBuilder;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.job.PracticeScriptRunRecorderFixtures;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.job.ScriptRunRepository;
import de.tum.cit.aet.hephaestus.reviews.metrics.SourceGapMeters;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractResultAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewWriters;
import de.tum.cit.aet.hephaestus.reviews.review.admission.CandidateEvidenceVerifier;
import de.tum.cit.aet.hephaestus.reviews.review.admission.ReviewOutputService;
import de.tum.cit.aet.hephaestus.reviews.runtime.PiResultParser;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStartCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.ScriptRunStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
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
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.GeneralReviewCommentContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewRepositoryPreparer;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCaptureContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCaptureFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCapturedApplicability;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.ErasedGitLabReviews;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class AppliesWhenExecutionIntegrationTest extends AbstractResultAdmissionIntegrationTest {
    private static final String OTHERWISE = "The change touches no Swift file.";
    private static final SourceKind DIFF = new SourceKind("scm.pull-request.diff");

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewService reviews;

    @Autowired
    ReviewRepository reviewRows;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    ReviewJobRepository jobs;

    @Autowired
    ReviewJobAssignments assignments;

    @Autowired
    ReviewAssignmentStore members;

    @Autowired
    AdmittedResultQuery proof;

    @Autowired
    ResultStore store;

    @Autowired
    ResultRepository results;

    @Autowired
    ReviewPracticeRepository practices;

    @Autowired
    ReviewItemRepository reviewItems;

    @Autowired
    PracticeRepository practiceRows;

    @Autowired
    PracticeVersionRepository versionRows;

    @Autowired
    PracticeVersionService practiceVersions;

    @Autowired
    ItemDescriptorRegistry descriptors;

    @Autowired
    JsonMapper mapper;

    @Autowired
    ClasspathSourceCatalogRegistry catalogs;

    @Autowired
    BundledPracticeCatalogLoader bundled;

    @Autowired
    ScriptRunRepository scriptRuns;

    @Autowired
    MeterRegistry meters;

    @Autowired
    PullRequestRepository mirroredPullRequests;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    RepositoryRepository repositories;

    @Autowired
    IdentityProviderRepository providers;

    @Autowired
    ItemRepository items;

    @Autowired
    ConnectionRepository connections;

    @Autowired
    RepositoryToMonitorRepository monitors;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JobEvidenceFiles evidenceFiles;

    @Autowired
    EvidenceReceipts receipts;

    @Autowired
    AttemptInputs inputs;

    @Autowired
    PersonAiChoices aiChoices;

    @Autowired
    PersonDataCopyRecorder recorder;

    private final JobEvidenceFiles files = mock(JobEvidenceFiles.class);
    private final KeptCopies keptCopies = mock(KeptCopies.class);
    private final PracticeWorkflows workflows = mock(PracticeWorkflows.class);
    private final EvidenceFileReads reads = mock(EvidenceFileReads.class);
    private final ItemEvidenceCapture context = mock(ItemEvidenceCapture.class);
    private final ItemSource source = mock(ItemSource.class);

    @BeforeEach
    void setup() {
        databaseTestUtils.cleanDatabase();
        when(custody.find(anyLong(), anyList()))
                .thenAnswer(call -> new HistoryCustody(true, false, List.of(), List.of(), call.getArgument(1)));
        when(custody.findDuringCapture(anyLong(), any(), any()))
                .thenAnswer(call ->
                        receipts.custody(call.getArgument(0), List.of(call.<UUID>getArgument(1)), call.getArgument(2)));
    }

    private ReviewAdmissionData.Pending pending() {
        return pending(swiftPractice());
    }

    private static PracticeDefinition swiftPractice() {
        var d = DefinitionTestFixtures.definition();
        return new PracticeDefinition(
                d.name(),
                d.reviewOn(),
                new AppliesWhen(List.of(new AppliesWhenClause(List.of("**/*.swift"), null, null, null)), OTHERWISE),
                d.about(),
                new PracticeReads("3.2.0", List.of(new PracticeReadSource(DIFF, ReadNeed.REQUIRED))),
                d.reviewedBy(),
                d.criteria(),
                d.script(),
                d.scan(),
                d.lineNotes(),
                d.guidance(),
                null);
    }

    private ReviewAdmissionData.Pending pending(PracticeDefinition definition) {
        return pending(data.scenario(definition));
    }

    private ReviewAdmissionData.Pending pending(ReviewIntegrationData.Scenario scenario) {
        var pending =
                admissions.pending(scenario, Instant.now(), scenario.account().getId());
        running(pending, 1);
        return pending;
    }

    /** Runs the pending review's job at {@code attempt}, as the runtime reports it. */
    private void running(ReviewAdmissionData.Pending pending, int attempt) {
        admissions.running(pending, attempt);
        when(runtime.runtime(pending.review().getWorkspaceId(), pending.review().getId()))
                .thenReturn(Optional.of(new ReviewRuntimeSnapshot(List.of(new ReviewJobSnapshot(
                        pending.jobId(),
                        ReviewJobStatus.RUNNING,
                        attempt,
                        ProcessingStatus.PENDING,
                        Instant.now(),
                        Instant.now(),
                        null,
                        null,
                        null,
                        "test-trace")))));
    }

    private DefaultReviewExecutionHandler handler(ReviewJob job, boolean available, Set<String> paths) {
        var assignment = assignments.load(job).getFirst();
        var snapshot = ItemFixtures.snapshot(assignment.item(), Map.of())
                .version(assignment.version())
                .build();
        when(source.supports(assignment.item())).thenReturn(true);
        when(source.pin(assignment.item(), assignment.version())).thenReturn(snapshot);
        SourceCaptureState state = available
                ? new SourceCaptureState.Available(
                        SourceContentState.NON_EMPTY,
                        SourceCompleteness.COMPLETE,
                        new SourceCaptureFacts(Instant.now(), null, null, "base:head"))
                : new SourceCaptureState.Unavailable(SourceAbsenceReason.NO_PROVIDER);
        var manifest = new JobFolderIndex(
                new SourceContractVersion("3.2.0"),
                "a".repeat(64),
                assignment.item().kind().value(),
                Instant.now(),
                List.of(new SourceCapture(
                        DIFF,
                        state,
                        EvidenceSnapshotFixtures.citation(DIFF),
                        available
                                ? List.of(new CapturedSource(
                                        "context/change.json", "application/json", "a".repeat(64), 1))
                                : List.of())),
                List.of(),
                List.of(),
                List.of());
        var captured = available
                ? Map.of(
                        "context/change.json",
                        mapper.writeValueAsBytes(mapper.createObjectNode()
                                .put("base_sha", "a".repeat(40))
                                .put("head_sha", "b".repeat(40))
                                .put("diff", "+changed();\n")
                                .set("changed_paths", mapper.valueToTree(paths))),
                        SandboxLayout.MANIFEST_PATH,
                        mapper.writeValueAsBytes(manifest))
                : Map.<String, byte[]>of();
        when(context.prepare(eq(snapshot), any())).thenReturn(new PreparedEvidence(captured, manifest));
        captureFiles(job);
        if (available && paths.stream().anyMatch(path -> path.endsWith(".swift")))
            when(source.record(eq(snapshot), any()))
                    .thenReturn(mapper.createObjectNode().put("title", "Captured change"));
        return handler(context);
    }

    private DefaultReviewExecutionHandler handler(ItemEvidenceCapture contexts) {
        return handler(contexts, files, keptCopies);
    }

    private DefaultReviewExecutionHandler handler(
            ItemEvidenceCapture contexts, JobEvidenceFiles files, KeptCopies keptCopies) {
        return new DefaultReviewExecutionHandler(
                assignments,
                new AttemptItems(List.of(source), mock(ReviewWriters.class), mock(ReviewMemberAiPolicy.class)),
                contexts,
                files,
                members,
                descriptors,
                List.of(),
                mapper,
                Clock.systemUTC(),
                new AppliesWhenEvaluator(List.of(new ScmCapturedApplicability(mapper))),
                catalogs,
                new AttemptCopies(
                        files,
                        keptCopies,
                        new ReadyPracticeInputs(
                                new PracticeCatalogInjector(mapper),
                                new PracticeScriptInputs(mapper),
                                new WorkflowInputs(workflows, mapper)),
                        mapper));
    }

    /**
     * The lost capture recorded its decisions on a copy that nobody published, so the older copy is still the job's. Its
     * files are not what those decisions are about.
     */
    @Test
    void shouldTakeANewCopyForEveryPracticeWhenTheLastCaptureDiedBeforeItPublished() {
        var pending = pending();
        assignRemaining(pending);
        var sources = mock(ReviewJobAssignments.class);
        var kept = keptCopies(sources);
        var first = jobs.findById(pending.jobId()).orElseThrow();
        assertThat(assignments.load(first)).hasSize(2);
        assertThat(handler(first, true, Set.of("App.swift"))).isNotNull();
        handler(context, evidenceFiles, kept).prepareInputs(first).close();
        UUID published = currentCopy(pending);
        assertThat(checkedOn(pending)).containsExactly(published);

        running(pending, 2);
        var dying = jobs.findById(pending.jobId()).orElseThrow();
        assertThat(kept.usable(dying, assignments.load(dying)))
                .as("the next attempt could go on with the published copy")
                .isPresent();
        when(sources.startCurrentness(any(), any())).thenReturn(new PracticeStartCheck(Currentness.STALE, null));
        var lost = mock(JobEvidenceFiles.class, delegatesTo(evidenceFiles));
        doThrow(new IllegalStateException("The server died")).when(lost).prepare(any(), any(), any(), any(), any());
        var dies = handler(context, lost, kept);
        assertThatThrownBy(() -> dies.prepareInputs(dying)).hasMessage("The server died");
        assertThat(currentCopy(pending)).isEqualTo(published);
        assertThat(checkedOn(pending)).hasSize(1).doesNotContain(published);

        when(sources.startCurrentness(any(), any())).thenReturn(PracticeStartCheck.current());
        running(pending, 3);
        var next = jobs.findById(pending.jobId()).orElseThrow();
        assertThat(kept.usable(next, assignments.load(next))).isEmpty();
        handler(context, evidenceFiles, kept).prepareInputs(next).close();

        assertThat(currentCopy(pending)).isNotEqualTo(published);
        assertThat(checkedOn(pending))
                .as("every practice of the review is checked on the one new copy")
                .containsExactly(currentCopy(pending));
    }

    /** The run of a package belongs to one attempt, so the kept copy never holds it. */
    @Test
    void shouldStageOnlyTheOpenPracticeOfARunWhenTheNextAttemptGoesOnWithTheCopy() {
        var pending = pending();
        assignRemaining(pending);
        var kept = keptCopies(mock(ReviewJobAssignments.class));
        var first = jobs.findById(pending.jobId()).orElseThrow();
        var both = assignments.load(first);
        checkedByOnePackage(pending, both);
        assertThat(handler(first, true, Set.of("App.swift"))).isNotNull();
        JsonNode before;
        try (var prepared = handler(context, evidenceFiles, kept).prepareInputs(first)) {
            before = run(prepared);
        }
        var copy = currentCopy(pending);
        assertThat(before.path("assignments")).hasSize(2);

        var ended = both.getFirst();
        members.withhold(
                pending.review().getWorkspaceId(), ended.id(), CandidateRefusal.MALFORMED_CANDIDATE, "No valid result");
        running(pending, 2);
        var next = jobs.findById(pending.jobId()).orElseThrow();
        try (var prepared = handler(context, evidenceFiles, kept).prepareInputs(next)) {
            var after = run(prepared);
            assertThat(after.path("identity")).isEqualTo(before.path("identity"));
            assertThat(after.path("assignments"))
                    .containsExactly(before.path("assignments").get(1));
        }
        assertThat(currentCopy(pending)).as("the attempt went on with the copy").isEqualTo(copy);
    }

    /** What the host needs to start the review's only run, in the folder of the attempt. */
    private JsonNode run(PreparedJobInputs prepared) {
        return mapper.readTree(Objects.requireNonNull(prepared.filesOnDisk().get("inputs/workflows/0/run.json")));
    }

    /** Stores one run that checks {@code practices} with one package. */
    private void checkedByOnePackage(ReviewAdmissionData.Pending pending, List<ReviewAssignmentSnapshot> practices) {
        long packageId = 50;
        var workflow = new PinnedWorkflow.Workflow(
                packageId,
                "hand-off",
                1,
                "Hand-off",
                "d".repeat(64),
                true,
                List.of(new PinnedWorkflow.Step("check-practice", "Checking the practice")),
                Map.of());
        var pinned = practices.stream()
                .collect(Collectors.toMap(
                        assignment -> assignment.practice().practiceVersionId(),
                        assignment -> new PinnedWorkflow(assignment.practiceSlug(), workflow)));
        when(workflows.pinned(anyLong(), any())).thenReturn(pinned);
        when(workflows.files(anyLong(), eq(packageId))).thenReturn(Map.of("workflow.ts", "export {};\n"));
        var run = new WorkflowInvocation(
                packageId,
                practices.stream()
                        .map(assignment -> assignment.practice().practiceId())
                        .toList());
        jdbc.update(
                "UPDATE review SET checks=jsonb_set(checks,'{invocations}',CAST(? AS jsonb)) WHERE workspace_id=? AND id=?",
                mapper.writeValueAsString(List.of(run)),
                pending.review().getWorkspaceId(),
                pending.review().getId());
    }

    private KeptCopies keptCopies(ReviewJobAssignments sources) {
        when(sources.startCurrentness(any(), any())).thenReturn(PracticeStartCheck.current());
        return new KeptCopies(
                receipts, inputs, sources, aiChoices, RuntimeReviewTestData.models(600), Clock.systemUTC());
    }

    /** Gives the job a second practice of the same kind. */
    private void assignRemaining(ReviewAdmissionData.Pending pending) {
        long remaining = Objects.requireNonNull(practiceVersions
                .create(new PracticeVersionService.NewPractice(
                        pending.review().getWorkspaceId(),
                        "remaining-" + UUID.randomUUID().toString().substring(0, 8),
                        pending.scenario().item().getKind(),
                        swiftPractice(),
                        null,
                        0,
                        pending.scenario().account().getId()))
                .getId());
        admissions.assigned(pending, practiceRows.findById(remaining).orElseThrow());
    }

    private UUID currentCopy(ReviewAdmissionData.Pending pending) {
        return Objects.requireNonNull(
                jobs.findById(pending.jobId()).orElseThrow().getEvidenceCopyId());
    }

    /** The copies that the review's practices name. */
    private List<UUID> checkedOn(ReviewAdmissionData.Pending pending) {
        return jdbc.query(
                "SELECT DISTINCT evidence_copy_id FROM review_item WHERE workspace_id=? AND job_id=?",
                (row, number) -> Objects.requireNonNull(row.getObject(1, UUID.class)),
                pending.review().getWorkspaceId(),
                pending.jobId());
    }

    private void captureFiles(ReviewJob job) {
        when(files.prepare(eq(job), any(), any(), any(), any())).thenAnswer(call -> {
            PreparedEvidence evidence = call.getArgument(1);
            var capture = mapper.createObjectNode();
            capture.set("manifest", mapper.valueToTree(evidence.manifest()));
            capture.set("readiness", mapper.valueToTree(call.getArgument(2)));
            capture.set("index", mapper.readTree(evidence.files().get(SandboxLayout.PRACTICES_PREFIX + "index.json")));
            job.setCapture(capture);
            return new PreparedJobInputs(Map.of(), List.of(), List.of(), evidence.manifest(), call.getArgument(2));
        });
    }

    private ReviewAdmissionData.Pending pendingScm(
            PracticeDefinition definition, IdentityProviderType providerType, @Nullable Boolean whole) {
        var scenario = data.scenario(definition);
        var provider = providers.saveAndFlush(
                new IdentityProvider(providerType, "https://" + UUID.randomUUID() + ".example.com"));
        var repository = new Repository();
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setNativeId(1L);
        repository.setName("repo");
        repository.setNameWithOwner("example/repo");
        repository.setHtmlUrl("https://example.com/repo");
        repository.setPushedAt(Instant.now());
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repositories.saveAndFlush(repository);
        var pullRequest = new PullRequest();
        pullRequest.setProviderId(Objects.requireNonNull(provider.getId()));
        pullRequest.setNativeId(1L);
        pullRequest.setRepository(repository);
        pullRequest.setNumber(1);
        pullRequest.setState(Issue.State.OPEN);
        pullRequest.setTitle("Explain the branch");
        mirroredPullRequests.saveAndFlush(pullRequest);
        long sourceId = Objects.requireNonNull(pullRequest.getId());
        if (whole != null) mirroredPullRequests.recordDiscussionRead(sourceId, whole);
        var parent = new Item();
        parent.setWorkspaceId(scenario.workspace().getId());
        parent.setKind(new ItemKind("scm.repository"));
        parent.setSourceId(repository.getId());
        parent.setCreatedAt(Instant.now());
        items.saveAndFlush(parent);
        var item = new Item();
        item.setWorkspaceId(scenario.workspace().getId());
        item.setKind(scenario.item().getKind());
        item.setSourceId(sourceId);
        item.setParentId(parent.getId());
        item.setCreatedAt(Instant.now());
        items.saveAndFlush(item);
        return pending(new ReviewIntegrationData.Scenario(
                scenario.workspace(), scenario.account(), scenario.practice(), item));
    }

    private void monitorScm(ReviewAdmissionData.Pending pending) {
        var work = mirroredPullRequests
                .findByIdWithRepository(
                        Objects.requireNonNull(pending.scenario().item().getSourceId()))
                .orElseThrow();
        var repository = Objects.requireNonNull(work.getRepository());
        var provider = providers.findById(repository.getProviderId()).orElseThrow();
        var kind = IntegrationKind.valueOf(provider.getType().name());
        ConnectionConfig config = provider.getType() == IdentityProviderType.GITHUB
                ? new GitHubPatConfig(provider.getServerUrl())
                : new GitLabConfig(provider.getServerUrl(), 1L, null);
        var connection = new Connection(pending.scenario().workspace().getId(), kind, config);

        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                pending.scenario().workspace(), repository.getNameWithOwner(), repository.getNativeId()));
    }

    private DefaultReviewExecutionHandler bundledHandler(ReviewJob job, boolean inlineCommentPresent) {
        var assignment = assignments.load(job).getFirst();
        var pullRequests = mirroredPullRequests;
        var inlineComments = mock(PullRequestReviewCommentRepository.class);
        var delivered = mock(DeliveredPullRequestCommentLookup.class);
        long sourceId = Objects.requireNonNull(assignment.item().sourceId());
        var pullRequest = pullRequests.findByIdWithRepository(sourceId).orElseThrow();
        var repository = Objects.requireNonNull(pullRequest.getRepository());
        when(delivered.findForPullRequest(anyLong(), eq(sourceId), any()))
                .thenReturn(new DeliveredPullRequestCommentLookup.CommentIds(Set.of(), Set.of(), Set.of()));
        var comment = new PullRequestReviewComment();
        var author = new User();
        author.setLogin("reviewer");
        comment.setAuthor(author);
        comment.setBody("Please explain this branch.");
        comment.setPath("src/Main.java");
        comment.setCreatedAt(Instant.now());
        when(inlineComments.findRecentWithContextByPullRequestId(eq(sourceId), any()))
                .thenReturn(inlineCommentPresent ? List.of(comment) : List.of());
        var pullCapture = new PullRequestContentSource(
                mapper,
                mock(GitRepositoryManager.class),
                pullRequests,
                inlineComments,
                mock(ReviewRepositoryPreparer.class),
                delivered);
        var reviews = mock(PullRequestReviewRepository.class);
        var threads = new ReviewThreadContentSource(
                mapper,
                pullRequests,
                mock(PullRequestReviewThreadRepository.class),
                reviews,
                delivered,
                new ErasedGitLabReviews(reviews, mock(IdentityProviderLookup.class)));
        var general = new GeneralReviewCommentContentSource(
                mapper, mock(IssueCommentRepository.class), pullRequests, delivered);
        var metadata = mapper.createObjectNode()
                .put("pull_request_id", sourceId)
                .put("repository_id", repository.getId())
                .put("title", "Explain the branch")
                .put("body", "Describe the change.");
        var fixture = ScmCaptureFixtures.context(metadata, assignment.item().workspaceId(), false);
        var snapshot = ItemFixtures.snapshot(assignment.item(), Map.of())
                .integration(new WorkspaceConnectionRef(
                        IntegrationKind.valueOf(providers
                                .findById(repository.getProviderId())
                                .orElseThrow()
                                .getType()
                                .name()),
                        assignment.item().workspaceId(),
                        null,
                        1L))
                .version(assignment.version())
                .build();
        when(source.supports(assignment.item())).thenReturn(true);
        when(source.pin(assignment.item(), assignment.version())).thenReturn(snapshot);
        when(source.capture(eq(snapshot), any())).thenAnswer(call -> {
            CaptureRequest request = call.getArgument(1);
            var capture = new ScmCaptureContext(
                    snapshot, request, fixture.work(), fixture.preparation(), fixture.capturedAt());
            if (request.sources().contains(ReviewThreadContentSource.KIND))
                return threads.capture(capture, request.sources());
            if (request.sources().contains(GeneralReviewCommentContentSource.KIND))
                return general.capture(capture, request.sources());
            // As the item source does, in one transaction: the record loads the pull request's labels and people.
            return transactions.execute(status -> pullCapture.capture(capture, request.sources()));
        });
        if (inlineCommentPresent)
            when(source.record(eq(snapshot), any()))
                    .thenAnswer(call -> transactions.execute(status -> PullRequestContentSource.workRecord(
                            pullRequests.findById(sourceId).orElseThrow(), fixture.work(), fixture.capturedAt())));
        captureFiles(job);
        return handler(new ItemEvidenceCapture(
                List.of(source), catalogs, new JobFolderIndexBuilder(catalogs, mapper, Clock.systemUTC())));
    }

    /** A mirror that a sync left unfinished shows no comments, which is no proof that nobody commented. */
    @ParameterizedTest
    @CsvSource({"GITHUB,false", "GITHUB,", "GITLAB,false", "GITLAB,"})
    void shouldStopWithItsReasonInsteadOfDoesNotApplyWhenTheDiscussionWasNotReadWhole(
            IdentityProviderType providerType, @Nullable Boolean whole) {
        var definition = bundled.catalog().practices().stream()
                .filter(p -> p.slug().equals("engaging-with-inline-review-comments"))
                .findFirst()
                .orElseThrow()
                .definition()
                .definition();
        var pending = pendingScm(definition, providerType, whole);
        var job = jobs.findById(pending.jobId()).orElseThrow();
        var handler = bundledHandler(job, false);

        try (var prepared = handler.prepareInputs(job)) {
            var report = Objects.requireNonNull(prepared.automatedReviewReadinessReport());
            assertThat(report.decisions()).noneMatch(report::runs);
            new ReviewJobOutput(
                            assignments,
                            reads,
                            mapper,
                            new ReviewOutputService(
                                    mock(CandidateEvidenceVerifier.class),
                                    store,
                                    mapper,
                                    catalogs,
                                    members,
                                    descriptors),
                            new SourceGapMeters(meters))
                    .seal(job, List.of());
        }
        assertThat(results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(
                        job.getWorkspaceId(), job.getReviewId()))
                .extracting(result -> result.getOutcome())
                .isEmpty();

        var practice = practices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        pending.scenario().practice().getId())
                .orElseThrow();
        assertThat(practice.getStatus()).isEqualTo(ReviewPracticeStatus.WITHHELD);
        assertThat(practice.getReason()).isEqualTo(ReviewStopReason.READINESS_REFUSED.name());
        var manifest = Objects.requireNonNull(mapper.treeToValue(
                Objects.requireNonNull(job.getCapture()).path("manifest"), JobFolderIndex.Retained.class));
        var kinds = Set.of(
                ReviewThreadContentSource.KIND,
                PullRequestContentSource.COMMENTS,
                GeneralReviewCommentContentSource.KIND);
        var discussions = manifest.sources().stream()
                .filter(capture -> kinds.contains(capture.kind()))
                .toList();
        assertThat(discussions)
                .hasSize(3)
                .allSatisfy(capture -> assertThat(capture.state())
                        .isInstanceOfSatisfying(SourceCaptureState.Available.class, available -> {
                            assertThat(available.completeness()).isEqualTo(SourceCompleteness.PARTIAL);
                            assertThat(available.limitations()).containsExactly("DISCUSSION_NOT_READ_WHOLE");
                        }));
        assertThat(Objects.requireNonNull(practice.getCaptureDecision())
                        .path("reasonCodes")
                        .toString())
                .contains("DECLARED_EVIDENCE_INSUFFICIENT");
        assertThat(Objects.requireNonNull(job.getCapture()).toString()).contains("DISCUSSION_NOT_READ_WHOLE");
        assertThat(proof.forAttempt(job.getWorkspaceId(), job.getReviewId(), job.getId(), job.getAttempt()))
                .isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"GITHUB,false", "GITHUB,true", "GITLAB,false", "GITLAB,true"})
    void shouldEvaluateTheBundledCommentPracticeThroughCapture(
            IdentityProviderType providerType, boolean inlineCommentPresent) {
        var definition = bundled.catalog().practices().stream()
                .filter(p -> p.slug().equals("engaging-with-inline-review-comments"))
                .findFirst()
                .orElseThrow()
                .definition()
                .definition();
        var pending = pendingScm(definition, providerType, true);
        // A GitLab discussion needs proof that the mirror stored every note.
        if (providerType == IdentityProviderType.GITLAB)
            jdbc.update(
                    "UPDATE issue SET discussion_unstored_notes = 'NONE' WHERE id = ?",
                    pending.scenario().item().getSourceId());
        var job = jobs.findById(pending.jobId()).orElseThrow();
        try (var prepared = bundledHandler(job, inlineCommentPresent).prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNotNull();
            assertThat(assignments.admissible(job)).hasSize(inlineCommentPresent ? 1 : 0);
            assertThat(Objects.requireNonNull(job.getCapture()).path("index").size())
                    .isEqualTo(inlineCommentPresent ? 1 : 0);
            var report = Objects.requireNonNull(prepared.automatedReviewReadinessReport());
            var check = report.applicability().values().iterator().next();
            assertThat(check.absent()).isEqualTo(!inlineCommentPresent);
            assertThat(check.clauses())
                    .extracting(c -> c.readFrom().value())
                    .containsExactlyInAnyOrder(
                            "scm.review-threads",
                            "scm.review-threads",
                            "scm.pull-request.comments",
                            "scm.general-review-comments");
            assertThat(check.clauses())
                    .extracting(c -> c.result())
                    .containsExactlyInAnyOrder(
                            AppliesWhenCheck.Result.NOT_FOUND,
                            AppliesWhenCheck.Result.NOT_FOUND,
                            AppliesWhenCheck.Result.NOT_FOUND,
                            inlineCommentPresent ? AppliesWhenCheck.Result.FOUND : AppliesWhenCheck.Result.NOT_FOUND);
            if (!inlineCommentPresent) {
                var output = new ReviewJobOutput(
                        assignments,
                        reads,
                        mapper,
                        new ReviewOutputService(
                                mock(CandidateEvidenceVerifier.class), store, mapper, catalogs, members, descriptors),
                        new SourceGapMeters(meters));
                var receipt = output.seal(job, List.of());
                assertThat(receipt.withheldItems()).isEmpty();
                assertThat(receipt.resultIds()).hasSize(1);
                ((ObjectNode) Objects.requireNonNull(job.getCapture())).set("admission", mapper.valueToTree(receipt));
                var resultId = Objects.requireNonNull(job.getCapture())
                        .path("admission")
                        .path("resultIds")
                        .get(0)
                        .asString();
                var recorded = results.findById(UUID.fromString(resultId)).orElseThrow();
                assertThat(recorded.getOutcome()).isEqualTo(ResultOutcome.DOES_NOT_APPLY);
                assertThat(recorded.getExplanation())
                        .isEqualTo(
                                Objects.requireNonNull(definition.appliesWhen()).otherwise());
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"GITHUB,", "GITHUB,false", "GITHUB,true", "GITLAB,", "GITLAB,false", "GITLAB,true"})
    void shouldIncludeUnreadDiscussionsInRepositoryRepairChecks(
            IdentityProviderType providerType, @Nullable Boolean whole) {
        var pending = pendingScm(DefinitionTestFixtures.definition(), providerType, whole);
        monitorScm(pending);
        long id = Objects.requireNonNull(pending.scenario().item().getSourceId());
        var mirror = mirroredPullRequests.findByIdWithRepository(id).orElseThrow();
        Instant readAt = Instant.now();
        mirror.setLastSyncAt(readAt);
        mirroredPullRequests.saveAndFlush(mirror);
        long repositoryId = Objects.requireNonNull(
                Objects.requireNonNull(mirror.getRepository()).getId());
        boolean recordedWhole = Boolean.TRUE.equals(whole);
        assertThat(jdbc.queryForObject(
                        "SELECT discussion_read_whole IS TRUE FROM issue WHERE id = ?", Boolean.class, id))
                .isEqualTo(recordedWhole);
        assertThat(mirroredPullRequests.existsUnfinishedDiscussionRead(repositoryId))
                .isEqualTo(!recordedWhole);
        assertThat(mirroredPullRequests.existsUnfinishedDiscussionReadSince(
                        pending.scenario().workspace().getId(), repositoryId, readAt.minusSeconds(1)))
                .isEqualTo(!recordedWhole);
        assertThat(mirroredPullRequests.existsUnfinishedDiscussionReadSince(
                        pending.scenario().workspace().getId(), repositoryId, readAt.plusSeconds(1)))
                .isFalse();
        long unrelatedWorkspace =
                data.scenario(DefinitionTestFixtures.definition()).workspace().getId();
        assertThat(mirroredPullRequests.existsUnfinishedDiscussionReadSince(
                        unrelatedWorkspace, repositoryId, readAt.minusSeconds(1)))
                .isFalse();
        var otherProvider =
                providerType == IdentityProviderType.GITHUB ? IdentityProviderType.GITLAB : IdentityProviderType.GITHUB;
        var other = pendingScm(DefinitionTestFixtures.definition(), otherProvider, whole);
        monitorScm(other);
        long otherProviderWorkspace = other.scenario().workspace().getId();
        assertThat(mirroredPullRequests.existsUnfinishedDiscussionReadSince(
                        otherProviderWorkspace, repositoryId, readAt.minusSeconds(1)))
                .isFalse();
        mirror.setDeletedAt(readAt);
        mirroredPullRequests.saveAndFlush(mirror);
        assertThat(mirroredPullRequests.existsUnfinishedDiscussionRead(repositoryId))
                .isFalse();
        assertThat(mirroredPullRequests.existsUnfinishedDiscussionReadSince(
                        pending.scenario().workspace().getId(), repositoryId, readAt.minusSeconds(1)))
                .isFalse();
    }

    @Test
    void shouldAdmitDoesNotApplyWithTheAuthoredReasonWhenChangedPathsDoNotMatch() {
        var pending = pending();
        var job = jobs.findById(pending.jobId()).orElseThrow();
        var handler = handler(job, true, Set.of("src/Main.java"));
        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNotNull();
            assertThat(assignments.admissible(job)).isEmpty();
            assertThat(job.getCapture()).isNotNull();
            assertThat(Objects.requireNonNull(job.getCapture()).path("index").isEmpty())
                    .isTrue();
            var output = new ReviewJobOutput(
                    assignments,
                    reads,
                    mapper,
                    new ReviewOutputService(
                            mock(CandidateEvidenceVerifier.class), store, mapper, catalogs, members, descriptors),
                    new SourceGapMeters(meters));
            var receipt = output.seal(job, List.of());
            ((ObjectNode) Objects.requireNonNull(job.getCapture())).set("admission", mapper.valueToTree(receipt));
        }
        var resultId = Objects.requireNonNull(job.getCapture())
                .path("admission")
                .path("resultIds")
                .get(0)
                .asString();
        var recorded = results.findById(UUID.fromString(resultId)).orElseThrow();
        assertThat(recorded.getOutcome()).isEqualTo(ResultOutcome.DOES_NOT_APPLY);
        assertThat(recorded.getExplanation()).isEqualTo(OTHERWISE);
        assertThat(recorded.getPracticeVersionId())
                .isEqualTo(pending.scenario().practice().getCurrentVersion().getId());
    }

    /**
     * The runner reports only the practices it was given. A complete report that leaves out a practice whose
     * Applies when capture proved absent says nothing about its script, because that practice was never staged.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRecordNotFinishedOnlyForAStagedPracticeWhenACompleteReportLeavesItOut(boolean swiftChanged) {
        var pending = pending();
        var job = jobs.findById(pending.jobId()).orElseThrow();
        try (var prepared = handler(job, true, Set.of(swiftChanged ? "src/App.swift" : "src/Main.java"))
                .prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNotNull();
            assertThat(Objects.requireNonNull(job.getCapture()).path("index").size())
                    .isEqualTo(swiftChanged ? 1 : 0);
        }
        byte[] report = "{\"schemaVersion\":3,\"truncated\":false,\"practices\":[]}".getBytes(StandardCharsets.UTF_8);
        PracticeScriptRunRecorderFixtures.record(
                new PiResultParser(mapper, meters),
                scriptRuns,
                meters,
                mapper,
                assignments,
                job,
                report,
                Instant.now());

        var recorded =
                scriptRuns.findByWorkspaceIdAndJobIdAndAttempt(job.getWorkspaceId(), job.getId(), job.getAttempt());
        if (swiftChanged) {
            assertThat(recorded).singleElement().satisfies(run -> {
                assertThat(run.getId().getPracticeId())
                        .isEqualTo(pending.scenario().practice().getId());
                assertThat(run.getStatus()).isEqualTo(ScriptRunStatus.NOT_FINISHED);
            });
        } else {
            assertThat(recorded).isEmpty();
        }
    }

    @Test
    void shouldStageThePracticeForReviewWhenChangedPathsMatch() {
        var pending = pending();
        var job = jobs.findById(pending.jobId()).orElseThrow();
        try (var prepared = handler(job, true, Set.of("src/App.swift")).prepareInputs(job)) {
            assertThat(prepared.folderIndex()).isNotNull();
            assertThat(assignments.admissible(job)).hasSize(1);
            assertThat(job.getCapture()).isNotNull();
            assertThat(Objects.requireNonNull(job.getCapture()).path("index").size())
                    .isEqualTo(1);
        }
    }

    @Test
    void shouldRecordTheCaptureFailureWithoutAnInapplicabilityResultWhenTheSourceIsUnavailable() {
        var pending = pending();
        var job = jobs.findById(pending.jobId()).orElseThrow();
        var handler = handler(job, false, Set.of());
        try (var prepared = handler.prepareInputs(job)) {
            var report = Objects.requireNonNull(prepared.automatedReviewReadinessReport());
            assertThat(report.decisions()).noneMatch(report::runs);
        }
        var practice = practices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        pending.scenario().practice().getId())
                .orElseThrow();
        assertThat(practice.getReason()).isEqualTo(ReviewStopReason.READINESS_REFUSED.name());
        assertThat(practice.getCaptureDecision()).isNotNull();
        assertThat(Objects.requireNonNull(practice.getCaptureDecision())
                        .path("applicability")
                        .isMissingNode())
                .isTrue();
        assertThat(Objects.requireNonNull(practice.getCaptureDecision())
                        .path("reasonCodes")
                        .toString())
                .contains("DECLARED_EVIDENCE_INSUFFICIENT");
        assertThat(job.getCapture()).isNotNull();
        assertThat(Objects.requireNonNull(job.getCapture())
                        .path("readiness")
                        .path("applicability")
                        .isEmpty())
                .isTrue();
        assertThat(Objects.requireNonNull(job.getCapture())
                        .path("manifest")
                        .path("sources")
                        .get(0)
                        .path("state")
                        .path("reasonCode")
                        .asString())
                .isEqualTo("NO_PROVIDER");
        assertThat(assignments.admissible(job)).isEmpty();
        assertThat(proof.forAttempt(job.getWorkspaceId(), job.getReviewId(), job.getId(), job.getAttempt()))
                .isEmpty();
    }

    /**
     * Scope: the handler, the real assignment store and the review's completion, not the executor. Nothing is left
     * open, so the attempt seals and completes without a sandbox, and its settlement completes the review with no
     * reason of its own.
     */
    @Test
    void shouldKeepTheUnsupportedSourceRefusalThroughSettlementWhenNoPracticeCanBeCaptured() {
        var d = DefinitionTestFixtures.definition();
        var scenario = data.scenario(d);
        // A version stored by an earlier release. The current validator rejects only new versions, so this
        // seeds the row the way PracticeVersionService.append stores one, without validation.
        var retained = mapper.valueToTree(new PracticeDefinition(
                d.name(),
                d.reviewOn(),
                null,
                d.about(),
                new PracticeReads(
                        "3.2.0",
                        List.of(
                                new PracticeReadSource(new SourceKind("scm.pull-request.core"), ReadNeed.COMPLETE),
                                new PracticeReadSource(new SourceKind("outline.documents"), ReadNeed.OPTIONAL))),
                d.reviewedBy(),
                d.criteria(),
                d.script(),
                d.scan(),
                d.lineNotes(),
                d.guidance(),
                null));
        var practiceRow = practiceRows.findById(scenario.practice().getId()).orElseThrow();
        practiceRow.setCurrentVersion(versionRows.saveAndFlush(TestEntities.version(practiceRow, 2, retained, null)));
        practiceRows.saveAndFlush(practiceRow);
        var pending = pending(new ReviewIntegrationData.Scenario(
                scenario.workspace(),
                scenario.account(),
                practiceRows.findById(practiceRow.getId()).orElseThrow(),
                scenario.item()));
        var job = jobs.findById(pending.jobId()).orElseThrow();
        var assignment = assignments.load(job).getFirst();
        when(source.supports(assignment.item())).thenReturn(true);
        var handler = handler(new ItemEvidenceCapture(
                List.of(source), catalogs, new JobFolderIndexBuilder(catalogs, mapper, Clock.systemUTC())));

        try (var prepared = handler.prepareInputs(job)) {
            assertThat(prepared.automatedReviewReadinessReport()).isNull();
        }
        assertThat(assignments.open(job)).isEmpty();
        var now = Instant.now();
        reviews.complete(
                job.getWorkspaceId(), job.getReviewId(), new ReviewCompletion(ReviewStatus.COMPLETE, null, now, now));

        var practice = practices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        assignment.practice().practiceId())
                .orElseThrow();
        assertThat(practice.getStatus()).isEqualTo(ReviewPracticeStatus.WITHHELD);
        assertThat(practice.getReason()).isEqualTo(ReviewWithholdings.SOURCE_CONTRACT_UNSUPPORTED);
        assertThat(Objects.requireNonNull(practice.getCaptureDecision())
                        .path("unsupportedSources")
                        .get(0)
                        .path("source")
                        .asString())
                .isEqualTo("outline.documents");
        var member = reviewItems
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        assignment.practice().practiceId(),
                        assignment.item().itemId())
                .orElseThrow();
        assertThat(member.getState()).isEqualTo(ReviewItemState.WITHHELD);
        assertThat(member.getReason()).isEqualTo(ReviewWithholdings.SOURCE_CONTRACT_UNSUPPORTED);
        assertThat(proof.forAttempt(job.getWorkspaceId(), job.getReviewId(), job.getId(), job.getAttempt()))
                .isEmpty();
        var review = reviewRows
                .findByIdAndWorkspaceId(job.getReviewId(), job.getWorkspaceId())
                .orElseThrow();
        assertThat(review.getStatus()).isEqualTo(ReviewStatus.PARTIAL);
        assertThat(review.getStopReason())
                .as("a practice that does not fit the work was withheld on purpose")
                .isEqualTo(ReviewStopReason.READINESS_REFUSED);
    }

    /**
     * A retry captures the review again. What the first attempt withheld at capture keeps its state and reason, and
     * the practices still open run.
     */
    @Test
    void shouldKeepTheFirstAttemptsCaptureWithholdingWhenARetryCapturesAgain() {
        var pending = pending();
        var scenario = pending.scenario();
        var d = DefinitionTestFixtures.definition();
        var unsupported = practiceVersions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                "retry-unsupported-" + UUID.randomUUID().toString().substring(0, 8),
                scenario.item().getKind(),
                d,
                null,
                0,
                scenario.account().getId()));
        // A version stored by an earlier release, which reads a source that this item cannot supply.
        var retained = mapper.valueToTree(new PracticeDefinition(
                d.name(),
                d.reviewOn(),
                null,
                d.about(),
                new PracticeReads(
                        "3.2.0",
                        List.of(
                                new PracticeReadSource(new SourceKind("scm.pull-request.core"), ReadNeed.COMPLETE),
                                new PracticeReadSource(new SourceKind("outline.documents"), ReadNeed.OPTIONAL))),
                d.reviewedBy(),
                d.criteria(),
                d.script(),
                d.scan(),
                d.lineNotes(),
                d.guidance(),
                null));
        var row = practiceRows.findById(unsupported.getId()).orElseThrow();
        row.setCurrentVersion(versionRows.saveAndFlush(TestEntities.version(row, 2, retained, null)));
        practiceRows.saveAndFlush(row);
        admissions.assigned(pending, practiceRows.findById(row.getId()).orElseThrow());
        long ready = scenario.practice().getId();

        var first = jobs.findById(pending.jobId()).orElseThrow();
        try (var prepared = handler(first, true, Set.of("src/App.swift")).prepareInputs(first)) {
            assertThat(prepared.folderIndex()).isNotNull();
            assertThat(assignments.admissible(first))
                    .extracting(a -> a.practice().practiceId())
                    .containsExactly(ready);
        }
        var withheld = reviewItems
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        first.getWorkspaceId(),
                        first.getReviewId(),
                        row.getId(),
                        scenario.item().getId())
                .orElseThrow();
        assertThat(withheld.getState()).isEqualTo(ReviewItemState.WITHHELD);
        assertThat(withheld.getReason()).isEqualTo(ReviewWithholdings.SOURCE_CONTRACT_UNSUPPORTED);

        running(pending, 2);
        var retry = jobs.findById(pending.jobId()).orElseThrow();
        try (var prepared = handler(retry, true, Set.of("src/App.swift")).prepareInputs(retry)) {
            assertThat(prepared.folderIndex()).isNotNull();
            assertThat(assignments.admissible(retry))
                    .extracting(a -> a.practice().practiceId())
                    .containsExactly(ready);
            assertThat(Objects.requireNonNull(retry.getCapture()).path("index").size())
                    .isEqualTo(1);
            assertThat(Objects.requireNonNull(retry.getCapture())
                            .path("readiness")
                            .path("decisions")
                            .valueStream()
                            .map(decision -> decision.path("practiceSlug").asString()))
                    .containsExactly(scenario.practice().getSlug());
        }
        var kept = reviewItems
                .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        retry.getWorkspaceId(),
                        retry.getReviewId(),
                        row.getId(),
                        scenario.item().getId())
                .orElseThrow();
        assertThat(kept.getState()).isEqualTo(ReviewItemState.WITHHELD);
        assertThat(kept.getReason()).isEqualTo(ReviewWithholdings.SOURCE_CONTRACT_UNSUPPORTED);
        assertThat(kept.getAttemptedAt()).isEqualTo(withheld.getAttemptedAt());
    }

    /** The store names the practices of the job that an earlier attempt ended, not the open ones or another job's. */
    @Test
    void shouldNameOnlyThePracticesOfTheJobWhoseMembershipEnded() {
        var pending = pending();
        var scenario = pending.scenario();
        var ended = practiceVersions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                "retry-ended-" + UUID.randomUUID().toString().substring(0, 8),
                scenario.item().getKind(),
                DefinitionTestFixtures.definition(),
                null,
                0,
                scenario.account().getId()));
        admissions.assigned(pending, ended);
        admissions.withheld(pending, ReviewWithholdings.SOURCE_CONTRACT_UNSUPPORTED);
        long workspaceId = scenario.workspace().getId();
        var reviewId = pending.review().getId();
        assertThat(members.endedPractices(workspaceId, reviewId, pending.jobId()))
                .isEmpty();

        members.withhold(
                workspaceId,
                new ReviewAssignmentId(reviewId, ended.getId(), scenario.item().getId()),
                CandidateRefusal.MALFORMED_CANDIDATE,
                "refused");

        assertThat(members.endedPractices(workspaceId, reviewId, pending.jobId()))
                .containsExactly(ended.getId());
    }

    /** A pull request practice that reads its core record and, optionally, one more source. */
    private static PracticeDefinition readingAlso(SourceKind source) {
        return reading(source, ReadNeed.OPTIONAL);
    }

    private static PracticeDefinition reading(SourceKind source, ReadNeed need) {
        var d = DefinitionTestFixtures.definition();
        return new PracticeDefinition(
                d.name(),
                d.reviewOn(),
                null,
                d.about(),
                new PracticeReads(
                        "3.2.0",
                        List.of(
                                new PracticeReadSource(PullRequestContentSource.CORE, ReadNeed.REQUIRED),
                                new PracticeReadSource(source, need))),
                d.reviewedBy(),
                d.criteria(),
                d.script(),
                d.scan(),
                d.lineNotes(),
                d.guidance(),
                null);
    }

    /**
     * One person's refusal covers one source. The item's source here refuses the diff for a commit author who chose
     * No AI, which {@code ScmCaptureContributors} does for the commits of a reviewed pull request, and captures every
     * other source. The practice that reads the diff is withheld for consent, and the practice that reads the comments
     * is captured. The capture that follows the refused one also reads a new writer, and it withholds a practice whose
     * required source is unavailable. That item names the writer: its capture read them, and nothing writes it later.
     */
    @Test
    void shouldWithholdOnlyThePracticeThatReadsTheRefusedSourceAndCaptureTheOther() {
        var pending = pending(readingAlso(PullRequestContentSource.DIFF));
        var scenario = pending.scenario();
        var comments = practiceVersions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                "read-comments-" + UUID.randomUUID().toString().substring(0, 8),
                scenario.item().getKind(),
                readingAlso(PullRequestContentSource.COMMENTS),
                null,
                0,
                scenario.account().getId()));
        admissions.assigned(pending, comments);
        var threads = practiceVersions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                "read-threads-" + UUID.randomUUID().toString().substring(0, 8),
                scenario.item().getKind(),
                reading(ReviewThreadContentSource.KIND, ReadNeed.REQUIRED),
                null,
                0,
                scenario.account().getId()));
        admissions.assigned(pending, threads);
        when(custody.find(anyLong(), anyList()))
                .thenAnswer(call -> receipts.custody(call.getArgument(0), call.getArgument(1), null));
        var refused = new AtomicBoolean();
        var job = jobs.findById(pending.jobId()).orElseThrow();
        var assignment = assignments.load(job).getFirst();
        var snapshot = ItemFixtures.snapshot(assignment.item(), Map.of())
                .version(assignment.version())
                .build();
        when(source.supports(assignment.item())).thenReturn(true);
        when(source.pin(assignment.item(), assignment.version())).thenReturn(snapshot);
        when(source.capture(eq(snapshot), any())).thenAnswer(call -> {
            CaptureRequest request = call.getArgument(1);
            if (request.sources().contains(PullRequestContentSource.DIFF)) {
                refused.set(true);
                throw new ItemCaptureException(
                        ItemCaptureCode.CONSENT_WITHHELD, "A contributor has withheld permission to process this work");
            }
            if (refused.get())
                recorder.recordWriter(new PersonCopyIdentity("GITHUB", "https://github.com", "later-writer", null));
            return request.sources().contains(ReviewThreadContentSource.KIND)
                    ? CaptureContribution.unavailable(request.sources(), SourceAbsenceReason.NO_PROVIDER)
                    : CaptureContribution.empty();
        });
        when(source.record(eq(snapshot), any()))
                .thenReturn(mapper.createObjectNode().put("title", "Captured change"));
        var contexts = new ItemEvidenceCapture(
                List.of(source), catalogs, new JobFolderIndexBuilder(catalogs, mapper, Clock.systemUTC()));

        try (var prepared = handler(contexts, evidenceFiles, keptCopies).prepareInputs(job)) {
            assertThat(Objects.requireNonNull(prepared.automatedReviewReadinessReport())
                            .decisions())
                    .extracting(decision -> decision.practiceSlug() + " " + decision.ready())
                    .containsExactlyInAnyOrder(comments.getSlug() + " true", threads.getSlug() + " false");
        }
        assertThat(jdbc.queryForList(
                        "SELECT i.state || ' ' || i.reason || ' ' || p.subject FROM review_item i"
                                + " JOIN review_item_copied_identity p ON p.workspace_id=i.workspace_id"
                                + " AND p.review_id=i.review_id AND p.practice_id=i.practice_id AND p.item_id=i.item_id"
                                + " WHERE i.workspace_id=? AND i.job_id=? AND i.practice_id=?",
                        String.class,
                        job.getWorkspaceId(),
                        job.getId(),
                        threads.getId()))
                .containsExactly("WITHHELD READINESS_REFUSED later-writer");

        long workspaceId = job.getWorkspaceId();
        var diffMembership = reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndJobIdOrderByItemIdAsc(
                workspaceId, job.getReviewId(), scenario.practice().getId(), job.getId());
        assertThat(diffMembership).singleElement().satisfies(member -> {
            assertThat(member.getState()).isEqualTo(ReviewItemState.WITHHELD);
            assertThat(member.getReason()).isEqualTo(ReviewWithholdings.CONSENT_WITHHELD);
        });
        var commentsMembership = reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndJobIdOrderByItemIdAsc(
                workspaceId, job.getReviewId(), comments.getId(), job.getId());
        assertThat(commentsMembership).singleElement().satisfies(member -> {
            assertThat(member.getState()).isNotEqualTo(ReviewItemState.WITHHELD);
            assertThat(member.getReason()).isNull();
        });
        var diff = practices
                .findByWorkspaceIdAndReviewIdAndPracticeId(
                        workspaceId, job.getReviewId(), scenario.practice().getId())
                .orElseThrow();
        assertThat(diff.getStatus()).isEqualTo(ReviewPracticeStatus.WITHHELD);
        assertThat(diff.getReason()).isEqualTo(ReviewWithholdings.CONSENT_WITHHELD);
        var captured = practices
                .findByWorkspaceIdAndReviewIdAndPracticeId(workspaceId, job.getReviewId(), comments.getId())
                .orElseThrow();
        assertThat(captured.getStatus()).isEqualTo(ReviewPracticeStatus.READY);
        assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(
                        workspaceId, job.getReviewId(), job.getId()))
                .extracting(member -> member.getReason())
                .doesNotContain(ReviewStopReason.PREPARATION_FAILED.name());
    }
}
