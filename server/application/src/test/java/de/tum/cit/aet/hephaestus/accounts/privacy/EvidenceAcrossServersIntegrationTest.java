package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.AppRole;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceCaptures;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog.ErasedFolders;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptInputs;
import de.tum.cit.aet.hephaestus.reviews.context.CapturedInputs;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptInputRepository;
import de.tum.cit.aet.hephaestus.reviews.handler.AnswerAdmission;
import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.StaleAttemptException;
import de.tum.cit.aet.hephaestus.reviews.handler.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptCaptureFailuresFixture;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewSavedObservations;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.job.SandboxGatewaySessions;
import de.tum.cit.aet.hephaestus.reviews.job.SandboxWorkspaceManager;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.SealResultsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.result.UnattributedResults;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPeopleFixtures;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.reviews.step.PrivateFeedbackCalls;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.GitTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.AutomatedReviewReadinessReport;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCapture;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.UnreadIssue;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CheckoutKey;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.fabric.EvidenceSpool;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewRepositoryPreparer;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCapturedCheckouts;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTreeSnapshots;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.spi.CapturedCheckouts;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import java.util.zip.GZIPInputStream;
import org.eclipse.jgit.api.Git;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.AdditionalAnswers;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Two servers that share only PostgreSQL: server A captures a review attempt, and server B, with its own disk, serves
 * the attempt. B rebuilds the attempt's folder from the recorded files and its own checkout, verified against the
 * recorded commit, tree and checkout digest. Erasure completes without either server and each removes its own folder.
 */
class EvidenceAcrossServersIntegrationTest extends BaseIntegrationTest {
    private static final String SOURCE = "class App {}\n";
    private static final String RECORD = "{\"title\":\"COPIED-RECORD-CANARY\"}";

    private final AtomicLong sourceIds = new AtomicLong();

    /** Together these names are longer than any path that Linux or macOS takes. */
    private static final String LONG_NAME = "d".repeat(200);

    private static final int LEVELS_OUT_OF_REACH = 25;

    @TempDir
    Path temporary;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    private RecordedScmWork recordedWork;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private ReviewAttemptInputRepository inputRows;

    @Autowired
    private PersonDataCopyFence fence;

    @Autowired
    private ObjectProvider<ReviewJobLifecycleService> lifecycles;

    @Autowired
    private PracticeModelTestFixtures modelFixtures;

    @Autowired
    private PlatformTransactionManager transactions;

    private Path upstream;
    private String head;

    @BeforeEach
    void setUp() throws Exception {
        upstream = Files.createDirectory(temporary.resolve("upstream"));
        try (Git repository = Git.init()
                .setInitialBranch("main")
                .setDirectory(upstream.toFile())
                .call()) {
            GitTestFixtures.disableSigning(repository.getRepository());
            Files.createDirectories(upstream.resolve("src"));
            Files.writeString(upstream.resolve("src/App.java"), SOURCE);
            repository.add().addFilepattern(".").call();
            head = repository
                    .commit()
                    .setSign(false)
                    .setMessage("Initial commit")
                    .setAuthor("Test", "test@example.com")
                    .setCommitter("Test", "test@example.com")
                    .call()
                    .name();
            repository.branchCreate().setName("feature").setStartPoint(head).call();
        }
    }

    @Test
    void aServerWithoutTheCapturedFolderRebuildsItAndVerifiesTheExactSource() throws Exception {
        var job = runningJob("evidence-rebuild");
        var a = new Server(temporary.resolve("a"), job);
        var b = new Server(temporary.resolve("b"), job);
        try (var captured = a.capture(job)) {
            var recorded = record(job, captured, null);
            String sourceSha = ProvenanceDigest.sha256Hex(SOURCE.getBytes(StandardCharsets.UTF_8));

            assertThat(b.folder(recorded)).doesNotExist();
            b.files.ensureAttemptFolder(recorded, () -> {}, Runnable::run);
            assertThat(b.reads.readText(recorded, "repos/reviewed/src/App.java", sourceSha))
                    .contains(SOURCE);
            assertThat(b.reads.readText(
                            recorded,
                            "context/item.json",
                            ProvenanceDigest.sha256Hex(RECORD.getBytes(StandardCharsets.UTF_8))))
                    .contains(RECORD);
            assertThat(b.folder(recorded).resolve("repos/reviewed/.git/" + GitRepositoryManager.CAPTURED_REFS))
                    .as("the captured refs are restored as the capture recorded them")
                    .hasSameBinaryContentAs(
                            a.folder(recorded).resolve("repos/reviewed/.git/" + GitRepositoryManager.CAPTURED_REFS));
        }
    }

