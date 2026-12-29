package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.practice.PracticeSandboxSpec;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelPools;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.SandboxTestLimits;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.SandboxSpec;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel;
import de.tum.cit.aet.hephaestus.aimodels.config.RunModelPortFixtures;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.practices.contract.WorkflowContentDTO;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceCaptures;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.answers.ReviewInputFiles;
import de.tum.cit.aet.hephaestus.reviews.answers.ReviewWorkflows;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptInputs;
import de.tum.cit.aet.hephaestus.reviews.context.CapturedInputs;
import de.tum.cit.aet.hephaestus.reviews.context.CopyContents;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.context.JobFolderIndexBuilder;
import de.tum.cit.aet.hephaestus.reviews.handler.DefaultReviewExecutionHandler;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.practice.PracticePiAdapter;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GitTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CheckoutKey;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTreeSnapshots;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ReviewPublishedPreparationTest extends BaseUnitTest {
    private static final RepositoryKey KEY = new RepositoryKey(100L, 1L);
    private static final String CHECKOUT = "repos/reviewed/";
    private final JsonMapper mapper = new JsonMapper();
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final DefaultReviewExecutionHandler handler = mock(DefaultReviewExecutionHandler.class);
    private final ResultAdmissionService admission = mock(ResultAdmissionService.class);
    private final PracticePiAdapter adapter = mock(PracticePiAdapter.class);
    private final AttemptTokenIssuer issuer = mock(AttemptTokenIssuer.class);
    private final AttemptInputs inputs = mock(AttemptInputs.class);
    private final AtomicInteger captures = new AtomicInteger();
    private final Map<String, byte[]> frozen = new LinkedHashMap<>();
    private final List<Instant> tokenDeadlines = new ArrayList<>();
    private final AtomicReference<PracticeSandboxSpec> program = new AtomicReference<>(program("original"));
    private final TransactionTemplate transactions = new TransactionTemplate(mock(PlatformTransactionManager.class));
    private final ReviewJob job = RuntimeReviewTestData.job();

    @TempDir
    Path root;

    private GitRepositoryManager git;
    private GitTreeSnapshots snapshots;
    private String head;
    private JobEvidenceFiles first;
    private AgentRunFence fence;

    @BeforeEach
    void prepareFrozenSnapshot() throws Exception {
        job.setWorkspaceId(KEY.workspaceId());
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job.setRunId(UUID.randomUUID());
        fence = new AgentRunFence(job.getRunId(), job.getWorkspaceId(), 1);
        var source = Files.createDirectories(root.resolve("source"));
        try (var repository = Git.init()
                .setInitialBranch("main")
                .setDirectory(source.toFile())
                .call()) {
            GitTestFixtures.disableSigning(repository.getRepository());
            Files.writeString(source.resolve("README.md"), "Original repository\n");
            repository.add().addFilepattern(".").call();
            head = repository
                    .commit()
                    .setSign(false)
                    .setMessage("Initial")
                    .setAuthor("Test", "test@example.com")
                    .setCommitter("Test", "test@example.com")
                    .call()
                    .name();
            repository.branchCreate().setName("other-work").setStartPoint(head).call();
        }
        var properties = new GitRepositoryProperties(true, 2, 1L << 30, 1L << 40);
        var locks = new GitRepositoryLockManager();
        var layout = new FabricLayout(root.resolve("mirror").toString());
        var transports = GitTransportFixtures.guarded();
        git = new GitRepositoryManager(properties, locks, layout, transports, new SimpleMeterRegistry());
        snapshots = new GitTreeSnapshots(git, properties, locks, layout, transports, GitTransportFixtures.copyFence());
        git.ensureRepository(KEY, source.toUri().toString(), null);
        first = files("first");
        when(jobs.findById(job.getId())).thenReturn(Optional.of(job));
        when(jobs.databaseClock()).thenReturn(Instant.parse("2026-11-13T12:00:00.123456Z"));
        when(jobs.markExecutionStarted(any(), any(), anyInt(), any())).thenAnswer(invocation -> {
            job.setExecutionStartedAt(invocation.getArgument(3));
            return 1;
        });
        when(jobs.updateCapture(any(), anyLong(), any(), anyInt(), any())).thenAnswer(invocation -> {
            job.setCapture(invocation.getArgument(4));
            return 1;
        });
        when(adapter.buildSandboxSpec(any())).thenAnswer(_ -> program.get());
        when(issuer.issueForReview(any(), anyLong(), anyInt(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    tokenDeadlines.add(invocation.getArgument(4));
                    return "attempt-token";
                });
        when(handler.prepareInputs(job)).thenAnswer(_ -> capture());
        doAnswer(invocation -> {
                    Map<String, Path> paths = invocation.getArgument(3);
                    for (var entry : paths.entrySet()) frozen.put(entry.getKey(), Files.readAllBytes(entry.getValue()));
                    return "d".repeat(64);
                })
                .when(inputs)
                .record(anyLong(), any(), any(), anyMap(), any());
        when(inputs.list(any()))
                .thenAnswer(_ -> frozen.entrySet().stream()
                        .map(entry -> new AttemptInputs.RecordedFile(
                                entry.getKey(), ProvenanceDigest.sha256Hex(entry.getValue()), "r--------"))
                        .toList());
        when(inputs.content(any(), anyString()))
                .thenAnswer(invocation -> frozen.get(invocation.<String>getArgument(1)));
        doAnswer(invocation -> {
                    CheckoutKey key = invocation.getArgument(1);
                    Path target = invocation.getArgument(2);
                    Predicate<Path> verified = invocation.getArgument(3);
                    snapshots.copyCheckout(KEY, key.commit(), key.tree(), key.paths(), target);
                    if (!verified.test(target))
                        throw new CheckoutUnverifiedException(
                                CheckoutUnverifiedException.Reason.MISMATCH, "Checkout content differs");
                    return null;
                })
                .when(inputs)
                .copyCheckout(anyLong(), any(), any(), any());
    }

    private JobEvidenceFiles files(String replica) {
        var receipts = mock(
                EvidenceReceipts.class,
                invocation -> switch (invocation.getMethod().getName()) {
                    case "vouchesForLiveAttempt" -> true;
                    case "withLiveAttempt" -> {
                        Supplier<?> restore = invocation.getArgument(1);
                        yield restore.get();
                    }
                    default -> Answers.RETURNS_DEFAULTS.answer(invocation);
                });
        var captures = mock(EvidenceCaptures.class, invocation -> {
            if (!invocation.getMethod().getName().equals("finishCapture"))
                return Answers.RETURNS_DEFAULTS.answer(invocation);
            Function<UUID, CopyContents> record = invocation.getArgument(1);
            var _ = record.apply(UUID.randomUUID());
            return (AutoCloseable) () -> {};
        });
        return new JobEvidenceFiles(
                new FabricLayout(root.resolve(replica).toString()),
                jobs,
                Clock.systemUTC(),
                mock(EvidenceFolderPersonDataCatalog.class),
                receipts,
                captures,
                inputs);
    }

    private PreparedJobInputs capture() {
        captures.incrementAndGet();
        var snapshot = snapshots.readTreeSnapshot(KEY, head, head);
        var evidence = new JobFolderIndexBuilder(
                        new ClasspathSourceCatalogRegistry(mapper, Clock.systemUTC()), mapper, Clock.systemUTC())
                .build(
                        new ItemKind("scm.pull_request"),
                        Map.of(new SourceKind("scm.repository.tree"), CaptureContribution.empty()));
        var manifest = Objects.requireNonNull(evidence.manifest());
        first.beginPersonCapture(job);
        return first.prepare(
                job,
                new PreparedEvidence(
                        Map.of(SandboxLayout.MANIFEST_PATH, mapper.writeValueAsBytes(manifest)),
                        Map.of(
                                CHECKOUT + ".git/HEAD",
                                snapshot.stagingDir().resolve(".git/HEAD"),
                                CHECKOUT + ".git/" + GitRepositoryManager.CAPTURED_REFS,
                                snapshot.stagingDir().resolve(".git/" + GitRepositoryManager.CAPTURED_REFS)),
                        List.of(snapshot),
                        manifest,
                        List.of(new EvidenceDirectory(
                                CHECKOUT,
                                snapshot.stagingDir(),
                                new CheckoutKey(KEY.repositoryId(), head, snapshot.treeSha(), null, null)))),
                RuntimeJobTestData.readyReport(manifest.itemKind(), manifest.capturedAt(), "clear-names"));
    }

    private ReviewAttemptPreparation preparation(JobEvidenceFiles files) {
        return preparation(files, mock(ReviewInputFiles.class));
    }

    private ReviewAttemptPreparation preparation(JobEvidenceFiles files, ReviewInputFiles reviewInputs) {
        return new ReviewAttemptPreparation(
                jobs,
                handler,
                admission,
                adapter,
                issuer,
                SandboxTestLimits.REVIEW,
                new AttemptProvenance(jobs, transactions, mapper, mock(ReviewInputFiles.class)),
                mock(ReviewJobTelemetry.class, Answers.RETURNS_DEEP_STUBS),
                files,
                mock(AgentRunAuthority.class),
                reviewInputs);
    }

    private ReviewAttemptPreparation.PreparedSandbox prepare(JobEvidenceFiles files) {
        return prepare(preparation(files));
    }

    private ReviewAttemptPreparation.PreparedSandbox prepare(ReviewAttemptPreparation preparation) {
        return preparation.prepare(
                job.getId(),
                job,
                fence,
                RunModelPortFixtures.frozenModels(mapper).read(snapshot().toJson(mapper)),
                new AtomicReference<>(PreparationFailure.Stage.INPUTS));
    }

    @Test
    void shouldGiveASinglePracticeTheAdmittedPoolsFullMeasurementRoom() {
        var assignment = RuntimeReviewTestData.assignment(null, null);
        var assignments = mock(ReviewJobAssignments.class);
        when(assignments.open(job)).thenReturn(List.of(assignment));
        when(assignments.review(job))
                .thenReturn(new ReviewSnapshot(
                        job.getReviewId(),
                        job.getWorkspaceId(),
                        assignment.item(),
                        ReviewKind.ITEM,
                        assignment.version(),
                        ReviewOrigin.REQUEST,
                        0,
                        List.of(assignment.practice())));
        var workflows = mock(PracticeWorkflows.class);
        var workflow = new WorkflowContentDTO(
                "Practice", "a".repeat(64), Map.of("workflow.ts", "export default () => [];"), null);
        when(workflows.defaultWorkflow()).thenReturn(workflow);
        long version = assignment.practice().practiceVersionId();
        when(workflows.forVersions(job.getWorkspaceId(), Set.of(version))).thenReturn(Map.of(version, workflow));
        var now = Instant.now();
        var report = RuntimeJobTestData.readyReport(assignment.item().kind().value(), now, assignment.practiceSlug());
        when(inputs.captured(job))
                .thenReturn(
                        Optional.of(new CapturedInputs(mapper.createObjectNode(), Map.of(), now, report, List.of())));
        var pools = mock(RunModelPools.class);
        job.setCallPoolId(42L);
        when(pools.measurementRoom(42L)).thenReturn(6);
        var reviewInputs = new ReviewInputFiles(workflows, new ReviewWorkflows(), assignments, inputs, pools, mapper);

        var prepared = prepare(preparation(first, reviewInputs));
        try (var staged = prepared.stagedInputs()) {
            assertThat(staged.directories()).hasSize(1);
            var spec = Objects.requireNonNull(prepared.spec());
            var input = mapper.readTree(Objects.requireNonNull(spec.inputFiles().get(ReviewInputFiles.FILE)));
            assertThat(input.path("practices").size()).isEqualTo(1);
            assertThat(input.path("limits").path("agentsAtOnce").asInt()).isEqualTo(6);
        }
    }

    /** The claim of a review without an open practice reserves no place, so a refusal here would repeat for ever. */
    @Test
    void shouldSealAReviewWithoutOpenPracticesWhoseClaimReservedNoPlace() {
        job.setCallPoolId(null);
        when(handler.endedEveryPractice(job)).thenReturn(true);
        when(admission.sealUnmeasured(any(), any())).thenReturn(true);

        var prepared = prepare(first);

        assertThat(prepared.spec()).isNull();
        assertThat(prepared.savedResults()).isTrue();
        assertThat(captures).hasValue(0);
        assertThat(tokenDeadlines).isEmpty();
    }

    @Test
    void shouldGiveBackAnOpenReviewWhoseClaimReservedNoPlaceWithoutCaptureOrCredential() {
        job.setCallPoolId(null);

        assertThatThrownBy(() -> prepare(first))
                .isInstanceOfSatisfying(
                        ReviewAttemptPreparation.FreshEpochRequired.class,
                        fresh -> assertThat(fresh.charge()).isEqualTo(AgentRuns.Charge.FREE));
        assertThat(captures).hasValue(0);
        assertThat(tokenDeadlines).isEmpty();
        verify(adapter, never()).buildSandboxSpec(any());
    }

    @Test
    void shouldRestoreARealCheckoutAndKeepTheOriginalDeadline() throws Exception {
        var initial = prepare(first);
        var original = initial.stagedInputs();
        try (original) {
            JsonNode published = Objects.requireNonNull(job.getCapture()).deepCopy();
            Instant started = Objects.requireNonNull(job.getExecutionStartedAt());
            var next = prepare(files("second"));
            try (var restored = next.stagedInputs()) {
                assertThat(Files.readString(
                                restored.directories().getFirst().source().resolve("README.md")))
                        .isEqualTo("Original repository\n");
                SandboxSpec spec = Objects.requireNonNull(next.spec());
                assertThat(ProvenanceDigest.inputsDigestHex(
                                spec.inputFiles(), restored.filesOnDisk(), restored.directories(), job.getId()))
                        .as("physical Git metadata differs while the portable snapshot is unchanged")
                        .isNotEqualTo(published.path("inputsDigest").asString());
                assertThat(job.getCapture()).isEqualTo(published);
                assertThat(job.getExecutionStartedAt()).isEqualTo(started);
                assertThat(spec.workDeadline())
                        .isEqualTo(
                                started.plusSeconds(snapshot().timeoutSeconds()).truncatedTo(ChronoUnit.SECONDS));
                assertThat(tokenDeadlines).containsExactly(spec.workDeadline(), spec.workDeadline());
                assertThat(captures).hasValue(1);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"files", "environment", "command", "image"})
    void shouldReuseThePublishedExecutionPlanWhenTheLiveProgramChanges(String changed) {
        var initial = prepare(first);
        var original = initial.stagedInputs();
        try (original) {
            var old = program.get();
            program.set(new PracticeSandboxSpec(
                    changed.equals("image") ? "agent:new" : old.image(),
                    changed.equals("command") ? List.of("node", "--new-runtime-flag", "runner.js") : old.command(),
                    changed.equals("environment") ? Map.of("PRACTICE_MODEL_CALLS", "1") : old.environment(),
                    changed.equals("files") ? program("new").inputFiles() : old.inputFiles(),
                    "irrelevant-live-credential",
                    old.promptDigest()));
            var next = prepare(files("second"));
            try (var restored = next.stagedInputs()) {
                var spec = Objects.requireNonNull(next.spec());
                assertThat(spec.image()).isEqualTo(old.image());
                assertThat(spec.command()).isEqualTo(old.command());
                assertThat(spec.environment()).isEqualTo(old.environment());
                spec.inputFiles()
                        .forEach((path, bytes) ->
                                assertThat(bytes).isEqualTo(old.inputFiles().get(path)));
                assertThat(spec.gatewayToken()).isEqualTo("attempt-token");
                assertThat(restored.directories()).hasSize(1);
                assertThat(captures).hasValue(1);
            }
        }
    }

    @Test
    void shouldKeepPublishedProvenanceWhenACompletionWithoutSandboxStampsItAgain() {
        var initial = prepare(first);
        var original = initial.stagedInputs();
        try (original) {
            var published = Objects.requireNonNull(job.getCapture()).deepCopy();
            var next = prepare(files("second"));
            try (var restored = next.stagedInputs()) {
                new AttemptProvenance(jobs, transactions, mapper, mock(ReviewInputFiles.class))
                        .recordUnmeasured(job, fence, restored);
                assertThat(job.getCapture()).isEqualTo(published);
            }
        }
    }

    private static PracticeSandboxSpec program(String text) {
        var files = Map.of("runner.js", text.getBytes(StandardCharsets.UTF_8));
        return new PracticeSandboxSpec(
                "agent:test",
                List.of("node", "runner.js"),
                Map.of(),
                files,
                "attempt-token",
                ProvenanceDigest.rootDigestHex(files));
    }

    private static ConfigSnapshot snapshot() {
        return new ConfigSnapshot(
                ConfigSnapshot.SCHEMA_VERSION,
                new FrozenModel(
                        LlmApiProtocol.OPENAI_COMPLETIONS,
                        "https://model.invalid/v1",
                        "model",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        false),
                null,
                null,
                600);
    }
}
