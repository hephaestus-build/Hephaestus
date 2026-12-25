package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account.AppRole;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceCaptures;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog.ErasedFolders;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptInputs;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptInputRepository;
import de.tum.cit.aet.hephaestus.reviews.handler.PracticeResultStaging;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.StaleAttemptException;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptCaptureFailuresFixture;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.job.SandboxGatewaySessions;
import de.tum.cit.aet.hephaestus.reviews.job.SandboxWorkspaceManager;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.SealResultsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.result.UnattributedResults;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.GitTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CheckoutKey;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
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
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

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
    void aServerWithoutTheCapturedFolderRebuildsItAndVerifiesTheExactQuote() throws Exception {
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
            assertThat(b.reads.containsUtf8AtLines(
                            recorded, "repos/reviewed/src/App.java", sourceSha, "class App {}", 1, 1))
                    .contains(true);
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
    void shouldBuildAMissingFolderBeforeStagingTakesItsLocksAndNotBeforeASeal() throws Exception {
        var job = runningJob("evidence-admission-rebuild");
        var a = new Server(temporary.resolve("a"), job);
        try (var captured = a.capture(job)) {
            var recorded = record(job, captured, null);
            var identity = new AdmissionIdentity(
                    recorded.getId(), recorded.getWorkspaceId(), recorded.getAttempt(), recorded.getRunId());

            // Staging always reads the folder, so it builds it first. Another review id then refuses the request.
            var staging = new Replica("stage", recorded);
            assertThatThrownBy(() -> staging.admission.stage(
                            identity,
                            new AdmissionRequestDTO(
                                    SandboxLayout.PRACTICE_CONTRACT_VERSION,
                                    UUID.randomUUID(),
                                    recorded.getId(),
                                    recorded.getAttempt(),
                                    List.of(),
                                    List.of(),
                                    null)))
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

    private static final String BUILT_WITHOUT_LOCKS = "transaction=false, locks free=true";

    /** A server without the attempt's folder: its admission, and how each checkout build it ran found the locks. */
    private final class Replica {
        final List<String> builds = new ArrayList<>();
        final Server server;
        final ResultAdmissionService admission;

        Replica(String name, ReviewJob job) {
            server = new Server(
                    temporary.resolve("replica-" + name), job, checkouts -> (workspaceId, key, target, verified) -> {
                        builds.add("transaction=" + TransactionSynchronizationManager.isActualTransactionActive()
                                + ", locks free=" + locksFree(job));
                        checkouts.copy(workspaceId, key, target, verified);
                    });
            admission = admission(server.receipts);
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
        String origin = "https://" + Unique.name("suppressed-evidence") + ".example";
        var provider = context.getBean(IdentityProviderRepository.class)
                .saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, origin));
        databaseTestUtils.erase(Objects.requireNonNull(provider.getId()), "42", "");
        var job = runningJob("suppressed-capture-inputs");
        var a = new Server(temporary.resolve("suppressed"), job);
        a.files.beginPersonCapture(job);
        a.recorder.recordIdentity(new PersonCopyIdentity("GITLAB", origin, "42", null));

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
        String session = Unique.name("context-copy");
        var source = databaseAs(session);
        var ownFence = new PostgresPersonDataCopyFence(source, new JdbcTemplate(source));
        var scope = spool.capture(job.getWorkspaceId(), ownFence::capture);
        try (scope) {
            copy = spool.directory(job.getWorkspaceId());
        }
        try (copy) {
            Path folder = Files.createDirectory(copy.path().resolve("source"));
            Files.writeString(folder.resolve("private.java"), SOURCE);
            putOutOfReach(folder);

            assertThatThrownBy(copy::close).isInstanceOf(IOException.class);
            assertThat(holdsCopyAdmission(session)).isTrue();

            putInReach(folder);
            assertThat(folder.resolve("private.java")).hasContent(SOURCE);
            assertThat(spool.reconcile()).isZero();
            assertThat(copy.path()).doesNotExist();
            assertThat(holdsCopyAdmission(session)).isFalse();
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
                                server.files.archiveDirectory(job),
                                Map.of(),
                                captured.filesOnDisk(),
                                captured.directories());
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
        var personData = TestErasure.of(context)
                .only("person_evidence_copy", "review_attempt_input")
                .build();
        Path home = temporary.resolve("crashed-server");
        Path output = temporary.resolve("capture.log");
        var postgres = PostgreSQLTestContainer.getInstance();
        String session = Unique.name("crashed-capture");
        try (var signal = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            signal.setSoTimeout(30_000);
            var builder = new ProcessBuilder(
                            ProcessHandle.current().info().command().orElseThrow(),
                            "-Xmx128m",
                            // The process lives for one capture, so it starts without the optimizing compiler.
                            "-XX:TieredStopAtLevel=1",
                            "-XX:+UseSerialGC",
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
            builder.environment().put("SPOOL_TEST_JDBC_SESSION", session);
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
                assertThat(holdsCopyAdmission(session)).isTrue();
                // Forced termination runs neither close nor finally, and leaves the receipt committed.
                capture.destroyForcibly();
                assertThat(capture.waitFor(30, TimeUnit.SECONDS)).isTrue();
                var preview = personData.preview(
                        administratorId,
                        null,
                        List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null)));
                personData.requestErasure(preview.request().getId(), administratorId, true, false);
                ErasureFixtures.run(personData, preview.request().getId());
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
            source.setConnectionProperties(
                    sessionName(Objects.requireNonNull(System.getenv("SPOOL_TEST_JDBC_SESSION"))));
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
                    new EvidenceReceipts(layout, jdbc, objectMapper, copyFence));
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

    /** The database for sessions of this name, by which {@link #holdsCopyAdmission} tells them from other tests. */
    private static DriverManagerDataSource databaseAs(String session) {
        var postgres = PostgreSQLTestContainer.getInstance();
        var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        source.setConnectionProperties(sessionName(session));
        return source;
    }

    private static Properties sessionName(String session) {
        var properties = new Properties();
        properties.setProperty("ApplicationName", session);
        return properties;
    }

    /** Whether a session of this name holds the capture side of copy admission, which keeps every erasure out. */
    private boolean holdsCopyAdmission(String session) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM pg_locks held JOIN pg_stat_activity a ON a.pid = held.pid
                    WHERE a.application_name = ? AND held.locktype = 'advisory' AND held.classid = 2165
                      AND held.objid = 1 AND held.mode = 'ShareLock' AND held.granted)
                """, Boolean.class, session));
    }

    /**
     * Whether another session takes the job's row lock, its review's row lock and the erasure side of copy admission.
     * It waits for the copies of other tests to end, while a hold of this caller would last longer than the wait.
     */
    private boolean locksFree(ReviewJob job) {
        return CompletableFuture.supplyAsync(
                        () -> {
                            try {
                                return Boolean.TRUE.equals(new TransactionTemplate(transactions).execute(status -> {
                                    jdbc.queryForList(
                                            "SELECT id FROM review_job WHERE id=? FOR UPDATE NOWAIT", job.getId());
                                    jdbc.queryForList(
                                            "SELECT id FROM review WHERE id=? FOR UPDATE NOWAIT", job.getReviewId());
                                    jdbc.execute("SET LOCAL lock_timeout = '20s'");
                                    jdbc.query("SELECT pg_advisory_xact_lock(2165,1)", rs -> {});
                                    return true;
                                }));
                            } catch (DataAccessException held) {
                                return false;
                            }
                        },
                        Thread::startVirtualThread)
                .orTimeout(30, TimeUnit.SECONDS)
                .join();
    }

    /** This server's admission: its own evidence folders, and the shared PostgreSQL. */
    private ResultAdmissionService admission(AttemptCopyReceipts receipts) {
        return new ResultAdmissionService(
                jobs,
                context.getBean(AdmittedResultQuery.class),
                context.getBean(ReviewJobAssignments.class),
                receipts,
                mapper,
                transactions,
                context.getBean(ReviewWriteGuard.class),
                context.getBean(PracticeResultStaging.class),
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
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(Unique.slug(name)));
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
        final RepositoryKey key;
        final ExactPersonDataCopyRecorder recorder = new ExactPersonDataCopyRecorder();
        private final Path root;

        Server(Path root, ReviewJob job) {
            this(root, job, UnaryOperator.identity());
        }

        Server(Path root, ReviewJob job, UnaryOperator<CapturedCheckouts> checkouts) {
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
            var evidenceReceipts = new EvidenceReceipts(layout, jdbc, mapper, fence);
            var captures = new EvidenceCaptures(layout, jdbc, mapper, recorder, fence, evidenceReceipts);
            catalog = new EvidenceFolderPersonDataCatalog(
                    new FabricLayout(root.toString()),
                    jdbc,
                    namedJdbc,
                    mapper,
                    new DefaultListableBeanFactory().getBeanProvider(ReviewAttemptCustody.class),
                    new DefaultListableBeanFactory().getBeanProvider(AgentSandboxes.class),
                    new DefaultListableBeanFactory().getBeanProvider(SandboxGatewaySessions.class),
                    lifecycles,
                    new DefaultListableBeanFactory().getBeanProvider(UnattributedResults.class));
            files = new JobEvidenceFiles(
                    new FabricLayout(root.toString()),
                    jobs,
                    Clock.systemUTC(),
                    catalog,
                    evidenceReceipts,
                    captures,
                    new AttemptInputs(
                            inputRows,
                            checkouts.apply(new ScmCapturedCheckouts(
                                    git,
                                    snapshots,
                                    mock(ReviewRepositoryPreparer.class),
                                    mock(GitCredentials.class),
                                    new SimpleMeterRegistry())),
                            transactions));
            reads = new EvidenceFileReads(files, new FabricLayout(root.toString()), jobs);
            receipts = new AttemptCopyReceipts(
                    evidenceReceipts,
                    captures,
                    files,
                    new FabricLayout(root.toString()),
                    jobs,
                    mock(AgentRunAuthority.class),
                    mock(ReviewWriteGuard.class),
                    new TransactionTemplate(transactions),
                    mock(PersonAiChoices.class));
        }

        /** Captures the attempt as a review does: the checkout with its recorded refs, and an API record. */
        PreparedJobInputs capture(ReviewJob job) {
            return capture(job, Map.of());
        }

        PreparedJobInputs capture(ReviewJob job, Map<String, Path> filesOnDisk) {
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
                var evidence = new PreparedEvidence(
                        Map.of("context/item.json", RECORD.getBytes(StandardCharsets.UTF_8)),
                        staged,
                        List.of(),
                        null,
                        List.of(directory));
                return files.prepare(job, evidence, null);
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