    @Test
    void shouldHoldErasureWhileReadingTheIndexAndRefuseTheReadAfterErasure() throws Exception {
        var job = runningJob("index-erasure");
        var server = new Server(temporary.resolve("a"), job);
        try (var captured = server.captureKept(job);
                var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var recorded = record(job, captured, null);
            var index = server.reads.prepareManifest(recorded, Set.of(), null);
            var pid = new AtomicLong();
            var erasure = new AtomicReference<Future<?>>();
            server.receipts.readLiveCopy(recorded, () -> {
                erasure.set(executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                    pid.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Long.class)));
                    fence.holdForErasure();
                    assertThat(jdbc.update("""
                        UPDATE person_evidence_copy SET state='ERASED', payload='{}'::jsonb
                        WHERE workspace_id=? AND job_id=? AND state='READY'
                        """, job.getWorkspaceId(), job.getId()))
                            .isOne();
                })));
                await().atMost(Duration.ofSeconds(30))
                        .until(() -> Boolean.TRUE.equals(jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM pg_locks WHERE pid=? AND locktype='advisory'"
                                        + " AND classid=2165 AND objid=1 AND NOT granted)",
                                Boolean.class,
                                pid.get())));
                var verified = index.get();
                assertThat(erasure.get().isDone()).isFalse();
                return verified;
            });
            erasure.get().get(30, TimeUnit.SECONDS);
            assertThatThrownBy(() -> server.receipts.readLiveCopy(recorded, () -> {
                        throw new AssertionError("A committed erasure must prevent opening the index");
                    }))
                    .isInstanceOf(EvidenceReceipts.CopyUnavailableException.class);
        }
    }

    @Test
    void shouldVerifyTheRetainedChangeWithoutReadingTheCheckout() {
        var job = runningJob("pinned-change");
        var server = new Server(temporary.resolve("a"), job);
        var path = "context/change.json";
        var small = "{}".getBytes(StandardCharsets.UTF_8);
        try (var captured = server.capture(job, Map.of(), Map.of(path, small), null, () -> {})) {
            var recorded = record(job, captured, null);
            assertThat(server.reads.pinnedChange(recorded)).contains("{}");

            var owner = PostgreSQLTestContainer.ownerJdbc();
            assertThat(owner.update("""
                UPDATE review_attempt_input SET content=convert_to('[]', 'UTF8')
                WHERE workspace_id=? AND job_id=? AND path=?
                """, job.getWorkspaceId(), job.getId(), path))
                    .isOne();
            assertThatThrownBy(() -> server.reads.pinnedChange(recorded))
                    .as("a change with the right length must still match its digest")
                    .isInstanceOf(CheckoutUnverifiedException.class);
        }
    }

    @Test
    void shouldLeaveAnOversizedChangeUnreadWhenPlacingFeedback() {
        var job = runningJob("oversized-retained-change");
        var server = new Server(temporary.resolve("a"), job);
        var change = new byte[32 * 1024 * 1024 + 1];
        try (var captured = server.capture(job, Map.of(), Map.of("context/change.json", change), null, () -> {})) {
            var recorded = record(job, captured, null);
            assertThat(server.inputs.list(recorded)).anySatisfy(file -> {
                assertThat(file.path()).isEqualTo("context/change.json");
                assertThat(file.sha256()).isEqualTo(ProvenanceDigest.sha256Hex(change));
            });
            assertThat(server.reads.pinnedChange(recorded))
                    .as("feedback can continue without an inline note on an oversized change")
                    .isEmpty();
        }
    }

    @Test
    void shouldBuildAMissingFolderBeforeStagingTakesItsLocksAndNotBeforeASeal() throws Exception {
        var job = runningJob("evidence-admission-rebuild");
        var a = new Server(temporary.resolve("a"), job);
        try (var captured = a.capture(job)) {
            var recorded = record(job, captured, null);
            var identity = new AdmissionIdentity(
                    recorded.getId(), recorded.getWorkspaceId(), recorded.getAttempt(), recorded.getRunId());

            // Reading an answer builds the missing folder before the transaction that verifies the request.
            var staging = new Replica("answer", recorded);
            assertThatThrownBy(() -> staging.answers.readAnswer(identity, _ -> () -> {
                        throw new StaleAttemptException();
                    }))
                    .isInstanceOf(StaleAttemptException.class);
            assertThat(staging.builds).containsExactly(BUILT_WITHOUT_LOCKS);
            assertThat(staging.server.folder(recorded)).isDirectory();

            // A seal builds no folder before its transaction. Another review id refuses it before it reads any folder.
            var admitting = new Replica("admit", recorded);
            assertThatThrownBy(() -> admitting.admission.seal(
                            identity,
                            new SealResultsRequestDTO(
                                    SandboxLayout.PRACTICE_CONTRACT_VERSION,
                                    UUID.randomUUID(),
                                    recorded.getId(),
                                    recorded.getAttempt())))
                    .isInstanceOf(StaleAttemptException.class);
            assertThat(admitting.builds).isEmpty();
            assertThat(admitting.server.folder(recorded)).doesNotExist();
        }
    }

    /** The server that captured is gone: the next attempt runs on another one, which has only its own mirror. */
    @Test
    void shouldGiveTheCopyOfALostServerToTheNextAttemptOnAnotherServer() throws Exception {
        var job = runningJob("kept-copy");
        var a = new Server(temporary.resolve("a"), job);
        var b = new Server(temporary.resolve("b"), job);
        a.captureKept(job).close();
        var first = jobs.findById(job.getId()).orElseThrow();
        UUID copy = Objects.requireNonNull(first.getEvidenceCopyId());
        RuntimeJobTestData.reclaim(jdbc, job);
        var next = jobs.findById(job.getId()).orElseThrow();
        assertThat(next.getAttempt()).isEqualTo(first.getAttempt() + 1);

        var kept = b.evidenceReceipts.currentCopy(next).orElseThrow();
        assertThat(kept.id()).isEqualTo(copy);
        assertThat(b.inputs.captured(next)).contains(CAPTURED);
        try (var reused = b.files
                .reuse(
                        next,
                        kept,
                        Map.of(TASK, bytes("attempt 1"), "practices/open.json", bytes("{}")),
                        b.inputs.captured(next).orElseThrow().unreadIssues(),
                        REPORT,
                        null)
                .orElseThrow()) {
            assertThat(reused.unreadIssues()).isEqualTo(CAPTURED.unreadIssues());
            assertThat(b.folder(next).resolve("repos/reviewed/src/App.java")).hasContent(SOURCE);
            assertThat(b.folder(next).resolve("context/item.json")).hasContent(RECORD);
            assertThat(b.folder(next).resolve(TASK)).hasContent("attempt 1");
            assertThat(b.folder(next).resolve("practices/ended.json"))
                    .as("the files of the earlier attempt's practices are not carried over")
                    .doesNotExist();
            assertThat(reused.directories())
                    .singleElement()
                    .satisfies(directory -> assertThat(directory.target()).isEqualTo("repos/reviewed/"));
            assertThat(reused.filesOnDisk().keySet())
                    .containsExactlyInAnyOrderElementsOf(b.inputs.list(next).stream()
                            .map(AttemptInputs.RecordedFile::path)
                            .toList());
        }

        assertThat(jdbc.queryForList(
                        "SELECT id || ' ' || state || ' ' || (payload->>'attempt') FROM person_evidence_copy WHERE job_id=?",
                        String.class,
                        job.getId()))
                .as("the same copy, which the new attempt holds now")
                .containsExactly(copy + " READY " + next.getAttempt());
        assertThat(jobs.findById(job.getId()).orElseThrow().getEvidenceCopyId()).isEqualTo(copy);
        assertThat(b.evidenceReceipts.vouchesForLiveAttempt(job.getId(), job.getWorkspaceId(), next.getAttempt()))
                .isTrue();
        assertThat(b.evidenceReceipts.vouchesForOriginalCopy(
                        copy, job.getId(), job.getWorkspaceId(), first.getAttempt()))
                .as("what the earlier attempt staged from the copy still counts")
                .isTrue();
    }

    /** The attempt lost its lease after it read the work, so only the publication can refuse it. */
    @ParameterizedTest
    @EnumSource(LostLease.class)
    void shouldPublishNothingWhenTheAttemptLostItsLeaseDuringItsCapture(LostLease lost) throws Exception {
        var job =
                runningJob("lost-writer-" + lost.name().toLowerCase(Locale.ROOT).replace('_', '-'));
        var earlier = runningJob(workspaces.findById(job.getWorkspaceId()).orElseThrow(), "copied-history");
        var a = new Server(temporary.resolve("a"), job);
        a.captureKept(earlier, () -> a.recorder.recordWriter(person("quoted-in-history")))
                .close();

        assertThatThrownBy(() -> a.captureKept(job, () -> {
                    a.recorder.recordWriter(person("writer"));
                    a.recorder.recordCopiedJob(earlier.getId());
                    lose(lost, job.getId());
                }))
                .hasRootCauseInstanceOf(StaleRunException.class);

        var after = jobs.findById(job.getId()).orElseThrow();
        assertThat(after.getEvidenceCopyId()).isNull();
        assertThat(a.evidenceReceipts.currentCopy(after)).isEmpty();
        assertThat(rows(job)).isZero();
        assertThat(jdbc.queryForList("""
                        SELECT concat_ws(' ', state, payload->>'abortedAttempt', payload->>'attempt', payload->>'copy',
                            (SELECT string_agg(person->>'subject', ',' ORDER BY person->>'subject')
                             FROM jsonb_array_elements(payload->'identities') person))
                        FROM person_evidence_copy WHERE job_id=?
                        """, String.class, job.getId()))
                .as("the receipt has its end, vouches for no attempt, and names everybody whom the capture copied")
                .containsExactly("READY 0 quoted-in-history,writer");

        if (lost == LostLease.EXPIRED) RuntimeJobTestData.reclaim(jdbc, job);
        var next = jobs.findById(job.getId()).orElseThrow();
        a.captureKept(next).close();
        assertThat(a.evidenceReceipts.currentCopy(jobs.findById(job.getId()).orElseThrow()))
                .isPresent();
        assertThat(a.evidenceReceipts
                        .custody(job.getWorkspaceId(), List.of(job.getId()), null)
                        .complete())
                .as("the results of the next attempt can be admitted")
                .isTrue();
    }

    private static PersonCopyIdentity person(String subject) {
        return new PersonCopyIdentity("GITLAB", "https://lost-writer.example", subject, null);
    }

    private enum LostLease {
        CLAIMED_AGAIN,
        EXPIRED
    }

    /** Reads the job itself: a new claim writes its attempt into the job that it gets, and the loser keeps its own. */
    private void lose(LostLease lost, UUID jobId) {
        var current = jobs.findById(jobId).orElseThrow();
        switch (lost) {
            case CLAIMED_AGAIN -> RuntimeJobTestData.reclaim(jdbc, current);
            case EXPIRED ->
                RuntimeJobTestData.leaseUntil(jdbc, current, Instant.now().minusSeconds(60));
        }
    }

    /** The copy fence, with a step of another writer just before it admits a capture or a takeover. */
    private PersonDataCopyFence beforeAdmission(Runnable step) {
        var admitting = mock(PersonDataCopyFence.class, AdditionalAnswers.delegatesTo(fence));
        doAnswer(call -> {
                    step.run();
                    return fence.capture();
                })
                .when(admitting)
                .capture();
        return admitting;
    }

    private List<@Nullable String> receipts(ReviewJob job) {
        return jdbc.queryForList(
                "SELECT id || state || payload::text FROM person_evidence_copy WHERE job_id=? ORDER BY id",
                String.class,
                job.getId());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "DELETE FROM review_attempt_input WHERE path='context/item.json' AND job_id=?",
                "UPDATE review_attempt_input SET sha256=repeat('0',64) WHERE path='context/item.json' AND job_id=?",
                "UPDATE review_attempt_input SET content='changed' WHERE path='context/item.json' AND job_id=?"
            })
    void shouldNotBuildAnAttemptFromACopyWhoseFilesAreNotTheRecordedOnes(String damage) throws Exception {
        var job = runningJob("damaged-copy-" + Integer.toHexString(damage.hashCode()));
        var a = new Server(temporary.resolve("a"), job);
        var b = new Server(temporary.resolve("b"), job);
        a.captureKept(job).close();
        RuntimeJobTestData.reclaim(jdbc, job);
        var next = jobs.findById(job.getId()).orElseThrow();
        var kept = b.evidenceReceipts.currentCopy(next).orElseThrow();
        assertThat(jdbc.update(damage, job.getId())).isOne();

        assertThat(b.files.reuse(next, kept, Map.of(TASK, bytes("attempt 1")), null, REPORT, null))
                .as("the attempt captures the work again")
                .isEmpty();

        assertThat(b.folder(next)).doesNotExist();
    }

    @Test
    void shouldKeepTheWriterOfTheFirstCaptureOnTheReceiptThatEndsTheRestartedReview() throws Exception {
        var job = runningJob("writers-after-restart");
        var first = new Server(temporary.resolve("a"), job);
        var original = person("first-author");
        var accounts = context.getBean(AccountRepository.class);
        var developer = accounts.saveAndFlush(new Account("Reviewed developer"));
        ReviewPeopleFixtures.author(jdbc, job.getReviewId(), Objects.requireNonNull(developer.getId()));
        var writer = accounts.saveAndFlush(new Account("First author"));
        var provider = context.getBean(IdentityProviderRepository.class)
                .saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, original.providerOrigin()));
        var link = new Identity();
        link.setAccount(writer);
        link.setProviderId(Objects.requireNonNull(provider.getId()));
        link.setProviderUserKey(original.subject());
        context.getBean(IdentityRepository.class).saveAndFlush(link);

        first.captureKept(job, () -> first.recorder.recordWriter(original)).close();
        var saved = first.evidenceReceipts.currentCopy(job).orElseThrow();
        var practice = job.getInput().assignments().getFirst();
        context.getBean(ReviewItemRepository.class)
                .saveAndFlush(ReviewItem.builder()
                        .workspaceId(job.getWorkspaceId())
                        .reviewId(job.getReviewId())
                        .jobId(job.getId())
                        .practiceId(practice.practiceId())
                        .itemId(practice.itemId())
                        .itemKind("chat.thread")
                        .itemVersion("fixture:1")
                        .state(ReviewItemState.JUDGED)
                        .attemptedAt(Instant.now())
                        .evidenceCopyId(saved.id())
                        .detail(mapper.createObjectNode()
                                .put("admissionAttempt", job.getAttempt())
                                .put("answerDigest", "saved"))
                        .build());

        // The second attempt takes over the copy but saves nothing before it loses the lease.
        RuntimeJobTestData.reclaim(jdbc, job);
        var next = jobs.findById(job.getId()).orElseThrow();
        var second = new Server(temporary.resolve("b"), next);
        var kept = second.evidenceReceipts.currentCopy(next).orElseThrow();
        second.files
                .reuse(next, kept, Map.of(TASK, bytes("attempt 1")), null, REPORT, null)
                .orElseThrow()
                .close();
        RuntimeJobTestData.reclaim(jdbc, next);
        var last = jobs.findById(job.getId()).orElseThrow();
        jdbc.update("DELETE FROM review_attempt_input WHERE job_id=?", job.getId());
        assertThat(second.files.reuse(last, kept, Map.of(TASK, bytes("attempt 2")), null, REPORT, null))
                .isEmpty();

        var later = person("second-author");
        second.captureKept(last, () -> second.recorder.recordWriter(later)).close();

        // The seal runs on a fresh claim with no folder of its own. It reads the last completed capture.
        RuntimeJobTestData.reclaim(jdbc, last);
        var current = jobs.findById(job.getId()).orElseThrow();
        assertThat(second.evidenceReceipts.currentCopy(current).orElseThrow().writers())
                .contains(later)
                .doesNotContain(original);
        writer.setAiChoice(AiChoice.NO_AI);
        writer.setAiChoiceAt(Instant.now());
        accounts.saveAndFlush(writer);
        assertThat(second.receipts.writerRefusesAi(current.getId(), current.getWorkspaceId(), current.getAttempt()))
                .isFalse();
        new TransactionTemplate(transactions)
                .executeWithoutResult(status -> assertThat(
                                context.getBean(ReviewSavedObservations.class).writerRefusesAi(current))
                        .isTrue());

        var admission = admission(second.receipts);
        admission.seal(
                new AdmissionIdentity(
                        current.getId(), current.getWorkspaceId(), current.getAttempt(), current.getRunId()),
                new SealResultsRequestDTO(
                        SandboxLayout.PRACTICE_CONTRACT_VERSION,
                        current.getReviewId(),
                        current.getId(),
                        current.getAttempt()));
        assertThat(second.evidenceReceipts.currentCopy(current).orElseThrow().writers())
                .contains(original, later);
        assertThat(admission.writerRefusesAi(current.getWorkspaceId(), current.getReviewId()))
                .isTrue();
    }

    /** The files go after the attempt built its folder from them and before it takes the copy over. */
    @Test
    void shouldCaptureAgainWhenTheRecordedFilesWentBeforeTheAttemptTookTheCopyOver() throws Exception {
        var job = runningJob("files-gone-before-takeover");
        new Server(temporary.resolve("a"), job).captureKept(job).close();
        RuntimeJobTestData.reclaim(jdbc, job);
        var next = jobs.findById(job.getId()).orElseThrow();
        var b = new Server(
                temporary.resolve("b"),
                job,
                UnaryOperator.identity(),
                beforeAdmission(() -> jdbc.update("DELETE FROM review_attempt_input WHERE job_id=?", job.getId())));
        var kept = b.evidenceReceipts.currentCopy(next).orElseThrow();
        var receipt = receipts(job);

        assertThat(b.files.reuse(next, kept, Map.of(TASK, bytes("attempt 1")), null, REPORT, null))
                .as("the attempt captures the work again")
                .isEmpty();

        assertThat(b.folder(next)).doesNotExist();
        assertThat(rows(job)).as("no list of attempt files alone").isZero();
        assertThat(receipts(job)).isEqualTo(receipt);
    }

    @ParameterizedTest
    @EnumSource(LostLease.class)
    void shouldTakeNothingOverWhenTheAttemptLostItsLeaseBeforeTheTakeover(LostLease lost) throws Exception {
        var job = runningJob(
                "lost-takeover-" + lost.name().toLowerCase(Locale.ROOT).replace('_', '-'));
        new Server(temporary.resolve("a"), job).captureKept(job).close();
        RuntimeJobTestData.reclaim(jdbc, job);
        var next = jobs.findById(job.getId()).orElseThrow();
        var b = new Server(
                temporary.resolve("b"), job, UnaryOperator.identity(), beforeAdmission(() -> lose(lost, job.getId())));
        var kept = b.evidenceReceipts.currentCopy(next).orElseThrow();
        var receipt = receipts(job);
        var files = b.inputs.list(next);

        assertThatThrownBy(() -> b.files.reuse(next, kept, Map.of(TASK, bytes("attempt 1")), null, REPORT, null))
                .isInstanceOf(StaleRunException.class);

        assertThat(receipts(job))
                .as("the receipt still names the earlier attempt")
                .isEqualTo(receipt);
        assertThat(b.inputs.list(next)).isEqualTo(files);
        assertThat(b.folder(next)).doesNotExist();
    }

    @Test
    void shouldReadTheGitLabReceiptWhenAnErasedOidcAccountHasTheSameSubject() throws Exception {
        var job = runningJob("oidc-receipt");
        var server = new Server(temporary.resolve("a"), job);
        var writer = person("74259");
        server.captureKept(job, () -> server.recorder.recordWriter(writer)).close();

        var accounts = context.getBean(AccountRepository.class);
        var administrator = new Account("Erasure administrator");
        administrator.setAppRole(AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var account = accounts.saveAndFlush(new Account("OIDC person"));
        var issuer = context.getBean(IdentityProviderRepository.class)
                .saveAndFlush(
                        new IdentityProvider(IdentityProviderType.OIDC, "https://login-" + job.getId() + ".example"));
        long providerId = Objects.requireNonNull(issuer.getId());
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(providerId);
        identity.setProviderUserKey(writer.subject());
        context.getBean(IdentityRepository.class).saveAndFlush(identity);

        var personData = context.getBean(PersonDataService.class);
        var preview = personData.preview(administratorId, Objects.requireNonNull(account.getId()), List.of());
        var requestId = preview.request().getId();
        personData.requestErasure(requestId, administratorId, true, false);
        personData.run(requestId);

        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(context.getBean(Removals.class).isRemoved(providerId, writer.subject(), null))
                .isTrue();
        assertThat(server.evidenceReceipts.currentCopy(job).orElseThrow().writers())
                .contains(writer);
    }

    /** The erasure marks the receipt after the attempt read the copy and before it takes the copy over. */
    @Test
    void shouldRefuseTheCopyWhenAnErasureTookItWhileTheNextAttemptBuildsItsFolder() throws Exception {
        var job = runningJob("erased-between-attempts");
        var a = new Server(temporary.resolve("a"), job);
        var b = new Server(temporary.resolve("b"), job, checkouts -> (workspaceId, key, target, verified) -> {
            checkouts.copy(workspaceId, key, target, verified);
            jdbc.update("UPDATE person_evidence_copy SET state='ERASED' WHERE job_id=?", job.getId());
        });
        a.captureKept(job).close();
        RuntimeJobTestData.reclaim(jdbc, job);
        var next = jobs.findById(job.getId()).orElseThrow();
        var kept = b.evidenceReceipts.currentCopy(next).orElseThrow();

        assertThatThrownBy(() -> b.files.reuse(next, kept, Map.of(TASK, bytes("attempt 1")), null, REPORT, null))
                .isInstanceOf(EvidenceReceipts.CopyUnavailableException.class);

        assertThat(b.folder(next)).doesNotExist();
        assertThat(b.evidenceReceipts.currentCopy(next)).isEmpty();
    }

    /**
     * The erased person wrote in the captured work and is not the person whose work is reviewed. The erasure removes the
     * job with its copy, and the review ends as any cancelled one, whether it runs or waits: nothing it keeps says for
     * whom.
     */
    @ParameterizedTest
    @EnumSource(
            value = ReviewJobStatus.class,
            names = {"RUNNING", "QUEUED"})
    void shouldEndAnOpenReviewAndItsCopyWhenAPersonInTheCopyIsErased(ReviewJobStatus status) throws Exception {
        var job = runningJob("erased-writer-" + status.name().toLowerCase(Locale.ROOT));
        String origin = "https://erased-writer-" + job.getId() + ".example";
        var provider = context.getBean(IdentityProviderRepository.class)
                .saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, origin));
        var administrator = new Account("Erasure administrator");
        administrator.setAppRole(AppRole.APP_ADMIN);
        long administratorId = Objects.requireNonNull(context.getBean(AccountRepository.class)
                .saveAndFlush(administrator)
                .getId());
        var a = new Server(temporary.resolve("a"), job);
        a.captureKept(job, () -> a.recorder.recordWriter(new PersonCopyIdentity("GITLAB", origin, "42", null)))
                .close();
        if (status == ReviewJobStatus.QUEUED)
            RuntimeJobTestData.updateJobs(jdbc, "UPDATE review_job SET status='QUEUED' WHERE id=?", job.getId());
        assertThat(rows(job)).isPositive();

        assertThat(a.inputs.list(job))
                .extracting(AttemptInputs.RecordedFile::path)
                .contains(SandboxLayout.MANIFEST_PATH);
        var identities = List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null));
        var writer = new PersonScope(null, identities, List.of());
        var store = a.catalog.contributors().stream()
                .filter(row -> row.store().equals("review_attempt_input"))
                .findFirst()
                .orElseThrow();
        assertThat(PersonDataBundles.records(store, store.select(writer), writer))
                .containsExactly(mapper.createObjectNode()
                        .put("jobId", job.getId().toString())
                        .put("workspaceId", Long.toString(job.getWorkspaceId()))
                        .put("kind", "captured-work-of-an-open-review"));
        var personData = context.getBean(PersonDataService.class);
        var preview = personData.preview(administratorId, null, identities);
        personData.requestErasure(preview.request().getId(), administratorId, true, false);
        personData.run(preview.request().getId());

        assertThat(rows(job)).isZero();
        assertThat(jobs.findById(job.getId())).isEmpty();
        assertThat(jdbc.queryForList(
                        "SELECT state FROM person_evidence_copy WHERE job_id=?", String.class, job.getId()))
                .doesNotContain("CAPTURING", "READY");
        assertThat(jdbc.queryForList(
                        "SELECT status || '/' || stop_reason FROM review WHERE id=?", String.class, job.getReviewId()))
                .as("the same end for a review that waits as for one that runs")
                .containsExactly("CANCELLED/CANCELLED");
        a.catalog.retireReceiptsOfDeletedJobs(500);
        assertThat(receipts(job)).as("the receipt goes after its files").isEmpty();
    }

    private static final String TASK = "task.json";

    private static final AutomatedReviewReadinessReport REPORT =
            RuntimeJobTestData.readyReport("chat.thread", Instant.parse("2026-10-14T10:00:00Z"));

    private static final CapturedInputs CAPTURED = new CapturedInputs(
            JsonNodeFactory.instance.objectNode().put("title", "Captured"),
            Map.of(31L, List.of("context/item.json")),
            Instant.parse("2026-10-14T10:00:00Z"),
            REPORT,
            List.of(new UnreadIssue("team/docs#7", UnreadIssue.Reason.NOT_OPENED)));

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static final String BUILT_WITHOUT_LOCKS = "transaction=false, locks free=true";

    /** A server without the attempt's folder: its admission, and how each checkout build it ran found the locks. */
    private final class Replica {
        final List<String> builds = new ArrayList<>();
        final Server server;
        final ResultAdmissionService admission;
        final AnswerAdmission answers;

        Replica(String name, ReviewJob job) {
            server = new Server(
                    temporary.resolve("replica-" + name), job, checkouts -> (workspaceId, key, target, verified) -> {
                        builds.add("transaction=" + TransactionSynchronizationManager.isActualTransactionActive()
                                + ", locks free=" + locksFree(job));
                        checkouts.copy(workspaceId, key, target, verified);
                    });
            admission = admission(server.receipts);
            answers = new AnswerAdmission(
                    jobs,
                    context.getBean(ReviewJobAssignments.class),
                    server.receipts,
                    mapper,
                    transactions,
                    context.getBean(ReviewWriteGuard.class),
                    context.getBean(ReviewCompletion.class),
                    admission);
        }
    }

    @Test
    void shouldPreserveFrozenFilePermissionsAcrossServers() throws Exception {
        var job = runningJob("evidence-permissions");
        var a = new Server(temporary.resolve("a"), job);
        var b = new Server(temporary.resolve("b"), job);
        Path program = Files.writeString(temporary.resolve("program.sh"), "#!/bin/sh\nprintf 'restored-program'\n");
        Files.setPosixFilePermissions(program, PosixFilePermissions.fromString("rwxr-xr-x"));
        Path data = Files.writeString(temporary.resolve("data.txt"), "program input");
        Files.setPosixFilePermissions(data, PosixFilePermissions.fromString("rw-------"));

        try (var captured = a.capture(job, Map.of("practices/program.sh", program, "practices/data.txt", data))) {
            var recorded = record(job, captured, null);
            b.files.ensureAttemptFolder(recorded, () -> {}, Runnable::run);

            for (String path : List.of("practices/program.sh", "practices/data.txt", "context/item.json")) {
                Path original = a.folder(recorded).resolve(path);
                Path restored = b.folder(recorded).resolve(path);
                assertThat(restored).hasSameBinaryContentAs(original);
                assertThat(Files.getPosixFilePermissions(restored))
                        .as("the frozen permissions of %s", path)
                        .isEqualTo(Files.getPosixFilePermissions(original));
            }
            assertThat(Files.isExecutable(b.folder(recorded).resolve("practices/program.sh")))
                    .isTrue();
            assertThat(Files.isExecutable(b.folder(recorded).resolve("practices/data.txt")))
                    .isFalse();
            assertThat(Files.isExecutable(b.folder(recorded).resolve("context/item.json")))
                    .isFalse();
        }
    }

    @Test
    void aRebuildThatDiffersFromTheRecordedDigestIsACaptureFailureNotMissingEvidence() throws Exception {
        var job = runningJob("evidence-mismatch");
        var a = new Server(temporary.resolve("a"), job);
        var b = new Server(temporary.resolve("b"), job);
        try (var captured = a.capture(job)) {
            var recorded = record(job, captured, "0".repeat(64));

            var failure = catchThrowableOfType(
                    CheckoutUnverifiedException.class,
                    () -> b.files.ensureAttemptFolder(recorded, () -> {}, Runnable::run));
            assertThat(failure.reason()).isEqualTo(CheckoutUnverifiedException.Reason.MISMATCH);
            assertThat(b.folder(recorded)).doesNotExist();

            // What the admission endpoint does with it: the attempt ends with the capture failure as its reason.
            var captureFailures = AttemptCaptureFailuresFixture.from(context);
            var identity = new AdmissionIdentity(
                    recorded.getId(), recorded.getWorkspaceId(), recorded.getAttempt(), recorded.getRunId());
            assertThat(captureFailures.fail(identity, failure)).isTrue();
            assertThat(captureFailures.fail(identity, failure))
                    .as("the ended attempt no longer holds its run, so nothing more is written")
                    .isFalse();
            var row = jdbc.queryForMap("""
                    SELECT status, capture->'preparationFailure' AS failure,
                      COALESCE(capture::text,'') || COALESCE(output::text,'') AS recorded
                    FROM review_job WHERE id=?
                    """, job.getId());
            assertThat(row.get("status")).isEqualTo("FAILED");
            var diagnosis = mapper.readTree(String.valueOf(row.get("failure")));
            assertThat(diagnosis.path("captureCode").asString()).isEqualTo("CHECKOUT_UNVERIFIED");
            assertThat(diagnosis.path("stage").asString()).isEqualTo("INPUTS");
            assertThat(diagnosis.path("kind").asString()).isEqualTo("SOURCE_CAPTURE");
            assertThat(diagnosis.path("attempt").asInt()).isEqualTo(recorded.getAttempt());
            assertThat(String.valueOf(row.get("recorded"))).doesNotContain("SOURCE_UNAVAILABLE");
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM review_practice p WHERE p.review_id=?"
                                    + " AND row_to_json(p)::text LIKE '%SOURCE_UNAVAILABLE%'",
                            Long.class, recorded.getReviewId()))
                    .as("no practice refuses a citation for a source that only this server lacked")
                    .isZero();
        }
    }

    @Test
    void erasureCompletesWithoutEitherServerAndEachRemovesItsOwnFolderInItsNextPass() throws Exception {
        var job = runningJob("evidence-erasure");
        var a = new Server(temporary.resolve("a"), job);
        var b = new Server(temporary.resolve("b"), job);
        var captured = a.capture(job);
        ReviewJob recorded;
        try {
            recorded = record(job, captured, null);
            b.files.ensureAttemptFolder(recorded, () -> {}, Runnable::run);
            assertThat(b.reads.readText(
                            recorded,
                            "context/item.json",
                            ProvenanceDigest.sha256Hex(RECORD.getBytes(StandardCharsets.UTF_8))))
                    .contains(RECORD);
            assertThat(rows(job)).isPositive();

            a.catalog.eraseJobEvidence(Set.of(job.getId()));

            assertThat(rows(job))
                    .as("the erasure deletes the recorded files at once")
                    .isZero();
            assertThat(jdbc.queryForList(
                            "SELECT state FROM person_evidence_copy WHERE job_id=?", String.class, job.getId()))
                    .containsOnly("ERASED");
            assertThat(b.catalog.removeErasedFolders()).isEqualTo(new ErasedFolders(1, 0));
            assertThat(b.folder(recorded)).doesNotExist();
            // Server A's runtime still holds its folder: its pass leaves it for the next one.
            assertThat(a.catalog.removeErasedFolders())
                    .as("the held folder remains, and the pass counts it")
                    .isEqualTo(new ErasedFolders(0, 1));
            assertThat(a.folder(recorded)).exists();
        } finally {
            captured.close();
        }
        assertThat(a.catalog.removeErasedFolders()).isEqualTo(new ErasedFolders(1, 0));
        assertThat(a.folder(recorded)).doesNotExist();
        var c = new Server(temporary.resolve("c"), job);
        c.files.ensureAttemptFolder(recorded, () -> {}, Runnable::run);
        assertThat(c.reads.readText(
                        recorded,
                        "context/item.json",
                        ProvenanceDigest.sha256Hex(RECORD.getBytes(StandardCharsets.UTF_8))))
                .as("no server rebuilds an erased attempt")
                .isEmpty();
    }

    @Test
    void shouldDeleteRecordedInputsWhenTheCaptureContainsAnErasedPerson() {
        var provider = context.getBean(IdentityProviderRepository.class)
                .saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://suppressed-evidence.example"));
        databaseTestUtils.erase(Objects.requireNonNull(provider.getId()), "42", "");
        var job = runningJob("suppressed-capture-inputs");
        var a = new Server(temporary.resolve("suppressed"), job);
        a.files.beginPersonCapture(job);
        a.recorder.recordIdentity(new PersonCopyIdentity("GITLAB", "https://suppressed-evidence.example", "42", null));

        assertThatThrownBy(() -> a.files.prepare(
                        job,
                        new PreparedEvidence(
                                Map.of("context/person.json", RECORD.getBytes(StandardCharsets.UTF_8)), null),
                        null))
                .isInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("Copied evidence contains an erased native identity");
        assertThat(rows(job)).isZero();
        assertThat(a.folder(job)).doesNotExist();
    }

    @Test
    void shouldWaitForSnapshotAdmissionBeforeHoldingTheMirrorReadLock() throws Exception {
        var job = runningJob("checkout-lock-order");
        var key = new RepositoryKey(job.getWorkspaceId(), 4242L);
        var locks = new GitRepositoryLockManager();
        var requested = new CountDownLatch(1);
        var admission = mock(PersonDataCopyFence.class, invocation -> {
            if (!invocation.getMethod().getName().equals("capture"))
                throw new AssertionError("Only capture admission is needed for a checkout");
            requested.countDown();
            return fence.capture();
        });
        var properties = new GitRepositoryProperties(true, 2, 1L << 30, 1L << 40);
        var layout = new FabricLayout(temporary.resolve("checkout-lock-order").toString());
        var transports = GitTransportFixtures.guarded();
        var manager = new GitRepositoryManager(properties, locks, layout, transports, new SimpleMeterRegistry());
        var snapshots = new GitTreeSnapshots(manager, properties, locks, layout, transports, admission);
        manager.ensureRepository(key, upstream.toUri().toString(), null);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<GitTreeSnapshots.GitTreeSnapshot> copy;
            var erasure = fence.erase();
            try (erasure) {
                copy = executor.submit(() -> snapshots.readTreeSnapshot(key, head, head));
                assertThat(requested.await(30, TimeUnit.SECONDS)).isTrue();
                // A blocked database admission must not prevent a mirror writer from completing.
                assertThat(executor.submit(() -> locks.withWriteLock(key, () -> true))
                                .get(30, TimeUnit.SECONDS))
                        .isTrue();
            }
            try (var snapshot = copy.get(30, TimeUnit.SECONDS)) {
                assertThat(snapshot.stagingDir().resolve("src/App.java")).hasContent(SOURCE);
            }
        }
    }

    @Test
    void shouldBuildRepositoryOwnedCheckoutsWhileErasureWaitsForTheAdmittingTransaction() throws Exception {
        var job = runningJob("checkout-transaction-admission");
        var key = new RepositoryKey(job.getWorkspaceId(), 4242L);
        var postgres = PostgreSQLTestContainer.getInstance();
        var guardedSource =
                new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        var options = new Properties();
        // A regression that requests another session must fail rather than hang this test indefinitely.
        options.setProperty("options", "-c lock_timeout=5s");
        guardedSource.setConnectionProperties(options);
        var properties = new GitRepositoryProperties(true, 2, 1L << 30, 1L << 40);
        var locks = new GitRepositoryLockManager();
        var layout = new FabricLayout(temporary.resolve("checkout-transaction").toString());
        var transports = GitTransportFixtures.guarded();
        var manager = new GitRepositoryManager(properties, locks, layout, transports, new SimpleMeterRegistry());
        var snapshots = new GitTreeSnapshots(
                manager,
                properties,
                locks,
                layout,
                transports,
                new PostgresPersonDataCopyFence(guardedSource, new JdbcTemplate(guardedSource)));
        manager.ensureRepository(key, upstream.toUri().toString(), null);
        String tree;
        try (var git = Git.open(upstream.toFile())) {
            tree = Objects.requireNonNull(git.getRepository().resolve(head + "^{tree}"))
                    .name();
        }
        Path target = temporary.resolve("transaction-checkout");
        var eraserPid = new AtomicLong();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var erasure = new AtomicReference<Future<?>>();
            try {
                new TransactionTemplate(transactions).executeWithoutResult(status -> {
                    fence.holdForCapture();
                    erasure.set(executor.submit(() -> new TransactionTemplate(transactions)
                            .executeWithoutResult(erase -> {
                                eraserPid.set(Objects.requireNonNull(
                                        jdbc.queryForObject("SELECT pg_backend_pid()", Long.class)));
                                fence.holdForErasure();
                            })));
                    await().atMost(Duration.ofSeconds(30))
                            .until(() -> Boolean.TRUE.equals(jdbc.queryForObject(
                                    "SELECT EXISTS(SELECT 1 FROM pg_locks WHERE pid=? AND locktype='advisory'"
                                            + " AND classid=2165 AND objid=1 AND NOT granted)",
                                    Boolean.class,
                                    eraserPid.get())));
                    assertThat(snapshots.copyCheckout(key, head, tree, null, target))
                            .isTrue();
                    assertThat(snapshots.copyCheckout(key, head, tree, null, temporary.resolve("cached-copy")))
                            .isFalse();
                    assertThat(snapshots.copyCheckout(
                                    key, head, tree, List.of("src/App.java"), temporary.resolve("scan-copy")))
                            .isTrue();
                    assertThat(target.resolve("src/App.java")).hasContent(SOURCE);
                    assertThat(temporary.resolve("scan-copy/src/App.java")).hasContent(SOURCE);
                });
            } finally {
                Future<?> waitingErasure = erasure.get();
                if (waitingErasure != null) waitingErasure.get(30, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void shouldRetainRealErasureAdmissionAfterWorkerDetachAndFailedPhysicalCleanup() throws Exception {
        var job = runningJob("failed-context-copy");
        var spool = new FabricLayout(temporary.resolve("context-copy").toString()).spool();
        EvidenceSpool.Copy copy;
        var scope = spool.capture(job.getWorkspaceId(), fence::capture);
        try (scope) {
            copy = spool.directory(job.getWorkspaceId());
        }
        try (copy) {
            Path folder = Files.createDirectory(copy.path().resolve("source"));
            Files.writeString(folder.resolve("private.java"), SOURCE);
            putOutOfReach(folder);

            assertThatThrownBy(copy::close).isInstanceOf(IOException.class);
            var held = new TransactionTemplate(transactions)
                    .execute(status -> jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(2165,1)", Boolean.class));
            assertThat(held).isFalse();

            putInReach(folder);
            assertThat(folder.resolve("private.java")).hasContent(SOURCE);
            assertThat(spool.reconcile()).isZero();
            assertThat(copy.path()).doesNotExist();
            var acquired = new TransactionTemplate(transactions)
                    .execute(status -> jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(2165,1)", Boolean.class));
            assertThat(acquired).isTrue();
        }
    }

    /**
     * Moves what {@code folder} holds below so many folders that its path is longer than the system takes. So nobody can
     * remove it by its path, root included. Each move names a short path.
     */
    private void putOutOfReach(Path folder) throws IOException {
        for (int level = 0; level < LEVELS_OUT_OF_REACH; level++) {
            Path outer = Files.createDirectory(temporary.resolve("outer"));
            Files.move(folder, outer.resolve(LONG_NAME));
            Files.move(outer, folder);
        }
    }

    private void putInReach(Path folder) throws IOException {
        for (int level = 0; level < LEVELS_OUT_OF_REACH; level++) {
            Path inner = temporary.resolve("inner");
            Files.move(folder.resolve(LONG_NAME), inner);
            Files.delete(folder);
            Files.move(inner, folder);
        }
    }

    @Test
    void shouldRemoveGatewayArchivesWithTheirReceiptOwnedAttempt() throws Exception {
        var job = runningJob("receipt-owned-archives");
        var server = new Server(temporary.resolve("archives"), job);
        var sessions = new SandboxGatewaySessions();
        Path archive;
        try {
            try (var captured = server.capture(job)) {
                record(job, captured, null);
                var input = new SandboxWorkspaceManager()
                        .createInputArchive(
                                server.files.archiveDirectory(job, false),
                                Map.of(),
                                captured.filesOnDisk(),
                                captured.directoryPaths());
                archive = input.path();
                assertThat(archive).startsWith(server.folder(job));
                var session = sessions.register(job.getId(), input);
                try (var download = new GZIPInputStream(session.download())) {
                    assertThat(download.readAllBytes()).containsSequence(SOURCE.getBytes(StandardCharsets.UTF_8));
                }
                server.catalog.eraseJobEvidence(Set.of(job.getId()));
                assertThat(jdbc.queryForObject(
                                "SELECT state FROM person_evidence_copy WHERE job_id=? AND workspace_id=?",
                                String.class,
                                job.getId(),
                                job.getWorkspaceId()))
                        .isEqualTo("ERASED");
                assertThat(server.catalog.removeErasedFolders().remaining()).isPositive();
                assertThat(archive).exists();
            }
            assertThat(server.catalog.removeErasedFolders().remaining()).isZero();
            assertThat(archive).doesNotExist();
        } finally {
            sessions.closeJob(job.getId());
        }
    }

    @Test
    void shouldRemoveACrashedCaptureBeforeAdmittingWorkAndRetainItsErasureReceipt() throws Exception {
        var job = runningJob("spool-crash");
        String origin = "https://spool-" + job.getId() + ".example";
        var provider = context.getBean(IdentityProviderRepository.class)
                .saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, origin));
        var administrator = new Account("Spool erasure administrator");
        administrator.setAppRole(AppRole.APP_ADMIN);
        long administratorId = Objects.requireNonNull(context.getBean(AccountRepository.class)
                .saveAndFlush(administrator)
                .getId());
        var personData = context.getBean(PersonDataService.class);
        Path home = temporary.resolve("crashed-server");
        Path output = temporary.resolve("capture.log");
        var postgres = PostgreSQLTestContainer.getInstance();
        try (var signal = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            signal.setSoTimeout(30_000);
            var builder = new ProcessBuilder(
                            ProcessHandle.current().info().command().orElseThrow(),
                            "-Xmx128m",
                            "-cp",
                            System.getProperty("java.class.path"),
                            CrashedCapture.class.getName(),
                            home.toString(),
                            job.getId().toString(),
                            Long.toString(job.getWorkspaceId()),
                            Integer.toString(job.getAttempt()),
                            origin,
                            Integer.toString(signal.getLocalPort()))
                    .redirectErrorStream(true)
                    .redirectOutput(output.toFile());
            builder.environment().put("SPOOL_TEST_JDBC_URL", postgres.getJdbcUrl());
            builder.environment().put("SPOOL_TEST_JDBC_USER", postgres.getUsername());
            builder.environment().put("SPOOL_TEST_JDBC_PASSWORD", postgres.getPassword());
            Process capture = builder.start();
            try (Socket ready = signal.accept()) {
                ready.setSoTimeout(30_000);
                Path copied = Path.of(new DataInputStream(ready.getInputStream()).readUTF());
                assertThat(copied).startsWith(home.resolve(".evidence-spool/" + job.getWorkspaceId()));
                assertThat(copied.resolve("private.java")).hasContent(SOURCE);
                var receipt = jdbc.queryForMap(
                        "SELECT state,payload::text AS payload FROM person_evidence_copy WHERE job_id=? AND workspace_id=?",
                        job.getId(),
                        job.getWorkspaceId());
                assertThat(receipt.get("state")).isEqualTo("CAPTURING");
                assertThat(String.valueOf(receipt.get("payload"))).contains(origin, "42");
                var erasureAdmitted = new TransactionTemplate(transactions)
                        .execute(status ->
                                jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(2165,1)", Boolean.class));
                assertThat(erasureAdmitted).isFalse();
                // Forced termination runs neither close nor finally, and leaves the receipt committed.
                capture.destroyForcibly();
                assertThat(capture.waitFor(30, TimeUnit.SECONDS)).isTrue();
                var preview = personData.preview(
                        administratorId,
                        null,
                        List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null)));
                personData.requestErasure(preview.request().getId(), administratorId, true, false);
                personData.run(preview.request().getId());
                assertThat(personData.get(preview.request().getId()).request().getState())
                        .isEqualTo(PersonDataRequest.State.COMPLETE);
                assertThat(jdbc.queryForObject(
                                "SELECT state FROM person_evidence_copy WHERE job_id=? AND workspace_id=?",
                                String.class,
                                job.getId(),
                                job.getWorkspaceId()))
                        .isEqualTo("ERASED");
                var restarted = new FabricLayout(home.toString());
                assertThat(copied.getParent()).doesNotExist();
                assertThat(restarted.spool().reconcile()).isZero();
                assertThat(jdbc.queryForObject(
                                "SELECT payload::text FROM person_evidence_copy WHERE job_id=? AND workspace_id=?",
                                String.class,
                                job.getId(),
                                job.getWorkspaceId()))
                        .doesNotContain(origin, "42");
            } finally {
                capture.destroyForcibly();
                assertThat(capture.waitFor(30, TimeUnit.SECONDS))
                        .as(Files.readString(output))
                        .isTrue();
            }
        }
    }

    /** Runs the production capture fence and receipt writer, then dies while its owned copy is live. */
    public static final class CrashedCapture {
        public static void main(String[] args) throws Exception {
            var source = new DriverManagerDataSource(
                    Objects.requireNonNull(System.getenv("SPOOL_TEST_JDBC_URL")),
                    Objects.requireNonNull(System.getenv("SPOOL_TEST_JDBC_USER")),
                    Objects.requireNonNull(System.getenv("SPOOL_TEST_JDBC_PASSWORD")));
            var jdbc = new JdbcTemplate(source);
            long workspace = Long.parseLong(args[2]);
            var job = Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT id,review_id,run_id FROM review_job WHERE id=? AND workspace_id=?",
                    (row, number) -> {
                        var found = new ReviewJob();
                        found.setId(row.getObject("id", UUID.class));
                        found.setReviewId(row.getObject("review_id", UUID.class));
                        found.setRunId(row.getObject("run_id", UUID.class));
                        found.setWorkspaceId(workspace);
                        return RuntimeJobTestData.attempt(found, Integer.parseInt(args[3]));
                    },
                    UUID.fromString(args[1]),
                    workspace));
            var layout = new FabricLayout(args[0]);
            var recorder = new ExactPersonDataCopyRecorder();
            var objectMapper = new ObjectMapper();
            var copyFence = new PostgresPersonDataCopyFence(source, jdbc);
            var captures = new EvidenceCaptures(
                    layout,
                    jdbc,
                    objectMapper,
                    recorder,
                    copyFence,
                    new EvidenceReceipts(layout, jdbc, objectMapper, copyFence),
                    new DefaultListableBeanFactory().getBeanProvider(AgentSandboxes.class),
                    new TransactionTemplate(new DataSourceTransactionManager(source)),
                    mock(AgentRuns.class));
            captures.beginCapture(job);
            recorder.recordIdentity(new PersonCopyIdentity("GITLAB", args[4], "42", null));
            var copy = layout.spool().directory(workspace);
            Files.writeString(copy.path().resolve("private.java"), SOURCE);
            try (var signal = new Socket(InetAddress.getLoopbackAddress(), Integer.parseInt(args[5]))) {
                var ready = new DataOutputStream(signal.getOutputStream());
                ready.writeUTF(copy.path().toString());
                ready.flush();
                signal.getInputStream().read();
            }
        }
    }

    /** Whether another session takes the job's row lock, its review's row lock and the erasure side of copy admission. */
    private boolean locksFree(ReviewJob job) {
        return CompletableFuture.supplyAsync(() -> {
                    try {
                        return Boolean.TRUE.equals(new TransactionTemplate(transactions).execute(status -> {
                            jdbc.queryForList("SELECT id FROM review_job WHERE id=? FOR UPDATE NOWAIT", job.getId());
                            jdbc.queryForList("SELECT id FROM review WHERE id=? FOR UPDATE NOWAIT", job.getReviewId());
                            return jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(2165,1)", Boolean.class);
                        }));
                    } catch (DataAccessException held) {
                        return false;
                    }
                })
                .orTimeout(30, TimeUnit.SECONDS)
                .join();
    }

    /** This server's admission: its own evidence folders, and the shared PostgreSQL. */
    private ResultAdmissionService admission(AttemptCopyReceipts receipts) {
        return new ResultAdmissionService(
                jobs,
                context.getBean(ReviewJobAssignments.class),
                receipts,
                mapper,
                transactions,
                context.getBean(ReviewWriteGuard.class),
                context.getBean(ReviewCompletion.class),
                context.getBean(AgentRuns.class));
    }

    /** What the executor records with the attempt's capture: its directories, checkout digests and checkout keys. */
    private ReviewJob record(ReviewJob job, PreparedJobInputs captured, @Nullable String digestOverride) {
        var capture = mapper.createObjectNode();
        capture.putArray("directories").add("repos/reviewed/");
        var digests = JobEvidenceFiles.checkoutDigests(captured.directories());
        capture.set(
                JobEvidenceFiles.CHECKOUTS,
                mapper.valueToTree(digestOverride == null ? digests : Map.of("repos/reviewed/", digestOverride)));
        var keys = mapper.createObjectNode();
        for (var directory : captured.directories())
            keys.set(directory.target(), mapper.valueToTree(directory.checkout()));
        capture.set(JobEvidenceFiles.CHECKOUT_KEYS, keys);
        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET capture=CAST(? AS jsonb) WHERE id=?",
                mapper.writeValueAsString(capture),
                job.getId());
        return jobs.findById(job.getId()).orElseThrow();
    }

    private long rows(ReviewJob job) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM review_attempt_input WHERE job_id=?", Long.class, job.getId()));
    }

    private ReviewJob runningJob(String name) {
        return runningJob(workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(name)), name);
    }

    private ReviewJob runningJob(Workspace workspace, String name) {
        var work = modelFixtures.work(workspace, name, "chat.thread", sourceIds.incrementAndGet());
        var job = work.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        return RuntimeJobTestData.save(new TransactionTemplate(transactions), jdbc, jobs, job);
    }

    /** One server: its own disk, mirror, checkout cache and evidence folders, and the shared PostgreSQL. */
    private final class Server {
        final GitRepositoryManager git;
        final GitTreeSnapshots snapshots;
        final EvidenceFolderPersonDataCatalog catalog;
        final JobEvidenceFiles files;
        final EvidenceFileReads reads;
        final AttemptCopyReceipts receipts;
        final EvidenceReceipts evidenceReceipts;
        final AttemptInputs inputs;
        final RepositoryKey key;
        final ExactPersonDataCopyRecorder recorder = new ExactPersonDataCopyRecorder();
        private final Path root;

        Server(Path root, ReviewJob job) {
            this(root, job, UnaryOperator.identity());
        }

        Server(Path root, ReviewJob job, UnaryOperator<CapturedCheckouts> checkouts) {
            this(root, job, checkouts, fence);
        }

        /** @param admission the copy fence as the captures and the takeovers of this server meet it */
        Server(Path root, ReviewJob job, UnaryOperator<CapturedCheckouts> checkouts, PersonDataCopyFence admission) {
            this.root = root;
            key = new RepositoryKey(job.getWorkspaceId(), 4242L);
            var properties = new GitRepositoryProperties(true, 2, 1L << 30, 1L << 40);
            var locks = new GitRepositoryLockManager();
            var layout = new FabricLayout(root.toString());
            var transports = GitTransportFixtures.guarded();
            git = new GitRepositoryManager(properties, locks, layout, transports, new SimpleMeterRegistry());
            snapshots = new GitTreeSnapshots(git, properties, locks, layout, transports, fence);
            // The server's sync has mirrored the monitored repository.
            git.ensureRepository(key, upstream.toUri().toString(), null);
            evidenceReceipts = new EvidenceReceipts(layout, jdbc, mapper, fence);
            var captures = new EvidenceCaptures(
                    layout,
                    jdbc,
                    mapper,
                    recorder,
                    admission,
                    evidenceReceipts,
                    new DefaultListableBeanFactory().getBeanProvider(AgentSandboxes.class),
                    new TransactionTemplate(transactions),
                    context.getBean(AgentRuns.class));
            catalog = new EvidenceFolderPersonDataCatalog(
                    new FabricLayout(root.toString()),
                    jdbc,
                    namedJdbc,
                    mapper,
                    recordedWork,
                    context.getBeanProvider(PrivateFeedbackCalls.class),
                    new DefaultListableBeanFactory().getBeanProvider(ReviewAttemptCustody.class),
                    new DefaultListableBeanFactory().getBeanProvider(AgentSandboxes.class),
                    new DefaultListableBeanFactory().getBeanProvider(SandboxGatewaySessions.class),
                    lifecycles,
                    new DefaultListableBeanFactory().getBeanProvider(UnattributedResults.class),
                    new org.springframework.beans.factory.support.DefaultListableBeanFactory()
                            .getBeanProvider(de.tum.cit.aet.hephaestus.reviews.review.CalibrationCleanup.class));
            inputs = new AttemptInputs(
                    inputRows,
                    checkouts.apply(new ScmCapturedCheckouts(
                            git,
                            snapshots,
                            mock(ReviewRepositoryPreparer.class),
                            mock(GitCredentials.class),
                            new SimpleMeterRegistry())),
                    transactions);
            files = new JobEvidenceFiles(
                    new FabricLayout(root.toString()),
                    jobs,
                    Clock.systemUTC(),
                    catalog,
                    evidenceReceipts,
                    captures,
                    inputs);
            reads = new EvidenceFileReads(files, new FabricLayout(root.toString()), inputs);
            receipts = new AttemptCopyReceipts(
                    evidenceReceipts,
                    captures,
                    files,
                    new FabricLayout(root.toString()),
                    jobs,
                    mock(AgentRunAuthority.class),
                    mock(ReviewWriteGuard.class),
                    new TransactionTemplate(transactions),
                    context.getBean(PersonAiChoices.class));
        }

        /** Captures the attempt as a review does: the checkout with its recorded refs, and an API record. */
        PreparedJobInputs capture(ReviewJob job) {
            return capture(job, Map.of());
        }

        PreparedJobInputs capture(ReviewJob job, Map<String, Path> filesOnDisk) {
            return capture(job, filesOnDisk, Map.of(), null, () -> {});
        }

        /** Captures the attempt with what a later attempt of the job needs to go on from the copy. */
        PreparedJobInputs captureKept(ReviewJob job) {
            return captureKept(job, () -> {});
        }

        PreparedJobInputs captureKept(ReviewJob job, Runnable meanwhile) {
            var kind = new SourceKind("docs.document.core");
            var index = new JobFolderIndex(
                    REPORT.contractVersion(),
                    REPORT.catalogDigest(),
                    REPORT.itemKind(),
                    REPORT.manifestCapturedAt(),
                    List.of(new SourceCapture(
                            kind,
                            new SourceCaptureState.NotCollected(SourceAbsenceReason.GOVERNANCE_NOT_EFFECTIVE),
                            EvidenceSnapshotFixtures.citation(kind),
                            List.of())),
                    List.of(),
                    List.of(),
                    List.of());
            return capture(
                    job,
                    Map.of(),
                    Map.of(
                            SandboxLayout.MANIFEST_PATH,
                            mapper.writeValueAsBytes(index),
                            TASK,
                            bytes("attempt 0"),
                            "practices/ended.json",
                            bytes("{}")),
                    new JobEvidenceFiles.Captured(CAPTURED, Set.of(TASK, "practices/ended.json")),
                    meanwhile);
        }

        private PreparedJobInputs capture(
                ReviewJob job,
                Map<String, Path> filesOnDisk,
                Map<String, byte[]> more,
                JobEvidenceFiles.@Nullable Captured kept,
                Runnable meanwhile) {
            files.beginPersonCapture(job);
            try (var snapshot = snapshots.readTreeSnapshot(key, head, head)) {
                var directory = new EvidenceDirectory(
                        "repos/reviewed/",
                        snapshot.stagingDir(),
                        new CheckoutKey(key.repositoryId(), head, snapshot.treeSha(), null, null));
                var staged = new LinkedHashMap<>(filesOnDisk);
                staged.put("repos/reviewed/.git/HEAD", snapshot.stagingDir().resolve(".git/HEAD"));
                staged.put(
                        "repos/reviewed/.git/" + GitRepositoryManager.CAPTURED_REFS,
                        snapshot.stagingDir().resolve(".git/" + GitRepositoryManager.CAPTURED_REFS));
                var written = new LinkedHashMap<>(more);
                written.put("context/item.json", RECORD.getBytes(StandardCharsets.UTF_8));
                meanwhile.run();
                var evidence = new PreparedEvidence(written, staged, List.of(), null, List.of(directory));
                return files.prepare(job, evidence, null, kept, null);
            } finally {
                files.abortPersonCapture(job);
            }
        }

        Path folder(ReviewJob job) {
            return root.resolve("jobs")
                    .resolve(Long.toString(job.getWorkspaceId()))
                    .resolve(job.getId().toString())
                    .resolve(job.getAttempt() + "-"
                            + ProvenanceDigest.sha256Hex(
                                    job.getRunId().toString().getBytes(StandardCharsets.UTF_8)));
        }
    }
}
