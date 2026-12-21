package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.Application;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunReaper;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.PostedText;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.delivery.spi.OnWorkCopyDeadline;
import de.tum.cit.aet.hephaestus.mentor.composer.WorkPlaceScope;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewCompositionContinuation;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.AdmissionResponseDTO;
import de.tum.cit.aet.hephaestus.mentor.runtime.CommitResult;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorWorkPlaceAttempts;
import de.tum.cit.aet.hephaestus.mentor.runtime.Outcome;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewDecision;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorWorkspaceErasure;
import de.tum.cit.aet.hephaestus.mentor.spi.PlaceKind;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.operations.settings.InstanceSettingsService;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.platform.runtime.AgentRuntimeWithoutCluster;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.PracticeQuestion;
import de.tum.cit.aet.hephaestus.practices.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.spi.ReadNeed;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.reviews.handler.FeedbackProducerSelection;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.job.FeedbackProducerReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasis;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasisRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCompletionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewSandboxRuns;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmittedResultDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.SealResultsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.admission.RuntimeNonResultDTO;
import de.tum.cit.aet.hephaestus.reviews.review.admission.SubmittedResultDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStagingStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSealed;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewHandoff;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReviewHistoryStartRows;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.AppliesWhenCheck;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import org.apache.commons.io.FileUtils;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.BootstrapUtils;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * One item review from the worker's admission to its posted copy on the pull request. Admission, preparation, the
 * gate, the target resolver and the send state machine are the application's own beans; only GitHub's GraphQL
 * transport is scripted.
 */
class ReviewToDeliveryContractIntegrationTest extends BaseIntegrationTest {
    private static final Duration KILLED_SERVER_LEASE = Duration.ofSeconds(5);
    private static final String RECORD = "context/pull-request.md";
    private static final String QUOTE = "The export handler now catches the failure and returns without its cause.";
    private static final String SUMMARY = "Keep the failure cause when the export handler gives up.";
    private static final String PLACE_SUMMARY =
            "Name the failure cause in the error message, so the next reader can act on it.";
    private static final String TREE_SOURCE = "scm.repository.tree";
    private static final String TREE_HEAD = SandboxLayout.REPO_MOUNT_RELATIVE + ".git/HEAD";
    private static final String TREE_FILE = "export.txt";
    private static final String UNCITED_FILE = "uncited.txt";
    private static final String CHANGE_RECORD = "context/change.json";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private ResultAdmissionService admission;

    @Autowired
    private CompositionAdmissions compositionAdmissions;

    @Autowired
    private JobEvidenceFiles files;

    @Autowired
    private EvidenceFileReads reads;

    @Autowired
    private PersonDataCopyRecorder recorder;

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private WorkPlaceCompositions workPlaces;

    @Autowired
    private MentorWorkPlaceAttempts placeAttempts;

    @Autowired
    private ReviewCompositionContinuation continuation;

    @Autowired
    private ReviewJobAssignments assignments;

    @Autowired
    private AgentRuns agentRuns;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ReviewItemRepository reviewItems;

    @Autowired
    private ResultRepository results;

    @Autowired
    private ProblemRepository problems;

    @Autowired
    private FeedbackRepository feedback;

    @Autowired
    private FeedbackBasisRepository basis;

    @Autowired
    private FeedbackCopyRepository copies;

    @Autowired
    private FeedbackSendQueue sendQueue;

    @Autowired
    private ScmItemService itemSource;

    @Autowired
    private ItemRepository items;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private UserRepository users;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JsonMapper mapper;

    @Autowired
    private InstanceSettingsService settings;

    @Autowired
    private ScriptedGitHub github;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private CredentialBundleConverter credentials;

    private boolean silencedBefore;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private PracticeStagingStore stagingStore;

    @Autowired
    private AgentRunReaper reaper;

    @Autowired
    private ReviewJobCompletionService completion;

    @Autowired
    private ReviewCompositionBasisRepository compositionBases;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private SealedReviewHandoff mentorIntake;

    @Autowired
    private PersonDataCopyFence copyFence;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private AccountDirectory accounts;

    @Autowired
    private FeedbackProducerSelection producerSelection;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private MentorWorkspaceErasure workspaceErasure;

    @BeforeEach
    void deliverPublicCopies() {
        // A new instance starts silenced, and so does the test database; these tests assert what is posted.
        silencedBefore = settings.get().isSilentModeEngaged();
        silence(false);
    }

    @Test
    void shouldReopenACompactSealAndWithholdWhenItsStagedTextIsGone() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, DefinitionTestFixtures.definition(), true)) {
            var identity = review.identity();
            var request = request(review);
            var candidate = (ObjectNode) request.results().getFirst().candidate();
            var citation = (ObjectNode)
                    candidate.path("problems").path(0).path("citations").path(0);
            String head = "a".repeat(40);
            citation.put("sourceKind", TREE_SOURCE)
                    .put("sourcePath", TREE_HEAD)
                    .put("path", TREE_FILE)
                    .put("commit", head)
                    .put("startLine", 2)
                    .put("endLine", 2);
            admission.stage(identity, request);
            assertThat(compositionBases.findByWorkspaceIdAndJobId(review.workspaceId(), identity.jobId()))
                    .hasValueSatisfying(
                            basis -> assertThat(basis.getPayload().path("files").propertyNames())
                                    .contains(
                                            SandboxLayout.REPO_MOUNT_RELATIVE + TREE_FILE,
                                            SandboxLayout.REPO_MOUNT_RELATIVE + UNCITED_FILE));

            var directory =
                    files.renderingDirectory(jobs.findById(identity.jobId()).orElseThrow());
            review.inputs().close();
            FileUtils.deleteDirectory(directory.toFile());
            assertThat(admission.sealIfComplete(identity)).isTrue();
            var job = jobs.findById(identity.jobId()).orElseThrow();
            var basis = compositionBases
                    .findByWorkspaceIdAndJobId(review.workspaceId(), identity.jobId())
                    .orElseThrow();
            assertThat(basis.getBasisVersion()).isEqualTo(2);
            assertThat(basis.getCopies()).hasSize(1);

            var remaining = new TreeMap<>(continuation.retainedInputs(job));
            assertThat(remaining.keySet()).contains(RECORD, CHANGE_RECORD).noneMatch(path -> path.startsWith("repos/"));
            var manifest = mapper.readTree(Objects.requireNonNull(remaining.get(SandboxLayout.MANIFEST_PATH)));
            String stagedPath =
                    manifest.path("citableTexts").path(0).path("stagedPath").asString();
            assertThat(stagedPath).startsWith("context/staged/");
            assertThat(remaining.remove(stagedPath)).isNotNull();
            ((ObjectNode) basis.getPayload().path("files")).remove(stagedPath);
            basis.setBasisDigest(ReviewCompositionBasis.digest(remaining));
            transactions.executeWithoutResult(status -> compositionBases.save(basis));
            assertThatThrownBy(() -> continuation.retainedInputs(job))
                    .isInstanceOf(ReviewCompositionContinuation.InputsUnavailableException.class)
                    .hasMessage("The original citable text is unavailable");
        }
    }

    @AfterEach
    void restoreInstanceSettings() {
        silence(silencedBefore);
        ReviewHistoryStartRows.set(jdbc, null);
    }

    /**
     * A stage holds the copy fence in its transaction, then its admission policy reads custody through a lease. If an
     * erasure queued behind that transaction meanwhile, the read runs under the stage's own hold instead of waiting
     * behind the erasure for good: the stage completes, and the erasure goes next.
     */
    @Test
    void shouldCompleteAStageThatAnErasureQueuedBehind() throws Exception {
        String fence = "locktype='advisory' AND classid=2165 AND objid=1 AND objsubid=2"
                + " AND database=(SELECT oid FROM pg_database WHERE datname=current_database())";
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            UUID jobId = review.identity().jobId();
            var rowHeld = new CompletableFuture<Integer>();
            var releaseRow = new CountDownLatch(1);
            var executor = Executors.newVirtualThreadPerTaskExecutor();
            try {
                // The stage takes the fence, then waits for this job row: an erasure then queues behind its hold.
                var rowLock = executor.submit(() -> transactions.executeWithoutResult(status -> {
                    jdbc.queryForList("SELECT id FROM review_job WHERE id=? FOR UPDATE", jobId);
                    rowHeld.complete(
                            Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                    try {
                        assertThat(releaseRow.await(20, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(interrupted);
                    }
                }));
                int row = rowHeld.get(15, TimeUnit.SECONDS);
                var staging = executor.submit(() -> admission.stage(review.identity(), request(review)));
                int stage = await().atMost(8, TimeUnit.SECONDS)
                        .until(
                                () -> jdbc
                                        .queryForList(
                                                "SELECT pid FROM pg_locks WHERE " + fence
                                                        + " AND mode='ShareLock' AND granted AND ?=ANY(pg_blocking_pids(pid))",
                                                Integer.class,
                                                row)
                                        .stream()
                                        .findFirst()
                                        .orElse(-1),
                                pid -> pid > 0);
                // An erasure's exclusive wait, on this test's own session with no lock bound, as the erasure runner's.
                var erasureBackend = new CompletableFuture<Integer>();
                var erasure = executor.submit(() -> {
                    try (var connection =
                            Objects.requireNonNull(jdbc.getDataSource()).getConnection()) {
                        try (var statement = connection.createStatement()) {
                            try (var result = statement.executeQuery("SELECT pg_backend_pid()")) {
                                result.next();
                                erasureBackend.complete(result.getInt(1));
                            }
                            statement.execute("SET lock_timeout = 0");
                            statement.execute("SELECT pg_advisory_lock(2165,1)");
                            statement.execute("SELECT pg_advisory_unlock(2165,1)");
                            statement.execute("RESET lock_timeout");
                        } catch (SQLException | RuntimeException failed) {
                            // Never return a session in an unknown lock state to the pool.
                            connection.abort(Runnable::run);
                            throw failed;
                        }
                    }
                    return null;
                });
                int erasing = erasureBackend.get(15, TimeUnit.SECONDS);
                await().atMost(8, TimeUnit.SECONDS)
                        .until(() -> Objects.requireNonNull(jdbc.queryForObject(
                                        "SELECT count(*) FROM pg_locks WHERE " + fence
                                                + " AND mode='ExclusiveLock' AND NOT granted AND pid=?"
                                                + " AND ?=ANY(pg_blocking_pids(pid))",
                                        Integer.class,
                                        erasing,
                                        stage))
                                > 0);
                releaseRow.countDown();
                rowLock.get(15, TimeUnit.SECONDS);
                try {
                    assertThat(staging.get(15, TimeUnit.SECONDS))
                            .as("the stage completes; its custody read did not queue behind the erasure")
                            .isNotNull();
                    erasure.get(15, TimeUnit.SECONDS);
                } finally {
                    // Only this test's own erasure session, if it still waits or holds.
                    if (!erasure.isDone())
                        jdbc.queryForObject("SELECT pg_terminate_backend(?)", Boolean.class, erasing);
                }
            } finally {
                releaseRow.countDown();
                executor.shutdownNow();
            }

            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(member -> assertThat(member.getState()).isEqualTo(ReviewItemState.STAGED));
        }
    }

    @Test
    void shouldKeepStagingPrivateAndSealAfterAnInterruptedAttemptWithoutItsFolder() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var request = request(review);
            var receipt = admission.stage(review.identity(), request);
            assertThat(admission.stage(review.identity(), request)).isEqualTo(receipt);
            assertThat(resultIds(review)).isEmpty();
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(member -> {
                        assertThat(member.getState()).isEqualTo(ReviewItemState.STAGED);
                        assertThat(member.getResultId()).isNull();
                    });
            assertThatThrownBy(() -> admission.stage(review.identity(), request(review, "A changed candidate")))
                    .isInstanceOf(AdmissionConflictException.class);
            var before = jobs.findById(review.identity().jobId()).orElseThrow();
            var directory = files.renderingDirectory(before);
            review.inputs().close();
            FileUtils.deleteDirectory(directory.toFile());
            RuntimeJobTestData.reclaim(jdbc, before);
            var identity = new ResultAdmissionService.AdmissionIdentity(
                    before.getId(), review.workspaceId(), 1, before.getRunId());
            assertThatThrownBy(() -> admission.stage(review.identity(), request))
                    .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
            assertThat(admission.sealIfComplete(identity)).isTrue();
            assertThat(admission.sealIfComplete(identity)).isFalse();
            var sealed = jobs.findById(before.getId()).orElseThrow();
            assertThat(resultIds(review)).hasSize(1);
            assertThat(sealed.getAdmissionAttempt()).isEqualTo(1);
            assertThat(continuation.retainedInputs(sealed)).anySatisfy((path, bytes) -> {
                assertThat(path).startsWith("context/staged/");
                assertThat(new String(bytes, StandardCharsets.UTF_8)).contains(QUOTE);
            });
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldBuildTheFolderThatASealReadsAfterItsTransactionRollsBack(boolean interrupted) throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            Path folder = reads.verificationDirectory(job).source();
            // This server lost the attempt's folder, and the seal keeps the composition inputs from that folder.
            review.inputs().close();
            try (var paths = Files.walk(folder)) {
                paths.filter(Files::isDirectory)
                        .forEach(directory -> directory.toFile().setWritable(true));
            }
            FileUtils.deleteDirectory(folder.toFile());
            jdbc.update(
                    "DELETE FROM review_composition_basis WHERE workspace_id=? AND job_id=?",
                    review.workspaceId(),
                    job.getId());

            if (interrupted) admission.finishInterrupted(review.identity(), ReviewStopReason.EXECUTION_INCOMPLETE);
            else assertThat(admission.sealIfComplete(review.identity())).isTrue();

            assertThat(folder).as("built again after the seal rolled back").isDirectory();
            var sealed = jobs.findById(job.getId()).orElseThrow();
            assertThat(sealed.getAdmissionAttempt()).isZero();
            assertThat(continuation.retainedInputs(sealed)).containsKey(RECORD);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepProvenInapplicabilityWhenSealingRetainedWork(boolean interrupted) {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var scenario = review.pending().scenario();
            var sibling = versions.create(new PracticeVersionService.NewPractice(
                    scenario.workspace().getId(),
                    "absent-sibling",
                    scenario.item().getKind(),
                    DefinitionTestFixtures.definition(),
                    null,
                    1,
                    review.developerId()));
            admissions.assigned(review.pending(), sibling);
            admission.stage(review.identity(), request(review));
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            ((ObjectNode) Objects.requireNonNull(job.getCapture()))
                    .withObject("readiness")
                    .withObject("applicability")
                    .set(
                            sibling.getSlug(),
                            mapper.valueToTree(new AppliesWhenCheck(
                                    true,
                                    "The occasion does not apply",
                                    List.of(new AppliesWhenCheck.Clause(
                                            "An applicable occasion",
                                            new SourceKind("scm.pull-request.core"),
                                            AppliesWhenCheck.Result.NOT_FOUND)))));
            jobs.saveAndFlush(job);

            assertThat(assignments.readyToSeal(job, assignments.load(job))).isTrue();
            if (interrupted) admission.finishInterrupted(review.identity(), ReviewStopReason.EXECUTION_INCOMPLETE);
            else assertThat(admission.sealIfComplete(review.identity())).isTrue();

            var member = reviewItems
                    .findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            sibling.getId(),
                            review.item().itemId())
                    .orElseThrow();
            assertThat(member.getState()).isEqualTo(ReviewItemState.JUDGED);
            assertThat(member.getReason()).isNull();
            assertThat(results.findById(Objects.requireNonNull(member.getResultId()))
                            .orElseThrow()
                            .getOutcome())
                    .isEqualTo(ResultOutcome.DOES_NOT_APPLY);
            assertThat(resultIds(review)).hasSize(2);
        }
    }

    @Test
    void shouldWithholdAPracticeThatFailedWhileItsAttemptRunsAndJudgeItsSibling() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var scenario = review.pending().scenario();
            var sibling = versions.create(new PracticeVersionService.NewPractice(
                    scenario.workspace().getId(),
                    "judged-sibling",
                    scenario.item().getKind(),
                    DefinitionTestFixtures.definition(),
                    null,
                    1,
                    review.developerId()));
            admissions.assigned(review.pending(), sibling);
            var identity = review.identity();
            assertThat(jobs.findById(identity.jobId()).orElseThrow().getStatus())
                    .isEqualTo(ReviewJobStatus.RUNNING);
            var sent = request(review).results().getFirst();

            // The runner stages each practice as it ends, while its attempt still runs: here a script that failed
            // to load, then a sibling with a result.
            admission.stage(
                    identity,
                    new AdmissionRequestDTO(
                            3,
                            review.reviewId(),
                            identity.jobId(),
                            identity.attempt(),
                            List.of(),
                            List.of(new RuntimeNonResultDTO(review.practiceSlug(), ReviewStopReason.EXECUTION_FAILED)),
                            null));
            admission.stage(
                    identity,
                    new AdmissionRequestDTO(
                            3,
                            review.reviewId(),
                            identity.jobId(),
                            identity.attempt(),
                            List.of(new SubmittedResultDTO(
                                    sibling.getSlug(),
                                    sent.itemId(),
                                    sent.itemVersion(),
                                    sent.candidate(),
                                    sent.readReceipts())),
                            List.of(),
                            null));
            var sealed = compositionAdmissions.admit(
                    identity,
                    new SealResultsRequestDTO(3, review.reviewId(), identity.jobId(), identity.attempt()),
                    () -> {});

            assertThat(sealed.admitted())
                    .singleElement()
                    .satisfies(value -> assertThat(value.practiceSlug()).isEqualTo(sibling.getSlug()));
            assertThat(jdbc.queryForObject(
                            "SELECT state || '/' || reason FROM review_item WHERE workspace_id=? AND review_id=? AND"
                                    + " practice_id=?",
                            String.class,
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId()))
                    .isEqualTo("WITHHELD/EXECUTION_FAILED");
            assertThat(resultIds(review)).hasSize(1);
        }
    }

    @Test
    void shouldSealTheValidPracticeWhenItsSiblingEvidenceExpired() {
        double recordedBefore = recorded();
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var scenario = review.pending().scenario();
            var sibling = versions.create(new PracticeVersionService.NewPractice(
                    scenario.workspace().getId(),
                    "retained-sibling",
                    scenario.item().getKind(),
                    DefinitionTestFixtures.definition(),
                    null,
                    1,
                    review.developerId()));
            admissions.assigned(review.pending(), sibling);
            var original = request(review);
            var sent = original.results().getFirst();
            admission.stage(review.identity(), original);
            var firstBasis = compositionBases
                    .findByWorkspaceIdAndJobId(
                            review.workspaceId(), review.identity().jobId())
                    .orElseThrow();
            assertThat(firstBasis.getAdmissionDigest()).isNull();
            assertThatThrownBy(() -> continuation.retainedInputs(
                            jobs.findById(review.identity().jobId()).orElseThrow()))
                    .isInstanceOf(ReviewCompositionContinuation.InputsUnavailableException.class);
            admission.stage(
                    review.identity(),
                    new AdmissionRequestDTO(
                            3,
                            review.reviewId(),
                            review.identity().jobId(),
                            0,
                            List.of(new SubmittedResultDTO(
                                    sibling.getSlug(),
                                    sent.itemId(),
                                    sent.itemVersion(),
                                    sent.candidate(),
                                    sent.readReceipts())),
                            List.of(),
                            null));
            assertThat(compositionBases
                            .findByWorkspaceIdAndJobId(
                                    review.workspaceId(), review.identity().jobId())
                            .orElseThrow()
                            .getBasisDigest())
                    .isEqualTo(firstBasis.getBasisDigest());
            jdbc.update(
                    "UPDATE review_item SET staged_payload=jsonb_set(staged_payload,'{evidence,expiresAt}',to_jsonb(CAST(? AS text)))"
                            + " WHERE workspace_id=? AND review_id=? AND practice_id=?",
                    Instant.now().minusSeconds(1).toString(),
                    review.workspaceId(),
                    review.reviewId(),
                    review.practiceId());
            var sealed = compositionAdmissions.admit(
                    review.identity(),
                    new SealResultsRequestDTO(
                            3, review.reviewId(), review.identity().jobId(), 0),
                    () -> {});
            assertThat(sealed.admitted())
                    .singleElement()
                    .satisfies(value -> assertThat(value.practiceSlug()).isEqualTo(sibling.getSlug()));
            assertThat(sealed.withheld())
                    .singleElement()
                    .satisfies(value -> assertThat(value.reason()).isEqualTo("COPY_AUTHORITY_UNAVAILABLE"));
            assertThat(resultIds(review)).hasSize(1);
            assertThat(recorded())
                    .as("the sealed result counts once its review commits")
                    .isEqualTo(recordedBefore + 1);
        }
    }

    @Test
    void shouldHandTheWorkPlaceOneScopedCopyInTheSealsTransaction() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            var seal = new SealResultsRequestDTO(
                    3, review.reviewId(), review.identity().jobId(), 0);
            Instant before = Instant.now();
            double writtenBefore = handoffs("written", "none");
            compositionAdmissions.admit(review.identity(), seal, () -> {});
            assertThat(handoffs("written", "none")).isEqualTo(writtenBefore + 1);

            var row = jdbc.queryForMap(
                    "SELECT id, job_id, item_id, payload::text AS payload, payload_digest"
                            + " FROM work_place_handoff WHERE workspace_id=? AND review_id=?",
                    review.workspaceId(),
                    review.reviewId());
            var expiresAt = jdbc.queryForObject(
                    "SELECT expires_at FROM work_place_handoff WHERE workspace_id=? AND review_id=?",
                    OffsetDateTime.class,
                    review.workspaceId(),
                    review.reviewId());
            assertThat(row.get("job_id")).isEqualTo(review.identity().jobId());
            assertThat(row.get("item_id")).isEqualTo(review.item().itemId());
            assertThat(Objects.requireNonNull(expiresAt).toInstant())
                    .isBefore(Instant.now().plus(OnWorkCopyDeadline.AFTER_SEAL).plusSeconds(1))
                    .isAfter(before.plus(OnWorkCopyDeadline.AFTER_SEAL).minusSeconds(1));
            var payload = mapper.readTree((String) row.get("payload"));
            assertThat(payload.path("results"))
                    .isNotEmpty()
                    .allSatisfy(
                            result -> assertThat(result.path("publicEligible").asBoolean())
                                    .isTrue());
            assertThat(WorkPlaceScope.read(payload, (String) Objects.requireNonNull(row.get("payload_digest")))
                            .results())
                    .as("the copy matches its digest after PostgreSQL reorders its keys")
                    .isNotEmpty()
                    .allSatisfy(
                            result -> assertThat(result.path("publicEligible").asBoolean())
                                    .isTrue());
            assertThat(payload.path("files").propertyNames())
                    .contains("INDEX.json")
                    .noneMatch(path -> path.equals("INDEX.md")
                            || path.startsWith("inputs/history/")
                            || path.startsWith("composition/"));
            assertThat(payload.path("files").propertyNames())
                    .as("the text that the public result cites is in the copy")
                    .anyMatch(path -> path.startsWith("context/staged/"));

            // A repeated seal answers as the first one did and hands nothing again.
            compositionAdmissions.admit(review.identity(), seal, () -> {});
            assertThat(jdbc.queryForList(
                            "SELECT id, payload_digest FROM work_place_handoff WHERE workspace_id=? AND review_id=?",
                            review.workspaceId(),
                            review.reviewId()))
                    .singleElement()
                    .satisfies(again -> {
                        assertThat(again.get("id")).isEqualTo(row.get("id"));
                        assertThat(again.get("payload_digest")).isEqualTo(row.get("payload_digest"));
                    });
        }
    }

    /**
     * The mentor's work call reads the sealed review's work place: the composer's session over the live handoff and the
     * work's public history. The check refuses an answer that the session does not admit, and an answer to a session
     * whose handoff changed (RV3 V20).
     */
    @Test
    void shouldGiveTheMentorTheSealedWorkPlaceAndRefuseAnAnswerItDoesNotAdmit() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var sealed = composerHandoff(review);

            var prompt = opened(sealed);

            assertThat(prompt.toolName()).isEqualTo("check_package");
            assertThat(prompt.input()).isNotBlank();
            assertThat(prompt.handoffDigest())
                    .isEqualTo(jdbc.queryForObject(
                            "SELECT payload_digest FROM work_place_handoff WHERE workspace_id=? AND review_id=?",
                            String.class,
                            review.workspaceId(),
                            review.reviewId()));
            assertThat(workPlaces.call(PlaceKind.WORK_PLACE, sealed, prompt, "check_package", "{}"))
                    .isInstanceOfSatisfying(
                            WorkPlaceCompositions.Check.Refused.class,
                            refused -> assertThat(refused.reason())
                                    .isEqualTo(WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID));
            // Follow-up 15: an answer that is not JSON, such as blank tool arguments, is refused, not thrown.
            for (var arguments : List.of("{\"summary\": ", "", "  "))
                assertThat(workPlaces.call(PlaceKind.WORK_PLACE, sealed, prompt, "check_package", arguments))
                        .as("%s", arguments)
                        .isEqualTo(new WorkPlaceCompositions.Check.Refused(
                                WorkPlaceCompositions.CheckRefusal.NOT_JSON, List.of("The answer is not JSON")));
            var changed = new WorkPlaceCompositions.Prompt(
                    prompt.system(),
                    prompt.input(),
                    prompt.toolName(),
                    prompt.toolDescription(),
                    prompt.toolParameters(),
                    "0".repeat(64),
                    prompt.publicHistory(),
                    prompt.publicationContext(),
                    prompt.historyPeople(),
                    prompt.answerCutoff());
            assertThat(workPlaces.call(PlaceKind.WORK_PLACE, sealed, changed, "check_package", "{}"))
                    .isEqualTo(new WorkPlaceCompositions.Check.Refused(
                            WorkPlaceCompositions.CheckRefusal.PLACE_GONE, List.of("The review's work place is gone")));
        }
    }

    /**
     * A raised answer that preparation or publication refuses names the step that refused it: the text policy, or a
     * public history that changed since the prompt read it.
     */
    @Test
    void shouldNameTheStepThatRefusedARaisedAnswerOnTheWorkPlace() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var sealed = composerHandoff(review);
            var prompt = opened(sealed);
            var resultIds = mapper.readTree(prompt.toolParameters())
                    .path("properties")
                    .path("decisions")
                    .path("items")
                    .path("properties")
                    .path("resultId")
                    .path("enum");

            // The draft check applies preparation's text rules with only the handoff's quotes, so it refuses first.
            assertThat(workPlaces.call(
                            PlaceKind.WORK_PLACE, sealed, prompt, "check_package", raise(resultIds, "Ask <@U0123>.")))
                    .isEqualTo(new WorkPlaceCompositions.Check.Refused(
                            WorkPlaceCompositions.CheckRefusal.DRAFT_INVALID, List.of("MENTION in summary")));
            var stale = new WorkPlaceCompositions.Prompt(
                    prompt.system(),
                    prompt.input(),
                    prompt.toolName(),
                    prompt.toolDescription(),
                    prompt.toolParameters(),
                    prompt.handoffDigest(),
                    prompt.publicHistory(),
                    "stale",
                    prompt.historyPeople(),
                    prompt.answerCutoff());
            assertThat(workPlaces.call(PlaceKind.WORK_PLACE, sealed, stale, "check_package", raise(resultIds, SUMMARY)))
                    .isEqualTo(new WorkPlaceCompositions.Check.Refused(
                            WorkPlaceCompositions.CheckRefusal.PUBLIC_HISTORY_CHANGED,
                            List.of("PUBLIC_HISTORY_CHANGED")));
        }
    }

    /** An answer that raises the first result in a summary with this body and leaves every other result below the bar. */
    private String raise(JsonNode resultIds, String body) {
        var decisions = mapper.createArrayNode();
        for (int index = 0; index < resultIds.size(); index++)
            decisions
                    .addObject()
                    .put("resultId", resultIds.get(index).asString())
                    .put("disposition", index == 0 ? "RAISE" : "BELOW_BAR");
        var answer = mapper.createObjectNode();
        answer.set("decisions", decisions);
        var summary = answer.putObject("summary");
        summary.putArray("basedOn").add(resultIds.get(0).asString());
        summary.put("body", body);
        answer.putArray("inline");
        return answer.toString();
    }

    /**
     * The work place's public history is read only while the sealed job's copy authority stands, as the legacy
     * composer's late reads are, so the copies that reach the mentor's model are indexed for an erasure that follows.
     * An erased authority, or an expired handoff, gives no session.
     */
    @Test
    void shouldGiveTheMentorNoWorkPlaceWhenTheJobsCopyAuthorityOrTheHandoffIsGone() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var sealed = composerHandoff(review);
            jdbc.update(
                    "UPDATE person_evidence_copy SET state='ERASED',payload='{}'::jsonb WHERE workspace_id=? AND job_id=?",
                    review.workspaceId(),
                    review.identity().jobId());

            assertThat(workPlaces.prompt(sealed)).isEmpty();
        }
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var sealed = composerHandoff(review);
            jdbc.update(
                    "UPDATE work_place_handoff SET expires_at = now() - interval '1 second'"
                            + " WHERE workspace_id=? AND review_id=?",
                    review.workspaceId(),
                    review.reviewId());

            assertThat(workPlaces.prompt(sealed)).isEmpty();
        }
    }

    /**
     * P2-2: a quiet answer on the real work place withholds every result it must decide. The check then returns only
     * drafts that the composer withheld, which the mentor's runner records as NOTHING_TO_SAY, not as SUBMITTED.
     */
    @Test
    void shouldReturnOnlyWithheldDraftsForAQuietAnswerOnTheWorkPlace() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var sealed = composerHandoff(review);
            var prompt = opened(sealed);
            var resultIds = mapper.readTree(prompt.toolParameters())
                    .path("properties")
                    .path("decisions")
                    .path("items")
                    .path("properties")
                    .path("resultId")
                    .path("enum");
            assertThat(resultIds.size()).isPositive();
            var decisions = mapper.createArrayNode();
            for (var id : resultIds)
                decisions.addObject().put("resultId", id.asString()).put("disposition", "BELOW_BAR");
            var quiet = mapper.createObjectNode();
            quiet.set("decisions", decisions);
            quiet.putNull("summary");
            quiet.putArray("inline");
            assertThat(prompt.historyPeople())
                    .as("no earlier feedback on the work")
                    .isEmpty();

            assertThat(workPlaces.call(PlaceKind.WORK_PLACE, sealed, prompt, "check_package", quiet.toString()))
                    .isInstanceOfSatisfying(
                            WorkPlaceCompositions.Check.Checked.class,
                            checked -> assertThat(checked.drafts()).isNotEmpty().allSatisfy(draft -> {
                                assertThat(draft.state()).isEqualTo(FeedbackState.WITHHELD);
                                assertThat(draft.stopReason()).isEqualTo(FeedbackStopReason.COMPOSER_WITHHELD);
                                assertThat(draft.copiedPeople()).isEqualTo(prompt.historyPeople());
                            }));
        }
    }

    @Test
    void shouldPlaceALineNoteFromTheHandoffAfterTheJobRemovedItsCompositionInputs() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, DefinitionTestFixtures.definition(), true)) {
            var staged = request(review);
            var citation = (ObjectNode) staged.results()
                    .getFirst()
                    .candidate()
                    .path("problems")
                    .path(0)
                    .path("citations")
                    .path(0);
            citation.put("sourceKind", TREE_SOURCE)
                    .put("sourcePath", TREE_HEAD)
                    .put("path", TREE_FILE)
                    .put("commit", "a".repeat(40))
                    .put("startLine", 2)
                    .put("endLine", 2);
            var sealed = composerHandoff(review, staged);
            // The job removes its composition inputs when its attempt ends, before the mentor checks an answer.
            jdbc.update(
                    "DELETE FROM review_composition_basis WHERE workspace_id=? AND job_id=?",
                    review.workspaceId(),
                    review.identity().jobId());
            var prompt = opened(sealed);
            var parameters = mapper.readTree(prompt.toolParameters()).path("properties");
            var resultIds = parameters
                    .path("decisions")
                    .path("items")
                    .path("properties")
                    .path("resultId")
                    .path("enum");
            var problemIds = parameters
                    .path("inline")
                    .path("items")
                    .path("properties")
                    .path("anchor")
                    .path("properties")
                    .path("problemId")
                    .path("enum");
            assertThat(resultIds.size()).isOne();
            assertThat(problemIds.size()).isOne();
            String problemId = problemIds.get(0).asString();
            var answer = mapper.createObjectNode();
            answer.putArray("decisions")
                    .addObject()
                    .put("resultId", resultIds.get(0).asString())
                    .put("disposition", "RAISE");
            answer.putNull("summary");
            var note = answer.putArray("inline").addObject();
            note.putArray("basedOn").add(problemId);
            note.put("body", "Rethrow the failure with its cause, so that an operator can trace a failed export.");
            note.putObject("anchor").put("problemId", problemId).put("citationIndex", 0);

            assertThat(workPlaces.call(PlaceKind.WORK_PLACE, sealed, prompt, "check_package", answer.toString()))
                    .isInstanceOfSatisfying(
                            WorkPlaceCompositions.Check.Checked.class,
                            checked -> assertThat(checked.drafts())
                                    .filteredOn(draft -> draft.destination() == FeedbackDestination.ON_WORK)
                                    .singleElement()
                                    .satisfies(draft -> {
                                        assertThat(draft.state()).isEqualTo(FeedbackState.READY);
                                        assertThat(draft.copies())
                                                .singleElement()
                                                .satisfies(copy -> {
                                                    assertThat(copy.kind()).isEqualTo(FeedbackCopyKind.LINE_NOTE);
                                                    assertThat(copy.path()).isEqualTo(TREE_FILE);
                                                    assertThat(copy.startLine()).isEqualTo(2);
                                                    assertThat(copy.endLine()).isEqualTo(2);
                                                    assertThat(copy.side()).isEqualTo(CitationSide.NEW);
                                                });
                                    }));
        }
    }

    /**
     * The composer of a work place reads only scoped projections bound to the workspace, the public audience, the place
     * kind and the place (ADR 0121 decisions 4 to 6). Each case sets up row-level fixtures beside a real sealed handoff.
     */
    @Nested
    class IsolationTest {
        private static final String PRIVATE_WORDS = "Only the developer reads this sentence.";

        @Test
        void shouldNotSeeAPrivateRowInAMixedTable() {
            try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
                // An earlier review of the same work left private feedback and an unposted copy for the same developer.
                UUID earlier = UUID.randomUUID();
                jdbc.update(
                        "INSERT INTO review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,created_at,"
                                + "version_kind,audience) VALUES(?,?,?,'ITEM',?,'REQUEST','RUNNING',now(),now(),"
                                + "'ITEM_REVISION','PERSONAL')",
                        earlier,
                        review.workspaceId(),
                        review.item().itemId(),
                        review.itemVersion());
                var now = Instant.now();
                var hidden = new ArrayList<UUID>();
                for (var destination : List.of(
                        FeedbackDestination.PRACTICE_PAGE,
                        FeedbackDestination.CONVERSATION,
                        FeedbackDestination.ON_WORK))
                    hidden.add(feedback.saveAndFlush(Feedback.builder()
                                    .id(UUID.randomUUID())
                                    .workspaceId(review.workspaceId())
                                    .reviewId(earlier)
                                    .itemId(review.item().itemId())
                                    .developerId(review.developerId())
                                    .destination(destination)
                                    .state(
                                            destination == FeedbackDestination.ON_WORK
                                                    ? FeedbackState.READY
                                                    : FeedbackState.DELIVERED)
                                    .body(PRIVATE_WORDS)
                                    .createdAt(now)
                                    .deliveredAt(destination == FeedbackDestination.ON_WORK ? null : now)
                                    .build())
                            .getId());
                var sealed = composerHandoff(review);

                var prompt = opened(sealed);

                for (var read : List.of(prompt.system(), prompt.input(), prompt.publicHistory()))
                    assertThat(read).doesNotContain(PRIVATE_WORDS);
                for (var id : hidden) assertThat(prompt.publicHistory()).doesNotContain(id.toString());
            }
        }

        @Test
        void shouldResolveAForeignIdToNothing() {
            try (var first = claimedReview(FeedbackMode.AUTOMATIC);
                    var second = claimedReview(FeedbackMode.AUTOMATIC)) {
                var own = composerHandoff(first);
                var foreign = composerHandoff(second);
                var prompt = opened(own);
                assertThat(own.workspaceId()).isNotEqualTo(foreign.workspaceId());

                // Each mix of a valid ID of the other work place, or of its workspace, with this one's.
                var mixed = List.of(
                        new SealedReviewRef(
                                own.workspaceId(), foreign.reviewId(), foreign.jobId(), foreign.admissionDigest()),
                        new SealedReviewRef(foreign.workspaceId(), own.reviewId(), own.jobId(), own.admissionDigest()),
                        new SealedReviewRef(
                                own.workspaceId(), own.reviewId(), foreign.jobId(), foreign.admissionDigest()),
                        new SealedReviewRef(own.workspaceId(), own.reviewId(), own.jobId(), foreign.admissionDigest()));
                for (var ref : mixed) {
                    assertThat(workPlaces.prompt(ref)).as("%s", ref).isEmpty();
                    assertThat(workPlaces.call(PlaceKind.WORK_PLACE, ref, prompt, "check_package", "{}"))
                            .as("%s", ref)
                            .isEqualTo(new WorkPlaceCompositions.Check.Refused(
                                    WorkPlaceCompositions.CheckRefusal.PLACE_GONE,
                                    List.of("The review's work place is gone")));
                }
            }
        }

        @Test
        void shouldRefuseAToolThatThePlaceKindOrThePromptDoesNotBind() {
            try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
                var sealed = composerHandoff(review);
                var prompt = opened(sealed);

                assertThat(workPlaces.call(PlaceKind.CHANNEL_THREAD, sealed, prompt, "check_package", "{}"))
                        .isEqualTo(new WorkPlaceCompositions.Check.Refused(
                                WorkPlaceCompositions.CheckRefusal.TOOL_NOT_BOUND,
                                List.of("There is no tool named check_package; this turn has no tools.")));
                assertThat(workPlaces.call(PlaceKind.WORK_PLACE, sealed, prompt, "publish_package", "{}"))
                        .isEqualTo(new WorkPlaceCompositions.Check.Refused(
                                WorkPlaceCompositions.CheckRefusal.TOOL_NOT_BOUND,
                                List.of("There is no tool named publish_package; the tools of this turn are"
                                        + " check_package.")));
            }
        }
    }

    /**
     * C11: on the mentor's work place, an answer leaves its point out from the session's database-time cutoff on, as
     * on the legacy plan. A Disagree given after a session's cutoff changes nothing in that session: its check still
     * takes a draft on the point. The next session, whose cutoff follows the answer, leaves the point out, and with
     * every point answered the review is quiet: one withheld draft of a quiet answer, no answer's reason, no model call.
     */
    @Test
    void shouldLeaveAnAnsweredPointOutOfTheMentorsWorkPlaceFromItsCutoffOn() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var sealed = composerHandoff(review);
            var admitted = jdbc.queryForMap("""
                    SELECT r.id AS result, p.id AS problem FROM result r
                      JOIN problem p ON p.result_id = r.id AND p.workspace_id = r.workspace_id
                     WHERE r.workspace_id = ? AND r.review_id = ? AND r.outcome = 'NOT_MET'
                    """, review.workspaceId(), review.reviewId());
            UUID result = (UUID) Objects.requireNonNull(admitted.get("result"));
            UUID problem = (UUID) Objects.requireNonNull(admitted.get("problem"));
            UUID prior = earlierFeedback(review, result, problem);

            var before = opened(sealed);
            assertThat(before.input()).contains(problem.toString());
            var response = context.getBean(FeedbackResponseService.class)
                    .respond(
                            review.workspaceId(), prior, review.developerId(), FeedbackResolution.DISAGREE, null, null);
            assertThat(response.createdAt()).isAfter(before.answerCutoff());
            var arguments = mapper.readTree("""
                {"decisions":[{"resultId":"%1$s","disposition":"RAISE"}],
                 "summary":{"basedOn":["%2$s"],"body":"%3$s"}}
                """.formatted(result, problem, SUMMARY));
            assertThat(workPlaces.call(PlaceKind.WORK_PLACE, sealed, before, before.toolName(), arguments.toString()))
                    .as("an answer after the session's cutoff")
                    .isInstanceOf(WorkPlaceCompositions.Check.Checked.class);

            assertThat(workPlaces.prompt(sealed))
                    .as("the session after the answer")
                    .get()
                    .isInstanceOfSatisfying(
                            WorkPlaceCompositions.Session.Quiet.class,
                            quiet -> assertThat(quiet.drafts()).singleElement().satisfies(draft -> {
                                assertThat(draft.destination()).isEqualTo(FeedbackDestination.ON_WORK);
                                assertThat(draft.state()).isEqualTo(FeedbackState.WITHHELD);
                                assertThat(draft.stopReason()).isEqualTo(FeedbackStopReason.COMPOSER_WITHHELD);
                                assertThat(draft.copies()).isEmpty();
                                assertThat(draft.basis())
                                        .extracting(edge -> edge.resultId())
                                        .containsExactly(result);
                            }));
        }
    }

    /** The open session of the review's work place; a quiet one fails the test. */
    private WorkPlaceCompositions.Prompt opened(SealedReviewRef sealed) {
        return switch (workPlaces.prompt(sealed).orElseThrow()) {
            case WorkPlaceCompositions.Session.Open(WorkPlaceCompositions.Prompt prompt) -> prompt;
            case WorkPlaceCompositions.Session.Quiet quiet ->
                throw new AssertionError("The work place is quiet: " + quiet.drafts());
        };
    }

    /** Seals the review for the mentor, which hands its work place to the composer. */
    private SealedReviewRef composerHandoff(ClaimedReview review) {
        return composerHandoff(review, request(review));
    }

    private SealedReviewRef composerHandoff(ClaimedReview review, AdmissionRequestDTO staged) {
        unpinnedAndStaged(review, staged);
        seal(review);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM work_place_handoff WHERE workspace_id=? AND review_id=?",
                        Integer.class,
                        review.workspaceId(),
                        review.reviewId()))
                .isOne();
        String digest = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT admission_digest FROM review_job WHERE id=?",
                String.class,
                review.identity().jobId()));
        return new SealedReviewRef(
                review.workspaceId(), review.reviewId(), review.identity().jobId(), digest);
    }

    @Test
    void shouldCommitTheSealAndCountAFailureWhenTheHandoffCannotDecodeItsInputs() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            compositionAdmissions.admit(
                    review.identity(),
                    new SealResultsRequestDTO(
                            3, review.reviewId(), review.identity().jobId(), 0),
                    () -> {});
            jdbc.update(
                    "DELETE FROM work_place_handoff WHERE workspace_id=? AND review_id=?",
                    review.workspaceId(),
                    review.reviewId());
            assertThat(jdbc.update(
                            "UPDATE review_composition_basis SET payload=jsonb_set(payload, '{files,INDEX.json}',"
                                    + " '\"not base64!\"') WHERE workspace_id=? AND job_id=?",
                            review.workspaceId(),
                            review.identity().jobId()))
                    .isOne();
            double failedBefore = handoffs("failed", "unreadable");

            // The seal's listener runs in the caller's transaction: it commits, with no handoff.
            transactions.executeWithoutResult(status -> {
                events.publishEvent(new ReviewSealed(
                        review.reviewId(),
                        review.workspaceId(),
                        review.identity().jobId()));
                assertThat(status.isRollbackOnly()).isFalse();
            });

            assertThat(handoffRows(review)).isZero();
            assertThat(handoffs("failed", "unreadable")).isEqualTo(failedBefore + 1);
        }
    }

    @Test
    void shouldCommitBothOfTwoRacingSealsAndWriteOneHandoff() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            compositionAdmissions.admit(
                    review.identity(),
                    new SealResultsRequestDTO(
                            3, review.reviewId(), review.identity().jobId(), 0),
                    () -> {});
            jdbc.update(
                    "DELETE FROM work_place_handoff WHERE workspace_id=? AND review_id=?",
                    review.workspaceId(),
                    review.reviewId());
            double writtenBefore = handoffs("written", "none");
            double alreadyBefore = handoffs("skipped", "already_written");
            var sealed = new ReviewSealed(
                    review.reviewId(), review.workspaceId(), review.identity().jobId());
            var firstWrote = new CountDownLatch(1);
            try (var executor = Executors.newFixedThreadPool(2)) {
                var first = CompletableFuture.runAsync(
                        () -> transactions.executeWithoutResult(status -> {
                            events.publishEvent(sealed);
                            firstWrote.countDown();
                            // Holds the review key uncommitted until the second seal waits for it. The condition
                            // runs on this thread, because only this thread's connection is in the transaction.
                            await().atMost(Duration.ofSeconds(30))
                                    .pollInSameThread()
                                    .until(this::anotherSealWaitsForThisOne);
                        }),
                        executor);
                assertThat(firstWrote.await(30, TimeUnit.SECONDS)).isTrue();
                var second = CompletableFuture.runAsync(
                        () -> transactions.executeWithoutResult(status -> events.publishEvent(sealed)), executor);
                CompletableFuture.allOf(first, second).get(60, TimeUnit.SECONDS);
            }

            assertThat(handoffRows(review)).isOne();
            assertThat(handoffs("written", "none")).isEqualTo(writtenBefore + 1);
            assertThat(handoffs("skipped", "already_written")).isEqualTo(alreadyBefore + 1);
        }
    }

    private double handoffs(String outcome, String reason) {
        return count(AgentMetrics.AGENT_JOB_WORK_PLACE_HANDOFF, "outcome", outcome, "reason", reason);
    }

    private int handoffRows(ClaimedReview review) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM work_place_handoff WHERE workspace_id=? AND review_id=?",
                Integer.class,
                review.workspaceId(),
                review.reviewId()));
    }

    /** Whether another transaction waits for the caller's own, which holds the review key uncommitted. */
    private boolean anotherSealWaitsForThisOne() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM pg_locks WHERE locktype = 'transactionid' AND NOT granted"
                        + " AND transactionid = pg_current_xact_id()::xid)",
                Boolean.class));
    }

    @Test
    void shouldKeepAPrivateSiblingPracticeOutOfTheWorkPlaceCopy() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var scenario = review.pending().scenario();
            var sibling = versions.create(new PracticeVersionService.NewPractice(
                    scenario.workspace().getId(),
                    "private-sibling",
                    scenario.item().getKind(),
                    DefinitionTestFixtures.definition(),
                    null,
                    1,
                    review.developerId()));
            admissions.assigned(review.pending(), sibling);
            // Off: its result stays recorded and may support no feedback on the work.
            jdbc.update(
                    "UPDATE practice SET feedback_mode='OFF' WHERE workspace_id=? AND id=?",
                    review.workspaceId(),
                    sibling.getId());
            var original = request(review);
            admission.stage(review.identity(), original);
            var sent = original.results().getFirst();
            admission.stage(
                    review.identity(),
                    new AdmissionRequestDTO(
                            3,
                            review.reviewId(),
                            review.identity().jobId(),
                            0,
                            List.of(new SubmittedResultDTO(
                                    sibling.getSlug(),
                                    sent.itemId(),
                                    sent.itemVersion(),
                                    sent.candidate(),
                                    sent.readReceipts())),
                            List.of(),
                            null));
            compositionAdmissions.admit(
                    review.identity(),
                    new SealResultsRequestDTO(
                            3, review.reviewId(), review.identity().jobId(), 0),
                    () -> {});

            var payload = mapper.readTree(jdbc.queryForObject(
                    "SELECT payload::text FROM work_place_handoff WHERE workspace_id=? AND review_id=?",
                    String.class,
                    review.workspaceId(),
                    review.reviewId()));
            assertThat(payload.path("results"))
                    .extracting(result -> result.path("practiceSlug").asString())
                    .containsExactly(review.practiceSlug());
            assertThat(payload.path("notReached").toString()).contains(sibling.getSlug());
            assertThat(payload.path("files").propertyNames())
                    .noneMatch(path -> path.endsWith("/" + sibling.getSlug() + ".md"));
            var catalog = mapper.readTree(Base64.getDecoder()
                    .decode(payload.path("files")
                            .path("inputs/practices/index.json")
                            .asString()));
            assertThat(catalog)
                    .extracting(practice -> practice.path("slug").asString())
                    .containsExactly(review.practiceSlug());
        }
    }

    @Test
    void shouldWriteOneReviewSealedEventForAnAuthorWhoMayHaveAMentor() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            mayHaveMentor(review);
            var digest = "a".repeat(64);

            var admitted = admitSealed(review, digest);
            assertThat(admitted).isInstanceOf(SealedReviewHandoff.Outcome.Admitted.class);
            assertThat(admitSealed(review, digest)).as("the same seal again").isEqualTo(admitted);
            assertThat(admitSealed(review, "b".repeat(64)))
                    .as("another admission of the review")
                    .isEqualTo(new SealedReviewHandoff.Outcome.Refused(SealedReviewHandoff.Refusal.EVENT_MISMATCH));

            assertThat(mentorEvents(review)).singleElement().satisfies(event -> {
                assertThat(event.get("id")).isEqualTo(((SealedReviewHandoff.Outcome.Admitted) admitted).eventId());
                assertThat(event.get("kind")).isEqualTo("REVIEW_SEALED");
                assertThat(event.get("disposition")).isEqualTo("PENDING");
                assertThat(event.get("account_id")).isEqualTo(review.developerId());
                assertThat(event.get("job_id")).isEqualTo(review.identity().jobId());
                assertThat(event.get("admission_digest")).isEqualTo(digest);
                assertThat(event.get("source_id")).isNull();
                assertThat(event.get("binding_id")).isNull();
            });
            // A Slack disconnect erases only the provider events of the workspace.
            transactions.executeWithoutResult(status -> workspaceErasure.eraseSlackRows(review.workspaceId()));
            assertThat(mentorEvents(review)).hasSize(1);
        }
    }

    /** The seal holds the review's write lock and the copy fence, so an event outside it must never be written. */
    @Test
    void shouldRefuseASealedReviewsEventOutsideTheSealsTransaction() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            mayHaveMentor(review);
            var sealed = new SealedReviewHandoff.SealedReview(
                    review.workspaceId(),
                    review.reviewId(),
                    review.identity().jobId(),
                    review.developerId(),
                    "a".repeat(64),
                    Instant.now());

            assertThatThrownBy(() -> mentorIntake.admit(sealed)).isInstanceOf(IllegalTransactionStateException.class);

            assertThat(mentorEvents(review)).isEmpty();
        }
    }

    @Test
    void shouldCommitBothOfTwoSimultaneousReviewSealedEventsOfOneReview() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            mayHaveMentor(review);
            var digest = "a".repeat(64);
            var sealed = new SealedReviewHandoff.SealedReview(
                    review.workspaceId(),
                    review.reviewId(),
                    review.identity().jobId(),
                    review.developerId(),
                    digest,
                    Instant.now());
            try (var executor = Executors.newFixedThreadPool(2)) {
                for (int round = 0; round < 200; round++) {
                    var barrier = new CyclicBarrier(2);
                    Callable<SealedReviewHandoff.Outcome> seal =
                            () -> Objects.requireNonNull(transactions.execute(status -> {
                                copyFence.holdForCapture();
                                arrive(barrier);
                                return mentorIntake.admit(sealed);
                            }));
                    var first = executor.submit(seal);
                    var second = executor.submit(seal);
                    var outcomes = List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));
                    assertThat(outcomes)
                            .as("round %d", round)
                            .hasSize(2)
                            .allSatisfy(outcome ->
                                    assertThat(outcome).isInstanceOf(SealedReviewHandoff.Outcome.Admitted.class));
                    assertThat(outcomes.getFirst()).as("round %d", round).isEqualTo(outcomes.getLast());
                    assertThat(mentorEvents(review)).as("round %d", round).hasSize(1);
                    transactions.executeWithoutResult(status -> {
                        owners.ofJob(review.developerId());
                        jdbc.update(
                                "DELETE FROM mentor_event WHERE workspace_id=? AND review_id=?",
                                review.workspaceId(),
                                review.reviewId());
                    });
                }
            }
        }
    }

    private static void arrive(CyclicBarrier barrier) {
        try {
            barrier.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (BrokenBarrierException | TimeoutException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void shouldRefuseWhenTheAuthorWithdrawsAiConsentBeforeTheWriteFence() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            mayHaveMentor(review);
            long account = review.developerId();
            var preferenceUpdate = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            preferenceUpdate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

            var outcome = transactions.execute(status -> {
                assertThat(accounts.find(account).orElseThrow().aiChoice()).isEqualTo(AiChoice.CLOUD);
                preferenceUpdate.executeWithoutResult(inner -> {
                    assertThat(jdbc.update("UPDATE account SET ai_choice='NO_AI' WHERE id=?", account))
                            .isEqualTo(1);
                });
                copyFence.holdForCapture();
                return mentorIntake.admit(new SealedReviewHandoff.SealedReview(
                        review.workspaceId(),
                        review.reviewId(),
                        review.identity().jobId(),
                        account,
                        "a".repeat(64),
                        Instant.now()));
            });

            assertThat(outcome)
                    .isEqualTo(
                            new SealedReviewHandoff.Outcome.Refused(SealedReviewHandoff.Refusal.AUTHOR_NOT_CONSENTING));
            assertThat(mentorEvents(review)).isEmpty();
        }
    }

    @Test
    void shouldKeepOneAuthorsReviewSealedEventsOfTwoWorkspacesApartThroughAPurge() {
        try (var first = claimedReview(FeedbackMode.AUTOMATIC);
                var second = claimedReview(FeedbackMode.AUTOMATIC)) {
            mayHaveMentor(first);
            long author = first.developerId();
            jdbc.update(
                    "INSERT INTO membership (workspace_id, account_id, role, role_source) VALUES (?, ?, 'MEMBER', 'PERSON')",
                    second.workspaceId(),
                    author);
            assertThat(admitSealed(first, "a".repeat(64))).isInstanceOf(SealedReviewHandoff.Outcome.Admitted.class);
            var inSecond = new SealedReviewHandoff.SealedReview(
                    second.workspaceId(),
                    second.reviewId(),
                    second.identity().jobId(),
                    author,
                    "b".repeat(64),
                    Instant.now());
            SealedReviewHandoff.Outcome admittedInSecond = Objects.requireNonNull(transactions.execute(status -> {
                copyFence.holdForCapture();
                return mentorIntake.admit(inSecond);
            }));
            assertThat(admittedInSecond).isInstanceOf(SealedReviewHandoff.Outcome.Admitted.class);

            transactions.executeWithoutResult(status -> lifecycle.purgeAgain(second.workspaceId()));

            assertThat(mentorEvents(first)).as("the other workspace's event").hasSize(1);
            Integer purged = transactions.execute(status -> {
                owners.ofJob(author);
                return jdbc.queryForObject(
                        "SELECT count(*) FROM mentor_event WHERE workspace_id=?", Integer.class, second.workspaceId());
            });
            assertThat(purged).as("the purged workspace's event").isZero();
        }
    }

    @Test
    void shouldRefuseAReviewSealedEventOutsideTheSealsCopyFence() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            mayHaveMentor(review);
            assertThatThrownBy(() ->
                            transactions.execute(status -> mentorIntake.admit(new SealedReviewHandoff.SealedReview(
                                    review.workspaceId(),
                                    review.reviewId(),
                                    review.identity().jobId(),
                                    review.developerId(),
                                    "a".repeat(64),
                                    Instant.now()))))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(mentorEvents(review)).isEmpty();
        }
    }

    @Test
    void shouldWriteNoReviewSealedEventForAnAuthorWhoMayHaveNoMentor() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            mayHaveMentor(review);
            long account = review.developerId();
            var cases = List.of(
                    Map.entry(
                            "UPDATE account SET ai_choice=NULL, ai_choice_at=NULL WHERE id=?", "AUTHOR_NOT_CONSENTING"),
                    Map.entry("UPDATE account SET ai_choice='NO_AI' WHERE id=?", "AUTHOR_NOT_CONSENTING"),
                    Map.entry("UPDATE account SET status='UNCLAIMED' WHERE id=?", "AUTHOR_INACTIVE"),
                    Map.entry("UPDATE account SET status='BLOCKED' WHERE id=?", "OWNER_REFUSED"),
                    Map.entry(
                            "UPDATE membership SET hidden=true WHERE workspace_id=" + review.workspaceId()
                                    + " AND account_id=?",
                            "AUTHOR_NOT_MEMBER"),
                    Map.entry(
                            "UPDATE membership SET left_at=now() WHERE workspace_id=" + review.workspaceId()
                                    + " AND account_id=?",
                            "AUTHOR_NOT_MEMBER"),
                    // Last: an account that is being deleted never becomes active again.
                    Map.entry("UPDATE account SET status='DELETING' WHERE id=?", "OWNER_REFUSED"));
            for (var refused : cases) {
                jdbc.update(refused.getKey(), account);
                assertThat(admitSealed(review, "a".repeat(64)))
                        .as(refused.getKey())
                        .isEqualTo(new SealedReviewHandoff.Outcome.Refused(
                                SealedReviewHandoff.Refusal.valueOf(refused.getValue())));
                assertThat(mentorEvents(review)).as(refused.getKey()).isEmpty();
                if (!refused.getKey().contains("DELETING")) mayHaveMentor(review);
            }
        }
    }

    /** ADR 0160, amendment of 2026-12-14: with no producer setting, every workspace's seal takes the mentor. */
    @Test
    void shouldPinTheMentorAndWriteItsEventWithNoProducerSetting() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            unpinnedAndStaged(review);
            seal(review);
            assertThat(producer(review)).containsExactly("MENTOR", "OWNER_BOUND", "MENTOR");
            assertThat(mentorEvents(review)).hasSize(1);
        }
    }

    @Test
    void shouldPinTheMentorAtSealAndLeaveTheCopyOnTheWorkToAComposer() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            unpinnedAndStaged(review);
            seal(review);
            seal(review);
            assertThat(producer(review)).containsExactly("MENTOR", "OWNER_BOUND", "MENTOR");
            assertThat(mentorEvents(review))
                    .singleElement()
                    .satisfies(event -> assertThat(event.get("admission_digest"))
                            .isEqualTo(jobs.findById(review.identity().jobId())
                                    .orElseThrow()
                                    .getAdmissionDigest()));
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM work_place_handoff WHERE workspace_id=? AND review_id=?",
                            Integer.class,
                            review.workspaceId(),
                            review.reviewId()))
                    .isOne();
        }
    }

    @Test
    void shouldPinTheMentorWhenTheAuthorTurnedOffCommentsOnTheWork() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            unpinnedAndStaged(review);
            // The toggle governs only the copy on the work, which the feedback gate checks. The seal still pins MENTOR.
            jdbc.update("UPDATE account SET feedback_delivery_enabled=false WHERE id=?", review.developerId());
            seal(review);
            assertThat(producer(review)).containsExactly("MENTOR", "OWNER_BOUND", "MENTOR");
            assertThat(mentorEvents(review)).hasSize(1);
        }
    }

    /**
     * ADR 0160, amendment of 2026-12-08, confirmation 1: a work place's seal writes one reference to the inbox of the
     * reviewed item's work place, with no account, and no row that an account owns.
     */
    @Test
    void shouldPinTheWorkPlaceAndWriteOneInboxReferenceWhenTheAuthorMadeNoAiChoice() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            unpinnedAndStaged(review);
            jdbc.update("UPDATE account SET ai_choice=NULL, ai_choice_at=NULL WHERE id=?", review.developerId());
            seal(review);
            seal(review);
            assertThat(producer(review)).containsExactly("WORK_PLACE", "AUTHOR_NOT_CONSENTING", "WORK_PLACE");
            assertThat(mentorEvents(review)).as("the author's binding").isEmpty();
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            assertThat(workPlaceEvents(review)).singleElement().satisfies(event -> {
                assertThat(event.get("owner_kind")).isEqualTo("WORK_PLACE");
                assertThat(event.get("work_place_id")).isEqualTo(review.item().itemId());
                assertThat(event.get("account_id")).isNull();
                assertThat(event.get("team_id")).isNull();
                assertThat(event.get("kind")).isEqualTo("REVIEW_SEALED");
                assertThat(event.get("disposition")).isEqualTo("PENDING");
                assertThat(event.get("job_id")).isEqualTo(review.identity().jobId());
                assertThat(event.get("admission_digest")).isEqualTo(job.getAdmissionDigest());
            });
            var otherPlace = transactions.execute(status -> {
                owners.ofWorkPlaceJob(review.workspaceId(), review.item().itemId() + 1);
                return jdbc.queryForList(
                        "SELECT id FROM mentor_event WHERE workspace_id=? AND review_id=?",
                        review.workspaceId(),
                        review.reviewId());
            });
            assertThat(otherPlace).as("another work place's binding").isEmpty();
            // One transaction binds one owner: a work place never shares it with an account or a team.
            assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                        owners.ofWorkPlaceJob(
                                review.workspaceId(), review.item().itemId());
                        owners.ofJob(review.developerId());
                    }))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                        owners.ofJob(review.developerId());
                        owners.ofWorkPlaceJob(
                                review.workspaceId(), review.item().itemId());
                    }))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                        owners.ofWorkPlaceJob(
                                review.workspaceId(), review.item().itemId());
                        owners.ofTeamJob(review.workspaceId(), UUID.randomUUID());
                    }))
                    .isInstanceOf(IllegalStateException.class);
            var owner = PostgreSQLTestContainer.ownerJdbc();
            assertThat(owner.queryForObject(
                            "SELECT count(*) FROM mentor_event WHERE workspace_id=? AND review_id=?",
                            Integer.class,
                            review.workspaceId(),
                            review.reviewId()))
                    .as("one event of the review, for any owner")
                    .isOne();
            assertThat(owner.queryForObject(
                            "SELECT count(*) FROM mentor_owner WHERE account_id=?",
                            Integer.class,
                            review.developerId()))
                    .as("no account-owned row")
                    .isZero();
            assertThat(owner.queryForObject(
                            "SELECT count(*) FROM mentor_request WHERE workspace_id=? AND review_id=?",
                            Integer.class,
                            review.workspaceId(),
                            review.reviewId()))
                    .as("the seal opens no request: only the mentor's intake does")
                    .isZero();

            transactions.executeWithoutResult(status -> lifecycle.purgeAgain(review.workspaceId()));
            assertThat(owner.queryForObject(
                            "SELECT count(*) FROM mentor_event WHERE workspace_id=? AND review_id=?",
                            Integer.class,
                            review.workspaceId(),
                            review.reviewId()))
                    .as("the workspace's purge erases the work place's inbox")
                    .isZero();
        }
    }

    /**
     * Confirmation 5: a refused reference records the stop reason on the job, writes nothing to the work place's inbox,
     * and starts no composition.
     */
    @Test
    void shouldRecordTheStopReasonAndWriteNoReferenceWhenTheWorkPlacesInboxRefusesIt() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            unpinnedAndStaged(review);
            // Another admission's event of the review already exists, so the work place's insert meets it.
            assertThat(admitSealed(review, "f".repeat(64))).isInstanceOf(SealedReviewHandoff.Outcome.Admitted.class);
            jdbc.update("UPDATE account SET ai_choice=NULL, ai_choice_at=NULL WHERE id=?", review.developerId());
            seal(review);
            assertThat(producer(review)).containsExactly("WORK_PLACE", "EVENT_MISMATCH", "WORK_PLACE");
            assertThat(workPlaceEvents(review)).isEmpty();
            assertThat(mentorEvents(review))
                    .singleElement()
                    .satisfies(
                            event -> assertThat(event.get("admission_digest")).isEqualTo("f".repeat(64)));
            assertThat(PostgreSQLTestContainer.ownerJdbc()
                            .queryForObject(
                                    "SELECT count(*) FROM mentor_request WHERE workspace_id=? AND review_id=?",
                                    Integer.class,
                                    review.workspaceId(),
                                    review.reviewId()))
                    .isZero();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM agent_run r JOIN review_job j ON j.run_id = r.id"
                                    + " WHERE j.review_id = ? AND r.kind = 'REVIEW_COMPOSE'",
                            Integer.class,
                            review.reviewId()))
                    .as("no composition starts")
                    .isZero();
        }
    }

    /**
     * A work place's review reaches the work only through the mentor's recorded decision (ADR 0160): intake opens the
     * work place's request with no account, nothing is prepared for the work before the decision, and a responding
     * decision submits the checked feedback in its commit, with the work outcome alone recorded. The send queue then
     * posts the comment on the pull request once, under its delivery key, and reads it back (ADR 0151).
     */
    @Test
    void shouldPostAWorkPlacesFeedbackOnceOnlyWithTheMentorsRecordedDecision() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var sealed = workPlaceSealed(review);
            var place = new ReviewScope.WorkPlace(
                    review.workspaceId(), review.item().itemId());
            long personalRows = personalMentorRows(review.developerId());

            assertThat(placeAttempts.admit(place, 20)).isOne();
            assertThat(workPlaceEvents(review))
                    .singleElement()
                    .satisfies(event -> assertThat(event.get("disposition")).isEqualTo("OPENED"));
            assertThat(workPlaceRows(review, "mentor_request")).singleElement().satisfies(request -> {
                assertThat(request.get("owner_kind")).isEqualTo("WORK_PLACE");
                assertThat(request.get("account_id")).isNull();
                assertThat(request.get("state")).isEqualTo("OPEN");
            });
            assertThat(onWorkFeedback(review)).as("before the decision").isEmpty();

            assertThat(placeAttempts.claim(place, Duration.ofMinutes(5)))
                    .as("the sealed review still runs: no lease")
                    .isEmpty();
            assertThat(workPlaceAttempts(review)).singleElement().satisfies(attempt -> {
                assertThat(attempt.get("state")).isEqualTo("QUEUED");
                assertThat(attempt.get("claims")).as("no claim spent").isEqualTo(0);
            });
            reviewEnded(review);
            recheckNow(review);

            var lease = placeAttempts.claim(place, Duration.ofMinutes(5)).orElseThrow();
            assertThat(workPlaceAttempts(review))
                    .singleElement()
                    .satisfies(attempt -> assertThat(attempt.get("claims")).isEqualTo(1));
            var prompt = opened(sealed);
            var checked = workPlaces.call(
                    PlaceKind.WORK_PLACE,
                    sealed,
                    prompt,
                    prompt.toolName(),
                    raise(prompt).toString());
            assertThat(checked).isInstanceOf(WorkPlaceCompositions.Check.Checked.class);
            var drafts = ((WorkPlaceCompositions.Check.Checked) checked).drafts();
            assertThat(drafts).isNotEmpty();

            assertThat(placeAttempts.commit(
                            lease,
                            new Outcome.Reviewed(
                                    new ReviewDecision(ReviewOutcome.SUBMITTED, null, null, null), drafts, List.of())))
                    .isEqualTo(
                            new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
            assertThat(workPlaceRows(review, "mentor_request")).singleElement().satisfies(request -> {
                assertThat(request.get("state")).isEqualTo("ANSWERED");
                assertThat(request.get("end_reason")).isEqualTo("REVIEWED");
                assertThat(request.get("work_outcome")).isEqualTo("SUBMITTED");
                assertThat(request.get("advice_outcome")).isNull();
                assertThat(request.get("contact_outcome")).isNull();
                assertThat(request.get("post_outcome")).isNull();
            });
            var feedbackId = (UUID)
                    Objects.requireNonNull(onWorkFeedback(review).getFirst().get("id"));
            assertThat(sendQueue.current(review.workspaceId(), feedbackId)).hasValueSatisfying(send -> {
                assertThat(send.getAction()).isEqualTo(FeedbackSendAction.POST);
                assertThat(send.getState()).isEqualTo(FeedbackSendState.PENDING);
            });

            ActionTestSupport.drain(executor, jdbc);
            ActionTestSupport.drain(executor, jdbc);

            var posted =
                    github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber()));
            assertThat(posted)
                    .as("posted exactly once")
                    .singleElement()
                    .satisfies(comment -> assertThat(comment.body()).contains(PostedText.of(PLACE_SUMMARY)));
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> assertThat(row.getState()).isEqualTo(FeedbackState.DELIVERED));
            assertThat(sendQueue.current(review.workspaceId(), feedbackId))
                    .hasValueSatisfying(send -> assertThat(send.getState()).isEqualTo(FeedbackSendState.DONE));
            var copy = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(review.workspaceId(), feedbackId)
                    .getFirst();
            // The send's receipt is its copy: the comment that the readback found, under the copy's write marker.
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED);
            assertThat(copy.getExternalRef()).isEqualTo(posted.getFirst().id());
            assertThat(copy.getWriteMarker()).isNotBlank();
            assertThat(copy.getPostedAt()).isNotNull();
            assertThat(copy.getReadback()).as("no readback doubt").isNull();
            assertThat(PostgreSQLTestContainer.ownerJdbc()
                            .queryForList(
                                    "SELECT kind, state, delivery_key FROM agent_action"
                                            + " WHERE workspace_id=? AND starts_with(idempotency_key, ?)",
                                    review.workspaceId(),
                                    "feedback:" + feedbackId + ":"))
                    .as("one send, under its delivery key")
                    .singleElement()
                    .satisfies(action -> {
                        assertThat(action.get("kind")).isEqualTo("DELIVER_FEEDBACK");
                        assertThat(action.get("state")).isEqualTo("DONE");
                        assertThat((String) action.get("delivery_key")).isNotBlank();
                    });
            assertThat(personalMentorRows(review.developerId()))
                    .as("no account-owned mentor row")
                    .isEqualTo(personalRows);
        }
    }

    /**
     * The work copy decides what reaches the work, also after the mentor's decision: a work place's responding decision
     * stays recorded as submitted, but a work copy turned off before the send posts nothing, and its feedback records
     * {@code WORK_COPY_OFF}, never missing evidence or a capture failure.
     */
    @Test
    void shouldPostNothingAndRecordWorkCopyOffWhenTheWorkCopyIsOffAfterAWorkPlacesDecision() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var sealed = workPlaceSealed(review);
            var place = new ReviewScope.WorkPlace(
                    review.workspaceId(), review.item().itemId());
            assertThat(placeAttempts.admit(place, 20)).isOne();
            reviewEnded(review);
            var lease = placeAttempts.claim(place, Duration.ofMinutes(5)).orElseThrow();
            var prompt = opened(sealed);
            var checked = workPlaces.call(
                    PlaceKind.WORK_PLACE,
                    sealed,
                    prompt,
                    prompt.toolName(),
                    raise(prompt).toString());
            assertThat(checked).isInstanceOf(WorkPlaceCompositions.Check.Checked.class);
            var drafts = ((WorkPlaceCompositions.Check.Checked) checked).drafts();
            assertThat(placeAttempts.commit(
                            lease,
                            new Outcome.Reviewed(
                                    new ReviewDecision(ReviewOutcome.SUBMITTED, null, null, null), drafts, List.of())))
                    .isEqualTo(
                            new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
            var feedbackId = (UUID)
                    Objects.requireNonNull(onWorkFeedback(review).getFirst().get("id"));
            jdbc.update("UPDATE workspace SET work_copy_enabled=false WHERE id=?", review.workspaceId());

            ActionTestSupport.drain(executor, jdbc);

            assertThat(github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber())))
                    .isEmpty();
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> {
                        assertThat(row.getState()).isEqualTo(FeedbackState.WITHHELD);
                        assertThat(row.getStopReason()).isEqualTo(FeedbackStopReason.WORK_COPY_OFF);
                        assertThat(row.getDeliveredAt()).isNull();
                    });
            assertThat(workPlaceRows(review, "mentor_request"))
                    .singleElement()
                    .satisfies(
                            request -> assertThat(request.get("work_outcome")).isEqualTo("SUBMITTED"));
        }
    }

    /**
     * A silent decision records its reason and writes nothing on the work (ADR 0160). The database stores each reason
     * that has no handoff: a withheld Not met result of an author with no linked account, one that a feedback setting
     * withholds, and a partial review, are recorded apart from nothing to say.
     */
    @ParameterizedTest
    @EnumSource(
            value = ReviewOutcome.class,
            names = {"NOTHING_TO_SAY", "NO_LINKED_AUTHOR", "NOT_ENABLED", "REVIEW_PARTIAL"})
    void shouldRecordTheReasonAndWriteNothingOnTheWorkWhenTheMentorStaysSilent(ReviewOutcome silence) {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            workPlaceSealed(review);
            var place = new ReviewScope.WorkPlace(
                    review.workspaceId(), review.item().itemId());
            assertThat(placeAttempts.admit(place, 20)).isOne();
            reviewEnded(review);
            var lease = placeAttempts.claim(place, Duration.ofMinutes(5)).orElseThrow();

            assertThat(placeAttempts.commit(lease, new Outcome.Reviewed(new ReviewDecision(silence, null, null, null))))
                    .isEqualTo(
                            new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));

            assertThat(workPlaceRows(review, "mentor_request")).singleElement().satisfies(request -> {
                assertThat(request.get("state")).isEqualTo("ANSWERED");
                assertThat(request.get("end_reason")).isEqualTo("REVIEWED");
                assertThat(request.get("work_outcome")).isEqualTo(silence.name());
            });
            assertThat(onWorkFeedback(review)).isEmpty();
        }
    }

    /**
     * Intake records an expired reference and opens nothing, and the control pass expires a request whose deadline
     * passed, with the work outcome not run.
     */
    @Test
    void shouldRecordAnExpiredReferenceAndExpireAnOverdueWorkPlaceRequest() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            workPlaceSealed(review);
            var place = new ReviewScope.WorkPlace(
                    review.workspaceId(), review.item().itemId());
            var owner = PostgreSQLTestContainer.ownerJdbc();
            owner.update(
                    "UPDATE mentor_event SET occurred_at = now() - interval '3 hours' WHERE review_id=?",
                    review.reviewId());

            assertThat(placeAttempts.admit(place, 20)).isOne();

            assertThat(workPlaceEvents(review)).singleElement().satisfies(event -> {
                assertThat(event.get("disposition")).isEqualTo("RECORDED");
                assertThat(event.get("reason")).isEqualTo("EXPIRED");
            });
            assertThat(workPlaceRows(review, "mentor_request")).isEmpty();
        }
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            workPlaceSealed(review);
            var place = new ReviewScope.WorkPlace(
                    review.workspaceId(), review.item().itemId());
            assertThat(placeAttempts.admit(place, 20)).isOne();
            PostgreSQLTestContainer.ownerJdbc()
                    .update(
                            "UPDATE mentor_request SET deadline = now() - interval '1 second' WHERE review_id=?",
                            review.reviewId());

            assertThat(placeAttempts.control(place, 20)).isOne();

            assertThat(workPlaceRows(review, "mentor_request")).singleElement().satisfies(request -> {
                assertThat(request.get("state")).isEqualTo("EXPIRED");
                assertThat(request.get("work_outcome")).isEqualTo("NOT_RUN");
                assertThat(request.get("advice_outcome")).isNull();
            });
            assertThat(placeAttempts.claim(place, Duration.ofMinutes(5))).isEmpty();
            assertThat(onWorkFeedback(review)).isEmpty();
        }
    }

    /**
     * Only a handoff that existed and expired reads as expired. An obvious pass has no handoff: the seal wrote none, so
     * the work place has nothing to say. A Not met result that the practice's feedback mode or the workspace's work copy
     * setting keeps off the work leaves no handoff either, and reads as withheld by that setting, never as a pass. A
     * review with a public Not met result had one, so once it expires, and after retention deletes it, it reads as
     * expired.
     */
    @Test
    void shouldReadNothingToSayWhenTheSealWroteNoHandoffAndExpiredOnlyWhenOneExpired() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var sealed = workPlaceSealed(review, passRequest(review));

            assertThat(handoffRows(review)).as("an obvious pass").isZero();
            assertThat(workPlaces.prompt(sealed)).isEmpty();
            assertThat(workPlaces.silence(sealed)).contains(WorkPlaceCompositions.Silence.NOTHING_TO_SAY);
        }
        try (var review = claimedReview(FeedbackMode.OFF)) {
            var sealed = workPlaceSealed(review);

            assertThat(handoffRows(review)).as("the practice is Off").isZero();
            assertThat(workPlaces.prompt(sealed)).isEmpty();
            assertThat(workPlaces.silence(sealed)).contains(WorkPlaceCompositions.Silence.NOT_ENABLED);
        }
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            jdbc.update("UPDATE workspace SET work_copy_enabled=false WHERE id=?", review.workspaceId());
            var sealed = workPlaceSealed(review);

            assertThat(handoffRows(review)).as("work copies are off").isZero();
            assertThat(workPlaces.prompt(sealed)).isEmpty();
            assertThat(workPlaces.silence(sealed)).contains(WorkPlaceCompositions.Silence.NOT_ENABLED);
        }
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var sealed = workPlaceSealed(review);
            assertThat(handoffRows(review)).isOne();
            var owner = PostgreSQLTestContainer.ownerJdbc();
            owner.update(
                    "UPDATE work_place_handoff SET expires_at = now() - interval '1 second'"
                            + " WHERE workspace_id=? AND review_id=?",
                    review.workspaceId(),
                    review.reviewId());

            assertThat(workPlaces.prompt(sealed)).as("expired").isEmpty();
            assertThat(workPlaces.silence(sealed)).isEmpty();

            owner.update(
                    "DELETE FROM work_place_handoff WHERE workspace_id=? AND review_id=?",
                    review.workspaceId(),
                    review.reviewId());
            assertThat(workPlaces.prompt(sealed)).as("deleted by retention").isEmpty();
            assertThat(workPlaces.silence(sealed)).isEmpty();
        }
    }

    /**
     * The mentor's work-place decision runs with no personal context: a canary in the author's advice, mentor memory,
     * goal and conversation is absent from its input, the prompt that is the whole of the provider request. The review
     * has a Not met public result, so the mentor has something to say.
     */
    @Test
    void shouldKeepTheAuthorsPrivateContextOutOfTheWorkPlacesDecisionInput() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            String canary = "work-place-canary-" + UUID.randomUUID();
            seedPrivateContext(review, canary);
            var sealed = workPlaceSealed(review);
            var place = new ReviewScope.WorkPlace(
                    review.workspaceId(), review.item().itemId());
            assertThat(placeAttempts.admit(place, 20)).isOne();
            reviewEnded(review);
            var lease = placeAttempts.claim(place, Duration.ofMinutes(5)).orElseThrow();
            assertThat(placeAttempts.sealed(lease)).contains(sealed);

            var prompt = opened(sealed);

            assertThat(List.of(
                            prompt.system(),
                            prompt.input(),
                            prompt.toolName(),
                            prompt.toolDescription(),
                            prompt.toolParameters(),
                            prompt.publicHistory(),
                            Objects.requireNonNullElse(prompt.publicationContext(), "")))
                    .noneMatch(text -> text.contains(canary));
            assertThat(workPlaces.silence(sealed)).isEmpty();
        }
    }

    /** A review sealed for its work place: the author made no AI choice, so the seal pins the work place. */
    private SealedReviewRef workPlaceSealed(ClaimedReview review) {
        return workPlaceSealed(review, request(review));
    }

    private SealedReviewRef workPlaceSealed(ClaimedReview review, AdmissionRequestDTO staged) {
        unpinnedAndStaged(review, staged);
        jdbc.update("UPDATE account SET ai_choice=NULL, ai_choice_at=NULL WHERE id=?", review.developerId());
        seal(review);
        assertThat(producer(review)).first().isEqualTo("WORK_PLACE");
        String digest = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT admission_digest FROM review_job WHERE id=?",
                String.class,
                review.identity().jobId()));
        return new SealedReviewRef(
                review.workspaceId(), review.reviewId(), review.identity().jobId(), digest);
    }

    /** The review's job ends, and the completion closes the review. */
    private void reviewEnded(ClaimedReview review) {
        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET status='COMPLETED',completed_at=now() WHERE workspace_id=? AND id=?",
                review.workspaceId(),
                review.identity().jobId());
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
            completion.tick();
            assertThat(jdbc.queryForObject(
                            "SELECT status FROM review WHERE workspace_id=? AND id=?",
                            String.class,
                            review.workspaceId(),
                            review.reviewId()))
                    .isEqualTo("COMPLETE");
        });
    }

    /** The work place's attempts for the review, read under the work place's binding. */
    private List<Map<String, @Nullable Object>> workPlaceAttempts(ClaimedReview review) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofWorkPlaceJob(review.workspaceId(), review.item().itemId());
            return jdbc.queryForList(
                    "SELECT a.* FROM mentor_attempt a JOIN mentor_request r ON r.id = a.request_id"
                            + " WHERE r.workspace_id=? AND r.review_id=?",
                    review.workspaceId(),
                    review.reviewId());
        }));
    }

    /** As if the runner's tick passed since the claim found the review still running. */
    private void recheckNow(ClaimedReview review) {
        transactions.executeWithoutResult(status -> {
            owners.ofWorkPlaceJob(review.workspaceId(), review.item().itemId());
            jdbc.update(
                    "UPDATE mentor_attempt a SET due_at = now() - interval '1 second' FROM mentor_request r"
                            + " WHERE r.id = a.request_id AND r.workspace_id=? AND r.review_id=?",
                    review.workspaceId(),
                    review.reviewId());
        });
    }

    /** The work place's rows of {@code table} for the review, read under the work place's binding. */
    private List<Map<String, @Nullable Object>> workPlaceRows(ClaimedReview review, String table) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofWorkPlaceJob(review.workspaceId(), review.item().itemId());
            return jdbc.queryForList(
                    "SELECT * FROM " + table + " WHERE workspace_id=? AND review_id=?",
                    review.workspaceId(),
                    review.reviewId());
        }));
    }

    private List<Map<String, @Nullable Object>> onWorkFeedback(ClaimedReview review) {
        return jdbc.queryForList(
                "SELECT id FROM feedback WHERE workspace_id=? AND review_id=? AND destination='ON_WORK'",
                review.workspaceId(),
                review.reviewId());
    }

    /** Every mentor row that names the account, as the table owner counts them. */
    private long personalMentorRows(long account) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        long rows = 0;
        for (String table : List.of("mentor_owner", "mentor_event", "mentor_request", "mentor_attempt"))
            rows += Objects.requireNonNull(
                    owner.queryForObject("SELECT count(*) FROM " + table + " WHERE account_id=?", Long.class, account));
        return rows;
    }

    /** An answer that raises every result the session may decide, with a summary based on them. */
    private ObjectNode raise(WorkPlaceCompositions.Prompt prompt) {
        var resultIds = mapper.readTree(prompt.toolParameters())
                .path("properties")
                .path("decisions")
                .path("items")
                .path("properties")
                .path("resultId")
                .path("enum");
        var answer = mapper.createObjectNode();
        var decisions = answer.putArray("decisions");
        var summary = answer.putObject("summary");
        var basedOn = summary.putArray("basedOn");
        for (var id : resultIds) {
            decisions.addObject().put("resultId", id.asString()).put("disposition", "RAISE");
            basedOn.add(id.asString());
        }
        summary.put("body", PLACE_SUMMARY);
        answer.putArray("inline");
        return answer;
    }

    /**
     * A canary in the author's advice, mentor memory, goal and conversation, written as the table owner, which
     * row-level security does not limit.
     */
    private void seedPrivateContext(ClaimedReview review, String canary) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        long account = review.developerId();
        long workspace = review.workspaceId();
        owner.update("""
                INSERT INTO personal_goal (account_id, goal_id, words, revision) VALUES (?, ?, ?, 1)
                ON CONFLICT (account_id) DO UPDATE SET goal_id = EXCLUDED.goal_id, words = EXCLUDED.words
                """, account, UUID.randomUUID(), canary + "-goal");
        long practice = Objects.requireNonNull(owner.queryForObject(
                "SELECT id FROM practice WHERE workspace_id=? ORDER BY id LIMIT 1", Long.class, workspace));
        UUID advice = UUID.randomUUID();
        owner.update("""
                INSERT INTO practice_advice (id, workspace_id, person_account_id, practice_id, state, version,
                    latest_revision, created_at)
                VALUES (?, ?, ?, ?, 'CURRENT', 1, 1, now())
                """, advice, workspace, account, practice);
        owner.update("""
                INSERT INTO practice_advice_revision (id, workspace_id, person_account_id, advice_id, number, text,
                    review_id, cited_count, source_count, written_at)
                VALUES (?, ?, ?, ?, 1, ?, ?, 1, 1, now())
                """, UUID.randomUUID(), workspace, account, advice, canary + "-advice", review.reviewId());
        UUID conversation = UUID.randomUUID();
        owner.update("""
                INSERT INTO conversation (id, created_at, last_activity_at, account_id, workspace_id)
                VALUES (?, now(), now(), ?, ?)
                """, conversation, account, workspace);
        owner.update("""
                INSERT INTO conversation_entry (id, conversation_id, created_at, kind, seq, surface, text,
                    workspace_id, account_id)
                VALUES (?, ?, now(), 'USER', 1, 'APP', ?, ?, ?)
                """, UUID.randomUUID(), conversation, canary + "-conversation", workspace, account);
        owner.update(
                "INSERT INTO mentor_owner (account_id, created_at) VALUES (?, now()) ON CONFLICT DO NOTHING", account);
        UUID source = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_source (id, account_id, binding_id, workspace_id, container_id, native_message_id,
                    producer, revision, state, transport, owner_kind, team_id)
                VALUES (?, ?, NULL, ?, ?, ?, 'MENTOR', '1700000000.000100', 'LIVE', 'APP', 'PERSONAL', NULL)
                """, source, account, workspace, "D-" + source, "canary-" + source);
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request (id, account_id, source_id, version, state, audience_transport,
                    audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                    scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref, owner_kind)
                VALUES (?, ?, ?, 1, 'OPEN', 'APP', 'T1', 1, 1, 1, 'PERSONAL', now(), now() + interval '1 hour',
                    '1700000000.000100', 'app-message:1', 'PERSONAL')
                """, request, account, source);
        UUID mentorPlace = UUID.randomUUID();
        owner.update(
                "INSERT INTO mentor_place (id, account_id, kind, workspace_id, created_at) VALUES (?, ?, 'APP', ?, now())",
                mentorPlace,
                account,
                workspace);
        owner.update("""
                INSERT INTO mentor_message (id, account_id, place_id, kind, native_id, request_id, text, created_at)
                VALUES (?, ?, ?, 'QUESTION', ?, ?, ?, now())
                """, UUID.randomUUID(), account, mentorPlace, "event-" + request, request, canary + "-memory");
    }

    /** The review's inbox reference, read as its work place: row-level security hides it from everyone else. */
    private List<Map<String, @Nullable Object>> workPlaceEvents(ClaimedReview review) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofWorkPlaceJob(review.workspaceId(), review.item().itemId());
            return jdbc.queryForList(
                    "SELECT * FROM mentor_event WHERE workspace_id=? AND review_id=?",
                    review.workspaceId(),
                    review.reviewId());
        }));
    }

    @Test
    void shouldSealAMentorReviewFromPublicInputsOnly() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            unpinnedAndStaged(review);
            // A private history file that the staged inputs kept: the seal of a new producer never reads it again.
            var canary = Base64.getEncoder().encodeToString("PRIVATE-HISTORY-CANARY".getBytes(StandardCharsets.UTF_8));
            assertThat(jdbc.update(
                            "UPDATE review_composition_basis SET payload=jsonb_set(payload, '{files,inputs/history/canary.md}',"
                                    + " to_jsonb(?::text)) WHERE workspace_id=? AND job_id=?",
                            canary,
                            review.workspaceId(),
                            review.identity().jobId()))
                    .isOne();
            compositionAdmissions.admit(
                    review.identity(),
                    new SealResultsRequestDTO(
                            3, review.reviewId(), review.identity().jobId(), 0),
                    () -> {});

            assertThat(producer(review).getFirst()).isEqualTo("MENTOR");
            assertThat(jdbc.queryForObject(
                            "SELECT payload::text FROM review_composition_basis WHERE workspace_id=? AND job_id=?",
                            String.class,
                            review.workspaceId(),
                            review.identity().jobId()))
                    .doesNotContain("inputs/history/")
                    .doesNotContain(canary);
            assertThat(jdbc.queryForObject(
                            "SELECT payload::text FROM work_place_handoff WHERE workspace_id=? AND review_id=?",
                            String.class,
                            review.workspaceId(),
                            review.reviewId()))
                    .doesNotContain(canary);
        }
    }

    @Test
    void shouldKeepTheFirstSealsProducerForALaterJobAlsoAfterTheFirstJobIsGone() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            unpinnedAndStaged(review);
            seal(review);
            var sealed = jobs.findById(review.identity().jobId()).orElseThrow();
            var snapshot = assignments.review(sealed);
            var later = new ReviewJob();
            later.setId(UUID.randomUUID());
            later.setReviewId(review.reviewId());
            later.setWorkspaceId(review.workspaceId());

            // The later job has no assignments of its own, so only the pin can make it MENTOR.
            FeedbackProducerSelection.Choice inherited = transactions.execute(status ->
                    producerSelection.choose(later, snapshot, "b".repeat(64), FeedbackProducerSelection.TeamHold.NONE));
            assertThat(inherited)
                    .isEqualTo(new FeedbackProducerSelection.Choice(
                            FeedbackProducer.MENTOR, FeedbackProducerReason.INHERITED));
            transactions.executeWithoutResult(status -> {
                assertThat(jdbc.update(
                                "DELETE FROM review_job WHERE workspace_id=? AND id=?",
                                review.workspaceId(),
                                review.identity().jobId()))
                        .isOne();
                assertThat(producerSelection.choose(
                                later, snapshot, "b".repeat(64), FeedbackProducerSelection.TeamHold.NONE))
                        .as("the first job was pruned")
                        .isEqualTo(new FeedbackProducerSelection.Choice(
                                FeedbackProducer.MENTOR, FeedbackProducerReason.INHERITED));
                status.setRollbackOnly();
            });
        }
    }

    /** An author who may have a mentor, and a staged review that no seal pinned yet, as a producer-aware server writes. */
    private void unpinnedAndStaged(ClaimedReview review) {
        unpinnedAndStaged(review, request(review));
    }

    private void unpinnedAndStaged(ClaimedReview review, AdmissionRequestDTO staged) {
        mayHaveMentor(review);
        jdbc.update(
                "UPDATE review SET feedback_producer=NULL WHERE workspace_id=? AND id=?",
                review.workspaceId(),
                review.reviewId());
        admission.stage(review.identity(), staged);
    }

    private void seal(ClaimedReview review) {
        compositionAdmissions.admit(
                review.identity(),
                new SealResultsRequestDTO(
                        3, review.reviewId(), review.identity().jobId(), 0),
                () -> {});
    }

    /** The job's producer and reason, then the review's pin. */
    private List<@Nullable String> producer(ClaimedReview review) {
        var job = jdbc.queryForMap(
                "SELECT feedback_producer, feedback_producer_reason FROM review_job WHERE id=?",
                review.identity().jobId());
        var pin = jdbc.queryForObject(
                "SELECT feedback_producer FROM review WHERE workspace_id=? AND id=?",
                String.class,
                review.workspaceId(),
                review.reviewId());
        return Arrays.asList((String) job.get("feedback_producer"), (String) job.get("feedback_producer_reason"), pin);
    }

    /** An active, visible member who made an explicit AI choice and keeps practice feedback delivery on. */
    private void mayHaveMentor(ClaimedReview review) {
        jdbc.update(
                "UPDATE account SET status='ACTIVE', ai_choice='CLOUD', ai_choice_at=now(), feedback_delivery_enabled=true"
                        + " WHERE id=?",
                review.developerId());
        jdbc.update(
                "UPDATE membership SET hidden=false, left_at=NULL WHERE workspace_id=? AND account_id=?",
                review.workspaceId(),
                review.developerId());
    }

    /** Admits as the seal does: inside the copy fence that keeps an erasure out until the commit. */
    private SealedReviewHandoff.Outcome sealHeld(SealedReviewHandoff.SealedReview sealed) {
        copyFence.holdForCapture();
        return mentorIntake.admit(sealed);
    }

    private SealedReviewHandoff.Outcome admitSealed(ClaimedReview review, String digest) {
        return Objects.requireNonNull(transactions.execute(status -> sealHeld(new SealedReviewHandoff.SealedReview(
                review.workspaceId(),
                review.reviewId(),
                review.identity().jobId(),
                review.developerId(),
                digest,
                Instant.now()))));
    }

    /** The review's mailbox events, read as their author: row-level security hides them from everyone else. */
    private List<Map<String, @Nullable Object>> mentorEvents(ClaimedReview review) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(review.developerId());
            return jdbc.queryForList(
                    "SELECT * FROM mentor_event WHERE workspace_id=? AND review_id=?",
                    review.workspaceId(),
                    review.reviewId());
        }));
    }

    @Test
    void shouldHandTheWorkPlaceNothingWhenNoResultMaySpeakOnTheWork() {
        try (var review = claimedReview(FeedbackMode.OFF)) {
            admission.stage(review.identity(), request(review));
            double nothingBefore = handoffs("skipped", "nothing_public");
            compositionAdmissions.admit(
                    review.identity(),
                    new SealResultsRequestDTO(
                            3, review.reviewId(), review.identity().jobId(), 0),
                    () -> {});
            assertThat(resultIds(review)).isNotEmpty();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM work_place_handoff WHERE workspace_id=? AND review_id=?",
                            Integer.class,
                            review.workspaceId(),
                            review.reviewId()))
                    .isZero();
            assertThat(handoffs("skipped", "nothing_public")).isEqualTo(nothingBefore + 1);
        }
    }

    @Test
    void shouldWithholdARevokedCopyAndNeverRestoreItsCompositionInputs() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            var retained = stagingStore
                    .staged(
                            review.workspaceId(),
                            review.reviewId(),
                            review.identity().jobId())
                    .getFirst();
            jdbc.update(
                    "UPDATE person_evidence_copy SET state='ERASED',payload='{}'::jsonb WHERE workspace_id=? AND id=?",
                    review.workspaceId(),
                    UUID.fromString(retained.evidence().path("copyId").asString()));
            assertThat(admission.sealIfComplete(review.identity())).isTrue();
            assertThat(resultIds(review)).isEmpty();
            assertThat(stagingStore.staged(
                            review.workspaceId(),
                            review.reviewId(),
                            review.identity().jobId()))
                    .singleElement()
                    .satisfies(value -> {
                        assertThat(value.candidate()).isNull();
                        assertThat(value.reason()).isEqualTo("COPY_AUTHORITY_UNAVAILABLE");
                        assertThat(value.evidence().isEmpty()).isTrue();
                    });
            assertThat(compositionBases.findByWorkspaceIdAndJobId(
                            review.workspaceId(), review.identity().jobId()))
                    .isEmpty();
        }
    }

    @Test
    void shouldClearStagingWithItsCancellationCauseAtTerminalSettlement() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC);
                var logs = new LogCapture("de.tum.cit.aet.hephaestus.reviews.review.ReviewOutcomeMeters")) {
            Map<Meter.Id, Double> endedBefore = meters.find(PracticeMetrics.REVIEW_ENDED).counters().stream()
                    .collect(Collectors.toMap(Counter::getId, Counter::count));
            double withheldBefore = count(
                    PracticeMetrics.REVIEW_ITEMS_ENDED, "kind", "item", "state", "withheld", "reason", "cancelled");
            admission.stage(review.identity(), request(review));
            RuntimeJobTestData.updateJobs(
                    jdbc,
                    "UPDATE review_job SET status='CANCELLED',started_at=NULL,completed_at=now(),cancellation_reason='CANCELLED_BY_REQUESTER' WHERE id=?",
                    review.identity().jobId());
            await().untilAsserted(() -> {
                ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
                completion.tick();
                assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                                review.workspaceId(),
                                review.reviewId(),
                                review.practiceId(),
                                review.item().itemId()))
                        .hasValueSatisfying(value -> {
                            assertThat(value.getState()).isEqualTo(ReviewItemState.WITHHELD);
                            assertThat(value.getReason()).isEqualTo("CANCELLED");
                            assertThat(value.getStagedAttempt()).isNull();
                        });
            });
            assertThat(jdbc.queryForObject(
                            "SELECT staged_payload IS NULL FROM review_item WHERE workspace_id=? AND review_id=? AND practice_id=? AND item_id=?",
                            Boolean.class,
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .isTrue();
            assertThat(resultIds(review)).isEmpty();
            var ended = jdbc.queryForMap(
                    "SELECT lower(status) AS status,lower(stop_reason) AS reason FROM review WHERE workspace_id=? AND id=?",
                    review.workspaceId(),
                    review.reviewId());
            // The counter is global. The log below proves that this review ends once.
            assertThat(meters.find(PracticeMetrics.REVIEW_ENDED).counters().stream()
                            .filter(counter -> String.valueOf(ended.get("status"))
                                            .equals(counter.getId().getTag("status"))
                                    && String.valueOf(ended.get("reason"))
                                            .equals(counter.getId().getTag("reason")))
                            .map(counter -> counter.count() - endedBefore.getOrDefault(counter.getId(), 0.0))
                            .filter(delta -> delta != 0.0))
                    .as("the review ends with its own status and stop reason")
                    .containsExactly(1.0);
            assertThat(logs.events("practice_review.ended"))
                    .filteredOn(fields -> review.reviewId().toString().equals(fields.get("review.id")))
                    .singleElement()
                    .satisfies(fields -> {
                        assertThat(fields).containsEntry("review.status", String.valueOf(ended.get("status")));
                        assertThat(fields).containsEntry("review.reason", String.valueOf(ended.get("reason")));
                    });
            assertThat(count(
                            PracticeMetrics.REVIEW_ITEMS_ENDED,
                            "kind",
                            "item",
                            "state",
                            "withheld",
                            "reason",
                            "cancelled"))
                    .isEqualTo(withheldBefore + 1);
        }
    }

    private double recorded() {
        return meters.find(PracticeMetrics.RESULT_RECORDED).counters().stream()
                .mapToDouble(Counter::count)
                .sum();
    }

    private double count(String name, String... tags) {
        var counter = meters.find(name).tags(tags).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void shouldDiscardExpiredCitationsWhileRunningAndKeepItsRefusalForTheSeal() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            jdbc.update(
                    "UPDATE review_item SET staged_payload=jsonb_set(staged_payload,'{evidence,expiresAt}',to_jsonb(CAST(? AS text)))"
                            + " WHERE workspace_id=? AND review_id=? AND practice_id=? AND item_id=?",
                    Instant.now().minusSeconds(1).toString(),
                    review.workspaceId(),
                    review.reviewId(),
                    review.practiceId(),
                    review.item().itemId());
            stagingStore.discardUnusable(Instant.now(), 1000);
            assertThat(stagingStore.staged(
                            review.workspaceId(),
                            review.reviewId(),
                            review.identity().jobId()))
                    .singleElement()
                    .satisfies(value -> {
                        assertThat(value.candidate()).isNull();
                        assertThat(value.evidence().isEmpty()).isTrue();
                        assertThat(value.reason()).isEqualTo("COPY_AUTHORITY_UNAVAILABLE");
                    });
            var sealed = compositionAdmissions.admit(
                    review.identity(),
                    new SealResultsRequestDTO(
                            3, review.reviewId(), review.identity().jobId(), 0),
                    () -> {});
            assertThat(sealed.admitted()).isEmpty();
            assertThat(sealed.withheld())
                    .singleElement()
                    .satisfies(value -> assertThat(value.reason()).isEqualTo("COPY_AUTHORITY_UNAVAILABLE"));
        }
    }

    /** One model call of the job's current attempt that ended with this measured usage. */
    private void measuredCall(ReviewJob job, long input, long output, long cacheRead, long cacheWrite) {
        jdbc.update("""
                INSERT INTO llm_usage_event (id, workspace_id, run_id, lease_epoch, call_state, job_type, source_type,
                    source_id, source_attempt, review_id, model_kind, input_tokens, output_tokens, cache_read_tokens,
                    cache_write_tokens, pricing_state, funding_source, cost_usd, usage_provenance,
                    measurement_verification, started_at, occurred_at)
                SELECT gen_random_uuid(), j.workspace_id, j.run_id, r.lease_epoch, 'ENDED', 'PRACTICE_REVIEW',
                    'REVIEW_JOB', j.id, r.lease_epoch - 1, j.review_id, 'CHAT', ?, ?, ?, ?, 'NO_CHARGE', 'INSTANCE', 0,
                    'PROXY', 'VERIFIED', now(), now()
                FROM review_job j JOIN agent_run r ON r.id = j.run_id WHERE j.id = ?
                """, input, output, cacheRead, cacheWrite, job.getId());
    }

    @Test
    void shouldBoundTheFinalStagedHandoffAndKeepItsMeasuredUsage() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            job.setExecutionStartedAt(Instant.now());
            jobs.saveAndFlush(job);
            measuredCall(job, 1, 0, 0, 0);
            int limit = agentRuns.capacity().reviewRetries();
            // Every retry is lost: losing the attempt after them leaves only the handoff that seals what it staged.
            for (int lost = 0; lost < limit; lost++) {
                reapLost(job);
                claimAgain(job);
            }
            reapLost(job);
            assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
            assertThat(jobs.findById(job.getId()).orElseThrow().spentAttempts()).isEqualTo(limit + 1);
            var last = claimAgain(job);
            reapLost(last);
            assertThat(jobs.findById(last.getId()).orElseThrow().getStatus())
                    .as("the handoff was lost too: the retry limit fails the review")
                    .isEqualTo(ReviewJobStatus.FAILED);
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM llm_usage_event WHERE workspace_id=? AND source_id=? AND source_attempt=?",
                            Integer.class,
                            review.workspaceId(),
                            job.getId(),
                            0))
                    .isOne();
            ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
            completion.tick();
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(value -> {
                        assertThat(value.getState()).isEqualTo(ReviewItemState.WITHHELD);
                        assertThat(value.getReason()).isEqualTo("PREPARATION_FAILED");
                    });
        }
    }

    @Test
    void shouldRecheckTheDevelopersChoiceBetweenStagingAndSealing() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            jdbc.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", review.developerId());
            assertThat(admission.sealIfComplete(review.identity())).isTrue();
            assertThat(resultIds(review)).isEmpty();
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(value -> {
                        assertThat(value.getState()).isEqualTo(ReviewItemState.WITHHELD);
                        assertThat(value.getReason()).isIn("ROLE_UNAVAILABLE", "COPY_AUTHORITY_UNAVAILABLE");
                    });
        }
    }

    @Test
    void shouldEndAStagedObservationWhenTheWorkMovesBeforeTheSeal() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            var pull = pullRequests.findById(review.pullRequestId()).orElseThrow();
            pull.setHeadRefOid("d".repeat(40));
            pullRequests.saveAndFlush(pull);
            assertThat(admission.sealIfComplete(review.identity())).isTrue();
            assertThat(results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(
                            review.workspaceId(), review.reviewId()))
                    .singleElement()
                    .satisfies(value -> {
                        assertThat(value.getEndedAt()).isNotNull();
                        assertThat(value.getEndReason()).isEqualTo(ResultEndReason.WORK_CHANGED);
                    });
        }
    }

    @Test
    void shouldNotRecreateAnErasedMembershipDuringTheSeal() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            jdbc.update(
                    "DELETE FROM review_item WHERE workspace_id=? AND review_id=? AND practice_id=? AND item_id=?",
                    review.workspaceId(),
                    review.reviewId(),
                    review.practiceId(),
                    review.item().itemId());
            assertThatThrownBy(() -> admission.sealIfComplete(review.identity()))
                    .isInstanceOf(JobPreparationException.class);
            assertThat(resultIds(review)).isEmpty();
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .isEmpty();
        }
    }

    @Test
    void shouldRefuseLateStagingAndSealingAfterTheAttemptLeaseExpires() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            RuntimeJobTestData.leaseUntil(jdbc, job, Instant.now().minusSeconds(1));
            assertThatThrownBy(() -> admission.stage(review.identity(), request(review)))
                    .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
            assertThatThrownBy(() -> admission.sealIfComplete(review.identity()))
                    .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
            assertThat(resultIds(review)).isEmpty();
            assertThat(stagingStore.staged(review.workspaceId(), review.reviewId(), job.getId()))
                    .isEmpty();
        }
    }

    @Test
    void shouldKeepCompletedStagingAndExactMeasuredSpendWhenTheWorkerIsLost() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            job.setExecutionStartedAt(Instant.now());
            jobs.saveAndFlush(job);
            measuredCall(job, 13, 7, 1200, 300);
            reapLost(job);
            var retry = jobs.findById(job.getId()).orElseThrow();
            assertThat(retry.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
            assertThat(retry.getAttempt()).isEqualTo(1);
            assertThat(stagingStore.staged(review.workspaceId(), review.reviewId(), job.getId()))
                    .singleElement()
                    .satisfies(staged -> assertThat(staged.attempt()).isZero());
            assertThat(jdbc.queryForMap(
                            "SELECT call_state,input_tokens,output_tokens,cache_read_tokens,cache_write_tokens"
                                    + " FROM llm_usage_event WHERE workspace_id=? AND source_id=? AND source_attempt=0",
                            review.workspaceId(),
                            job.getId()))
                    .containsEntry("call_state", "ENDED")
                    .containsEntry("input_tokens", 13L)
                    .containsEntry("output_tokens", 7L)
                    .containsEntry("cache_read_tokens", 1200L)
                    .containsEntry("cache_write_tokens", 300L);
            assertThat(resultIds(review)).isEmpty();
        }
    }

    /**
     * A server process that holds an attempt with a staged practice, killed with no chance to clean up. While it renews
     * its lease, the server's lease check leaves the attempt alone; once it is dead, the lease runs out and the same
     * check gives the review a new attempt, with the staged practice kept. The in-process test above calls the
     * recovery itself; this one leaves it to the production sweep, on a lease that really expires.
     *
     * <p>The killed server leases for {@link #KILLED_SERVER_LEASE} instead of the production five minutes, so the lease ends
     * within the test; the sweep and its renewal interval are the production ones.
     */
    @Test
    @Timeout(value = 8, unit = TimeUnit.MINUTES)
    void shouldKeepStagedPracticesAndReclaimTheLeaseWhenTheServerProcessIsKilled() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            UUID jobId = review.identity().jobId();
            Path request = Files.createTempFile("lost-server-request", ".json");
            Files.write(request, mapper.writeValueAsBytes(request(review)));
            var database = PostgreSQLTestContainer.application();
            var builder = new ProcessBuilder(
                            Path.of(System.getProperty("java.home"), "bin", "java")
                                    .toString(),
                            // A second application context on a CI runner beside the test's own: bound its heap.
                            "-Xmx768m",
                            "-cp",
                            System.getProperty("java.class.path"),
                            LostServer.class.getName(),
                            jobId.toString(),
                            Long.toString(review.workspaceId()),
                            review.identity().runId().toString(),
                            request.toString(),
                            Long.toString(KILLED_SERVER_LEASE.toSeconds()))
                    .redirectErrorStream(true);
            builder.environment().put("LOST_SERVER_JDBC_URL", database.jdbcUrl());
            builder.environment().put("LOST_SERVER_JDBC_USER", database.username());
            builder.environment().put("LOST_SERVER_JDBC_PASSWORD", database.password());
            Process lost = builder.start();
            Duration renewEvery = agentRuns.capacity().leaseRenewal();
            try {
                // A reader thread drains the output, so the lost server never blocks on a full pipe and a stalled
                // server
                // fails the wait instead of hanging it.
                var lines = new LinkedBlockingQueue<String>();
                Thread.ofVirtual().start(() -> {
                    try (var output =
                            new BufferedReader(new InputStreamReader(lost.getInputStream(), StandardCharsets.UTF_8))) {
                        for (String line; (line = output.readLine()) != null; ) lines.add(line);
                    } catch (IOException ended) {
                        // The server was killed.
                    }
                });
                awaitLine(lines, LostServer.STAGED, Duration.ofMinutes(3));
                awaitLine(lines, LostServer.RENEWED, Duration.ofSeconds(30));
                Instant renewedOnce = leasedUntil(jobId);
                awaitLine(lines, LostServer.RENEWED, Duration.ofSeconds(30));
                assertThat(leasedUntil(jobId))
                        .as("the server process renews its lease with the heartbeat's statement")
                        .isAfter(renewedOnce);

                // Without its renewals the lease would run out and be taken within the sweep's quiet time after a
                // start plus its one-interval cutoff; the attempt stays the lost server's for longer than both.
                Instant alive = Instant.now().plus(renewEvery.multipliedBy(2)).plusSeconds(5);
                while (Instant.now().isBefore(alive)) {
                    reaper.reap();
                    assertThat(lost.isAlive()).isTrue();
                    assertThat(jobs.findById(jobId).orElseThrow().getStatus())
                            .as("the attempt of a server that renews its lease")
                            .isEqualTo(ReviewJobStatus.RUNNING);
                    Thread.sleep(1000); // NOPMD - renews across real time
                }
            } finally {
                lost.destroyForcibly();
                assertThat(lost.waitFor(30, TimeUnit.SECONDS)).isTrue();
                Files.deleteIfExists(request);
            }

            var orphan = jobs.findById(jobId).orElseThrow();
            assertThat(orphan.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
            assertThat(RuntimeJobTestData.runState(jdbc, orphan))
                    .as("nothing in the killed process released its lease")
                    .isEqualTo("LEASED");
            assertThat(stagingStore.staged(review.workspaceId(), review.reviewId(), jobId))
                    .as("the practice the lost server staged before it died")
                    .singleElement()
                    .satisfies(staged -> assertThat(staged.attempt()).isZero());

            Instant deadline = Instant.now()
                    .plus(KILLED_SERVER_LEASE)
                    .plus(renewEvery.multipliedBy(2))
                    .plusSeconds(30);
            while (jobs.findById(jobId).orElseThrow().getStatus() == ReviewJobStatus.RUNNING
                    && Instant.now().isBefore(deadline)) {
                reaper.reap();
                Thread.sleep(1000); // NOPMD - renews across real time
            }

            var retry = jobs.findById(jobId).orElseThrow();
            assertThat(retry.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
            assertThat(retry.getAttempt()).isEqualTo(1);
            assertThat(RuntimeJobTestData.runState(jdbc, retry)).isEqualTo("QUEUED");
            assertThat(stagingStore.staged(review.workspaceId(), review.reviewId(), jobId))
                    .as("the next attempt starts with the practice already staged")
                    .singleElement()
                    .satisfies(staged -> assertThat(staged.attempt()).isZero());
            assertThat(resultIds(review)).isEmpty();
        }
    }

    private Instant leasedUntil(UUID jobId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT r.leased_until FROM review_job j JOIN agent_run r ON r.id = j.run_id WHERE j.id = ?",
                Instant.class,
                jobId));
    }

    /** The attempt's holder stopped renewing its run, and the reaper takes it back. */
    private void reapLost(ReviewJob job) {
        RuntimeJobTestData.leaseUntil(jdbc, job, Instant.now().minusSeconds(1));
        reaper.reap();
    }

    /** Claims the requeued job again, as the next claim of its run does. */
    private ReviewJob claimAgain(ReviewJob job) {
        var queued = jobs.findById(job.getId()).orElseThrow();
        assertThat(queued.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        ReviewJobFixtures.withStatus(queued, ReviewJobStatus.RUNNING);
        return RuntimeJobTestData.save(transactions, jdbc, jobs, queued);
    }

    /** Takes the lost server's output lines until one holds {@code marker}; fails on its failure line or the deadline. */
    private static void awaitLine(BlockingQueue<String> lines, String marker, Duration within)
            throws InterruptedException {
        Instant deadline = Instant.now().plus(within);
        while (Instant.now().isBefore(deadline)) {
            String line = lines.poll(1, TimeUnit.SECONDS);
            if (line == null) continue;
            if (line.contains(marker)) return;
            if (line.startsWith(LostServer.FAILED)) throw new AssertionError(line);
        }
        throw new AssertionError("The lost server process did not print " + marker + " within " + within);
    }

    /**
     * A server process with agent jobs on, on the test's database, without a cluster. It stages one practice for the
     * claimed attempt through its admission service, then renews the attempt's lease with the heartbeat's statement until
     * it is killed. It does not run the review: no sandbox starts. The test profile keeps its schedules and startup sync
     * off, so the test's own server does all the recovery.
     */
    public static final class LostServer {
        static final String STAGED = "LOST-SERVER STAGED";
        static final String RENEWED = "LOST-SERVER RENEWED";
        static final String FAILED = "LOST-SERVER FAILED";

        public static void main(String[] args) throws Exception {
            UUID jobId = UUID.fromString(args[0]);
            long workspaceId = Long.parseLong(args[1]);
            UUID runId = UUID.fromString(args[2]);
            byte[] request = Files.readAllBytes(Path.of(args[3]));
            long leaseSeconds = Long.parseLong(args[4]);
            var configuration = BootstrapUtils.resolveTestContextBootstrapper(AgentRuntimeWithoutCluster.class)
                    .buildMergedContextConfiguration();
            new WebApplicationContextRunner()
                    .withInitializer(application -> {
                        var conversion = new ApplicationConversionService();
                        application.getEnvironment().setConversionService(conversion);
                        application.getBeanFactory().setConversionService(conversion);
                    })
                    .withInitializer(new ConfigDataApplicationContextInitializer())
                    .withInitializer(application -> configuration
                            .getContextCustomizers()
                            .forEach(customizer -> customizer.customizeContext(application, configuration)))
                    .withUserConfiguration(Application.class)
                    .withPropertyValues(
                            "spring.profiles.active=test",
                            "spring.config.import=classpath:application-test.yml",
                            "spring.main.lazy-initialization=false",
                            "spring.liquibase.enabled=false",
                            "spring.datasource.url=" + System.getenv("LOST_SERVER_JDBC_URL"),
                            "spring.datasource.username=" + System.getenv("LOST_SERVER_JDBC_USER"),
                            "spring.datasource.password=" + System.getenv("LOST_SERVER_JDBC_PASSWORD"),
                            "spring.datasource.hikari.maximum-pool-size=4",
                            "hephaestus.runtime.server.enabled=true",
                            "hephaestus.agent.enabled=true",
                            "hephaestus.sandbox.kubernetes.namespace=lost-server-sandboxes",
                            "server.port=0",
                            "management.server.port=0")
                    .run(application -> {
                        try {
                            var roles = RuntimeRole.enabled(application.getEnvironment());
                            if (!roles.equals(List.of(RuntimeRole.SERVER))
                                    || application
                                            .getBeansOfType(ReviewSandboxRuns.class)
                                            .isEmpty()) {
                                System.out.println(FAILED + " not a server with agent jobs: " + roles);
                                return;
                            }
                            var identity = new ResultAdmissionService.AdmissionIdentity(jobId, workspaceId, 0, runId);
                            application
                                    .getBean(ResultAdmissionService.class)
                                    .stage(
                                            identity,
                                            application
                                                    .getBean(JsonMapper.class)
                                                    .readValue(request, AdmissionRequestDTO.class));
                            System.out.println(STAGED);
                            var transactions =
                                    new TransactionTemplate(application.getBean(PlatformTransactionManager.class));
                            var runs = application.getBean(AgentRuns.class);
                            var fence = new AgentRunFence(runId, workspaceId, ReviewRunKind.epoch(0));
                            var jdbc = application.getBean(JdbcTemplate.class);
                            while (true) {
                                // The renewal of the executor that holds the run, on a lease short enough to expire
                                // within the test once the process is killed.
                                Boolean renewed = transactions.execute(
                                        status -> runs.renew(fence).isPresent()
                                                && jdbc.update(
                                                                "UPDATE agent_run SET leased_until = clock_timestamp()"
                                                                        + " + make_interval(secs => ?) WHERE id = ?",
                                                                leaseSeconds,
                                                                runId)
                                                        == 1);
                                if (!Boolean.TRUE.equals(renewed)) {
                                    System.out.println(FAILED + " lease lost");
                                    return;
                                }
                                System.out.println(RENEWED);
                                Thread.sleep(500); // NOPMD - the child process renews its lease at this interval
                            }
                        } catch (Exception failed) {
                            System.out.println(FAILED + " " + failed);
                        } finally {
                            System.out.flush();
                        }
                    });
        }
    }

    @Test
    void shouldRejectASealBeforeEveryPracticeHasEndedAndRejectAnotherWorkspace() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            assertThatThrownBy(() -> compositionAdmissions.admit(
                            review.identity(),
                            new SealResultsRequestDTO(
                                    3, review.reviewId(), review.identity().jobId(), 0),
                            () -> {}))
                    .isInstanceOf(AdmissionConflictException.class);
            assertThatThrownBy(() -> admission.stage(
                            new ResultAdmissionService.AdmissionIdentity(
                                    review.identity().jobId(),
                                    review.workspaceId() + 1000000,
                                    0,
                                    review.identity().runId()),
                            request(review)))
                    .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
            assertThat(stagingStore.staged(
                            review.workspaceId() + 1000000,
                            review.reviewId(),
                            review.identity().jobId()))
                    .isEmpty();
            assertThat(resultIds(review)).isEmpty();
        }
    }

    @Test
    void shouldWriteOneResultSetWhenTwoSealRequestsRace() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            admission.stage(review.identity(), request(review));
            var request = new SealResultsRequestDTO(
                    3, review.reviewId(), review.identity().jobId(), 0);
            try (var workers = Executors.newFixedThreadPool(2)) {
                var first = workers.submit(() -> compositionAdmissions.admit(review.identity(), request, () -> {}));
                var second = workers.submit(() -> compositionAdmissions.admit(review.identity(), request, () -> {}));
                var left = first.get(30, TimeUnit.SECONDS);
                var right = second.get(30, TimeUnit.SECONDS);
                assertThat(left.admitted())
                        .extracting(AdmittedResultDTO::resultId)
                        .containsExactlyElementsOf(right.admitted().stream()
                                .map(AdmittedResultDTO::resultId)
                                .toList());
            }
            assertThat(resultIds(review)).hasSize(1);
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM problem WHERE workspace_id=? AND result_id IN"
                                    + " (SELECT id FROM result WHERE workspace_id=? AND review_id=?)",
                            Long.class,
                            review.workspaceId(),
                            review.workspaceId(),
                            review.reviewId()))
                    .isEqualTo(1L);
        }
    }

    @Test
    void shouldRefuseAdmissionWithoutWritingAResultWhenTheRequestNamesAnotherAttempt() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var request = request(review);
            var otherReview = new AdmissionRequestDTO(
                    3, UUID.randomUUID(), review.identity().jobId(), 0, request.results(), List.of(), null);
            var otherJob = new AdmissionRequestDTO(
                    3, review.reviewId(), UUID.randomUUID(), 0, request.results(), List.of(), null);
            var otherAttempt = new AdmissionRequestDTO(
                    3, review.reviewId(), review.identity().jobId(), 1, request.results(), List.of(), null);

            for (var mismatched : List.of(otherReview, otherJob, otherAttempt))
                assertThatThrownBy(() -> admitStaged(review.identity(), mismatched))
                        .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);

            assertThat(resultIds(review)).isEmpty();
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(member -> {
                        assertThat(member.getState()).isEqualTo(ReviewItemState.LISTED);
                        assertThat(member.getResultId()).isNull();
                    });
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            assertThat(job.getAdmissionDigest()).isNull();
            assertThat(job.getAdmissionAttempt()).isNull();
        }
    }

    @Test
    void shouldWithholdTheResultWithoutWritingItWhenItSaysTheRepositoryLacksSomethingWithoutACheckoutToSearch() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            // The work's checkout could not be captured, so no search can show what the repository lacks.
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            var capture = (ObjectNode) Objects.requireNonNull(job.getCapture());
            EvidenceSnapshotFixtures.unavailable(
                    capture, EvidenceSnapshotFixtures.availableSource(capture, "scm.repository.tree", null));
            job.setCapture(capture);
            jobs.saveAndFlush(job);

            var response = admitStaged(
                    review.identity(),
                    request(
                            review,
                            "The export handler drops the failure cause, and nothing else in the code base"
                                    + " handles it"));

            assertThat(response.admitted()).isEmpty();
            assertThat(response.withheld()).singleElement().satisfies(withheld -> {
                assertThat(withheld.practiceSlug()).isEqualTo(review.practiceSlug());
                assertThat(withheld.reason()).isEqualTo("source_unavailable");
            });
            assertThat(resultIds(review)).isEmpty();
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(member -> {
                        assertThat(member.getState()).isEqualTo(ReviewItemState.WITHHELD);
                        assertThat(member.getReason()).isEqualTo("source_unavailable");
                        assertThat(member.getResultId()).isNull();
                    });
        }
    }

    /**
     * A Not met that names a practice's question says that the work lacks what the question asks for. It holds only on a
     * capture that read the whole source: content the capture left out could hold the answer (AGENTS.md § 1).
     */
    @ParameterizedTest(name = "capture left part of the source out: {0}")
    @ValueSource(booleans = {false, true})
    void shouldAdmitTheNotMetOfAQuestionOnlyWhenItsCaptureReadTheWholeSource(boolean leftPartOut) {
        var question = "Does the pull request say what the export does with the failure cause?";
        var definition = DefinitionTestFixtures.withQuestions(
                DefinitionTestFixtures.definition(), List.of(new PracticeQuestion("keeps-cause", question)));
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, definition)) {
            if (leftPartOut) {
                var job = jobs.findById(review.identity().jobId()).orElseThrow();
                var capture = (ObjectNode) Objects.requireNonNull(job.getCapture());
                // The capture of the pull request left out content that it names, which could hold the answer.
                var core = (ObjectNode)
                        capture.withObject("manifest").withArray("sources").get(0);
                var state = core.withObject("state").put("completeness", "PARTIAL");
                state.putArray("limitations").add("NOT_CAPTURED");
                job.setCapture(capture);
                jobs.saveAndFlush(job);
            }

            var response = admitStaged(review.identity(), questionRequest(review, question));

            if (!leftPartOut) {
                assertThat(response.withheld()).isEmpty();
                assertThat(response.admitted())
                        .singleElement()
                        .satisfies(row -> assertThat(row.practiceSlug()).isEqualTo(review.practiceSlug()));
                assertThat(resultIds(review)).hasSize(1);
                return;
            }
            assertThat(response.admitted()).isEmpty();
            assertThat(response.withheld()).singleElement().satisfies(withheld -> {
                assertThat(withheld.practiceSlug()).isEqualTo(review.practiceSlug());
                assertThat(withheld.reason()).isEqualTo("source_unavailable");
            });
            assertThat(resultIds(review)).isEmpty();
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(member -> {
                        assertThat(member.getState()).isEqualTo(ReviewItemState.WITHHELD);
                        assertThat(member.getReason()).isEqualTo("source_unavailable");
                        assertThat(member.getResultId()).isNull();
                    });
        }
    }

    /** A quote that the capture does not hold supports no outcome, so nothing of that practice can reach the work. */
    @Test
    void shouldWithholdAQuoteThatTheCaptureDoesNotHoldAndAdmitOnlyTheValidSibling() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var sibling = sibling(review, "quoted-sibling", DefinitionTestFixtures.definition());
            var valid = request(review).results().getFirst();
            var misquoted = valid.candidate().deepCopy();
            ((ObjectNode) misquoted.path("problems").path(0).path("citations").path(0))
                    .put("quote", "The handler ignores every failed export.");
            var request = new AdmissionRequestDTO(
                    3,
                    review.reviewId(),
                    review.identity().jobId(),
                    review.identity().attempt(),
                    List.of(
                            new SubmittedResultDTO(
                                    valid.practiceSlug(),
                                    valid.itemId(),
                                    valid.itemVersion(),
                                    misquoted,
                                    valid.readReceipts()),
                            new SubmittedResultDTO(
                                    sibling.getSlug(),
                                    valid.itemId(),
                                    valid.itemVersion(),
                                    valid.candidate(),
                                    valid.readReceipts())),
                    List.of(),
                    null);

            var response = admitStaged(review.identity(), request);

            assertThat(response.withheld()).singleElement().satisfies(withheld -> {
                assertThat(withheld.practiceSlug()).isEqualTo(review.practiceSlug());
                assertThat(withheld.reason()).isEqualTo("quote_unverified");
            });
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(member -> {
                        assertThat(member.getState()).isEqualTo(ReviewItemState.WITHHELD);
                        assertThat(member.getReason()).isEqualTo("quote_unverified");
                        assertThat(member.getResultId()).isNull();
                    });
            var admitted = results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(
                    review.workspaceId(), review.reviewId());
            assertThat(admitted).extracting(Result::getPracticeId).containsExactly(sibling.getId());
        }
    }

    @Test
    void shouldWithholdAnUndeclaredSourceAndAdmitOnlyTheValidSibling() {
        var d = DefinitionTestFixtures.definition();
        var definition = new PracticeDefinition(
                d.name(),
                d.reviewOn(),
                d.appliesWhen(),
                d.about(),
                new PracticeReads(
                        "3.1.0",
                        List.of(new PracticeReadSource(new SourceKind("scm.pull-request.diff"), ReadNeed.REQUIRED))),
                d.reviewedBy(),
                d.criteria(),
                d.script(),
                d.scan(),
                d.lineNotes(),
                d.guidance(),
                null);
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, definition)) {
            var sibling = sibling(review, "declared-sibling", d);
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            var original = request(review);
            var sent = original.results().getFirst();
            var request = new AdmissionRequestDTO(
                    3,
                    review.reviewId(),
                    job.getId(),
                    0,
                    List.of(
                            sent,
                            new SubmittedResultDTO(
                                    sibling.getSlug(),
                                    sent.itemId(),
                                    sent.itemVersion(),
                                    sent.candidate(),
                                    sent.readReceipts())),
                    List.of(),
                    null);

            var response = admitStaged(review.identity(), request);

            assertThat(response.withheld()).singleElement().satisfies(row -> {
                assertThat(row.practiceSlug()).isEqualTo(review.practiceSlug());
                assertThat(row.reason()).isEqualTo("undeclared_source_cited");
            });
            assertThat(response.admitted())
                    .singleElement()
                    .satisfies(row -> assertThat(row.practiceSlug()).isEqualTo(sibling.getSlug()));
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(row -> {
                        assertThat(row.getState()).isEqualTo(ReviewItemState.WITHHELD);
                        assertThat(row.getReason()).isEqualTo("undeclared_source_cited");
                        assertThat(row.getResultId()).isNull();
                    });
            var result = results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(
                    review.workspaceId(), review.reviewId());
            assertThat(result)
                    .singleElement()
                    .satisfies(row -> assertThat(row.getPracticeId()).isEqualTo(sibling.getId()));
            assertThat(problems.findByWorkspaceIdAndResultIdOrderByPositionAsc(
                            review.workspaceId(), result.getFirst().getId()))
                    .hasSize(1);
        }
    }

    private ClaimedReview claimedReview(FeedbackMode mode) {
        return claimedReview(mode, DefinitionTestFixtures.definition());
    }

    private ClaimedReview claimedReview(FeedbackMode mode, PracticeDefinition definition) {
        return claimedReview(mode, definition, List.of(), false);
    }

    private ClaimedReview claimedReview(FeedbackMode mode, PracticeDefinition definition, boolean withCheckout) {
        return claimedReview(mode, definition, List.of(), withCheckout);
    }

    private ClaimedReview claimedReview(
            FeedbackMode mode,
            PracticeDefinition definition,
            List<PersonCopyIdentity> alsoCopied,
            boolean withCheckout) {
        var scenario = data.scenario(definition);
        var workspace = scenario.workspace();
        // A workspace with no stored default posts no work copy, and an override cannot widen that, so the
        // scenario stores an Automatic default with work copies on and lets the practice override pick the mode.
        jdbc.update(
                "UPDATE workspace SET practice_default_feedback_mode='AUTOMATIC', work_copy_enabled=true WHERE id=?",
                workspace.getId());
        jdbc.update(
                "UPDATE practice SET feedback_mode=? WHERE workspace_id=? AND id=?",
                mode.name(),
                workspace.getId(),
                scenario.practice().getId());

        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        long authorNativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        User author = users.save(TestUserFactory.createUser(authorNativeId, "author-" + authorNativeId, provider));
        var identity = new Identity();
        identity.setAccount(scenario.account());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(Long.toString(authorNativeId));
        identities.saveAndFlush(identity);
        long installation = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        // A token connection: the provider reads its stored token instead of minting one from GitHub.
        var connection = new Connection(
                workspace,
                IntegrationKind.GITHUB,
                null,
                new ConnectionConfig.GitHubPatConfig("delivery-contract", null, Set.of()));
        connection.setCredentials(new BearerToken("contract-token-" + installation, null), credentials);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        connections.saveAndFlush(connection);
        var now = Instant.now();
        var repository = new Repository();
        repository.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        repository.setProvider(provider);
        repository.setName("work-" + installation);
        repository.setNameWithOwner("delivery-contract/work-" + installation);
        repository.setHtmlUrl("https://github.com/" + repository.getNameWithOwner());
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setPushedAt(now);
        repository.setCreatedAt(now);
        repository.setUpdatedAt(now);
        repository = repositories.saveAndFlush(repository);
        var monitor = WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId());
        monitors.saveAndFlush(monitor);
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProvider(provider);
        pull.setRepository(repository);
        pull.setNumber(17);
        pull.setTitle("Retry the invoice export");
        pull.setBody(QUOTE);
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(author);
        pull.setHtmlUrl(repository.getHtmlUrl() + "/pull/17");
        pull.setCreatedAt(now);
        pull.setUpdatedAt(now);
        pull.setHeadRefOid("a".repeat(40));
        pull.setBaseRefOid("b".repeat(40));
        pull.setHeadRefName("export-retry");
        pull.setBaseRefName("main");
        pull = pullRequests.saveAndFlush(pull);
        github.head(repository.getNameWithOwner(), pull.getNumber(), pull.getHeadRefOid());
        var parent = new Item();
        parent.setWorkspaceId(workspace.getId());
        parent.setKind(ScmItemEvents.REPOSITORY);
        parent.setSourceId(repository.getId());
        parent.setCreatedAt(now);
        parent = items.saveAndFlush(parent);
        var pullItem = new Item();
        pullItem.setWorkspaceId(workspace.getId());
        pullItem.setKind(ScmItemEvents.PULL_REQUEST);
        pullItem.setParentId(parent.getId());
        pullItem.setSourceId(pull.getId());
        pullItem.setCreatedAt(now);
        pullItem = items.saveAndFlush(pullItem);
        var item = new ItemRef(
                workspace.getId(),
                pullItem.getId(),
                pullItem.getKind(),
                pullItem.getSourceId(),
                pullItem.getParentId(),
                null);
        var reviewed = new ReviewIntegrationData.Scenario(workspace, scenario.account(), scenario.practice(), pullItem);
        return claim(
                new ClaimedWork(
                        reviewed,
                        item,
                        provider,
                        authorNativeId,
                        Objects.requireNonNull(pull.getId()),
                        repository.getNameWithOwner(),
                        pull.getNumber()),
                alsoCopied,
                withCheckout);
    }

    /** A new review of the work, claimed with its own job and capture, as another review of the same item is. */
    private ClaimedReview claim(ClaimedWork work, List<PersonCopyIdentity> alsoCopied, boolean withCheckout) {
        var now = Instant.now();
        var reviewed = work.reviewed();
        var workspace = reviewed.workspace();
        var item = work.item();
        var provider = work.provider();
        long authorNativeId = work.authorNativeId();
        var version = itemSource.currentVersion(item).orElseThrow();
        long developerId = Objects.requireNonNull(reviewed.account().getId());
        var pending = admissions.pending(reviewed, now, developerId, version.value());
        jdbc.update(
                "UPDATE review SET base_version=? WHERE workspace_id=? AND id=?",
                version.baseVersion(),
                workspace.getId(),
                pending.review().getId());
        var job = jobs.findById(pending.jobId()).orElseThrow();
        byte[] record = ("# Retry the invoice export\n\n" + QUOTE + "\n").getBytes(StandardCharsets.UTF_8);
        files.beginPersonCapture(job);
        recorder.recordIdentity(
                new PersonCopyIdentity("GITHUB", provider.getServerUrl(), Long.toString(authorNativeId), null));
        alsoCopied.forEach(recorder::recordIdentity);
        var captured = capture(record);
        var capturedFiles = new TreeMap<String, byte[]>();
        capturedFiles.put(RECORD, record);
        if (withCheckout) addRepositoryCapture(captured, capturedFiles);
        capturedFiles.put(SandboxLayout.MANIFEST_PATH, mapper.writeValueAsBytes(captured.path("manifest")));
        var inputs = files.prepare(job, new PreparedEvidence(capturedFiles, null), null);
        job.setCapture(captured);
        job.setConfigSnapshot(new ConfigSnapshot(
                        ConfigSnapshot.SCHEMA_VERSION,
                        new FrozenModel(
                                LlmApiProtocol.OPENAI_COMPLETIONS,
                                "https://model.example",
                                "contract-model",
                                null,
                                null,
                                null,
                                null,
                                DataHandlingTier.UNDECLARED,
                                null,
                                null,
                                false),
                        200_000,
                        4_000,
                        600)
                .toJson(mapper));
        jobs.saveAndFlush(job);
        return new ClaimedReview(
                new ResultAdmissionService.AdmissionIdentity(job.getId(), workspace.getId(), 0, job.getRunId()),
                pending.review().getId(),
                reviewed.practice().getId(),
                reviewed.practice().getSlug(),
                item,
                version.value(),
                developerId,
                work.pullRequestId(),
                work.repository(),
                work.pullRequestNumber(),
                inputs,
                pending,
                work);
    }

    /** The work that a claimed review reviews, so that a later review can claim the same work. */
    private record ClaimedWork(
            ReviewIntegrationData.Scenario reviewed,
            ItemRef item,
            IdentityProvider provider,
            long authorNativeId,
            long pullRequestId,
            String repository,
            int pullRequestNumber) {}

    /* What the worker's capture recorded: the pull request record, staged and citable as one text. */
    private ObjectNode capture(byte[] record) {
        String sha256 = ProvenanceDigest.sha256Hex(record);
        var capture = EvidenceSnapshotFixtures.snapshot(mapper);
        var source = EvidenceSnapshotFixtures.availableSource(capture, "scm.pull-request.core", null);
        EvidenceSnapshotFixtures.file(capture, source, RECORD, sha256).put("bytes", record.length);
        capture.withObject("manifest")
                .withArray("citableTexts")
                .addObject()
                .put("source", "scm.pull-request.core")
                .put("path", RECORD)
                .put("side", "NEW")
                .putNull("commit")
                .put("stagedPath", RECORD)
                .put("sha256", sha256);
        return capture;
    }

    private void addRepositoryCapture(ObjectNode capture, Map<String, byte[]> files) {
        String head = "a".repeat(40);
        String base = "b".repeat(40);
        var source = EvidenceSnapshotFixtures.availableSource(capture, TREE_SOURCE, head + ":" + base);
        EvidenceSnapshotFixtures.file(capture, source, TREE_HEAD, "0".repeat(64));
        EvidenceSnapshotFixtures.file(
                capture, source, SandboxLayout.REPO_MOUNT_RELATIVE + ".git/hephaestus-captured-refs", "1".repeat(64));
        byte[] change = mapper.writeValueAsBytes(mapper.createObjectNode()
                .put("base_sha", base)
                .put("head_sha", head)
                .put("diff", """
                    diff --git a/%1$s b/%1$s
                    new file mode 100644
                    --- /dev/null
                    +++ b/%1$s
                    @@ -0,0 +1,2 @@
                    +Export handler
                    +%2$s
                    """.formatted(TREE_FILE, QUOTE)));
        var diff = EvidenceSnapshotFixtures.availableSource(capture, "scm.pull-request.diff", base + ":" + head);
        EvidenceSnapshotFixtures.file(capture, diff, CHANGE_RECORD, ProvenanceDigest.sha256Hex(change))
                .put("bytes", change.length);
        files.put(CHANGE_RECORD, change);
        var texts = capture.withObject("manifest").withArray("citableTexts");
        Map.of(TREE_FILE, "Export handler\n" + QUOTE + "\n", UNCITED_FILE, "Uncited checkout text\n")
                .forEach((path, text) -> {
                    var stagedPath = SandboxLayout.REPO_MOUNT_RELATIVE + path;
                    var bytes = text.getBytes(StandardCharsets.UTF_8);
                    files.put(stagedPath, bytes);
                    texts.addObject()
                            .put("source", TREE_SOURCE)
                            .put("path", path)
                            .put("side", "NEW")
                            .put("commit", head)
                            .put("stagedPath", stagedPath)
                            .put("sha256", ProvenanceDigest.sha256Hex(bytes));
                });
    }

    private AdmissionResponseDTO admitStaged(
            ResultAdmissionService.AdmissionIdentity identity, AdmissionRequestDTO request) {
        for (var result : request.results())
            admission.stage(
                    identity,
                    new AdmissionRequestDTO(
                            3,
                            request.reviewId(),
                            request.jobId(),
                            request.attempt(),
                            List.of(result),
                            List.of(),
                            null));
        for (var nonResult : request.nonResults())
            admission.stage(
                    identity,
                    new AdmissionRequestDTO(
                            3,
                            request.reviewId(),
                            request.jobId(),
                            request.attempt(),
                            List.of(),
                            List.of(nonResult),
                            null));
        return compositionAdmissions.admit(
                identity,
                new SealResultsRequestDTO(3, request.reviewId(), request.jobId(), request.attempt()),
                () -> {});
    }

    /** A second practice of the same review whose feedback is sent automatically. */
    private Practice sibling(ClaimedReview review, String slug, PracticeDefinition definition) {
        var scenario = review.pending().scenario();
        var sibling = versions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                slug,
                scenario.item().getKind(),
                definition,
                null,
                1,
                review.developerId()));
        jdbc.update(
                "UPDATE practice SET feedback_mode='AUTOMATIC' WHERE workspace_id=? AND id=?",
                review.workspaceId(),
                sibling.getId());
        admissions.assigned(review.pending(), sibling);
        return sibling;
    }

    private AdmissionRequestDTO request(ClaimedReview review) {
        return request(review, "The export handler drops the failure cause");
    }

    private AdmissionRequestDTO request(ClaimedReview review, String summary) {
        var candidate = mapper.readTree("""
            {"outcome":"NOT_MET","summary":"%s",
             "explanation":"The pull request says its new export handler returns without the failure cause, so an operator cannot trace a failed export.",
             "citations":[],
             "problems":[{"key":"failure-cause-dropped","severity":"MAJOR","summary":"The failure cause is dropped",
               "explanation":"The new handler catches the export failure and returns without it.",
               "citations":[{"sourceKind":"scm.pull-request.core","sourcePath":"%s","path":"%s",
                 "startLine":3,"endLine":3,"quote":"%s"}],
               "basis":{"type":"introduced","head":0,"explanation":"This pull request adds the handler."},
               "nextStep":"Rethrow the failure with its cause, or record the export as failed."}],
             "evidence":{},
             "coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """.formatted(summary, RECORD, RECORD, QUOTE));
        return new AdmissionRequestDTO(
                3,
                review.reviewId(),
                review.identity().jobId(),
                review.identity().attempt(),
                List.of(new SubmittedResultDTO(
                        review.practiceSlug(),
                        Long.toString(review.item().itemId()),
                        review.itemVersion(),
                        candidate,
                        List.of())),
                List.of(),
                null);
    }

    /** The Not met that the runtime derives from a no to {@code question}: the question is the duty it names. */
    private AdmissionRequestDTO questionRequest(ClaimedReview review, String question) {
        var candidate = mapper.readTree("""
            {"outcome":"NOT_MET","summary":"The pull request says the handler returns without the failure cause",
             "explanation":"%1$s no: The pull request says the handler returns without the failure cause",
             "citations":[],
             "problems":[{"key":"keeps-cause","severity":"MINOR",
               "summary":"The pull request says the handler returns without the failure cause",
               "explanation":"The pull request says the handler returns without the failure cause",
               "citations":[{"sourceKind":"scm.pull-request.core","sourcePath":"%2$s","path":"%2$s",
                 "startLine":3,"endLine":3,"quote":"%3$s"}],
               "basis":{"type":"duty","criterionQuote":"%1$s","event":0,
                 "explanation":"The pull request says the handler returns without the failure cause"},
               "nextStep":"Say that the export keeps the failure cause, or what it records instead."}],
             "evidence":{},
             "coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """.formatted(question, RECORD, QUOTE));
        return new AdmissionRequestDTO(
                3,
                review.reviewId(),
                review.identity().jobId(),
                review.identity().attempt(),
                List.of(new SubmittedResultDTO(
                        review.practiceSlug(),
                        Long.toString(review.item().itemId()),
                        review.itemVersion(),
                        candidate,
                        List.of())),
                List.of(),
                null);
    }

    /** A result that is met: an obvious pass, with nothing for the work place to say. */
    private AdmissionRequestDTO passRequest(ClaimedReview review) {
        var candidate = mapper.readTree("""
            {"outcome":"MET","summary":"The export handler keeps the failure cause",
             "explanation":"The pull request says its new export handler keeps the failure cause.",
             "citations":[{"sourceKind":"scm.pull-request.core","sourcePath":"%s","path":"%s",
               "startLine":3,"endLine":3,"quote":"%s"}],
             "evidence":{},
             "coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """.formatted(RECORD, RECORD, QUOTE));
        return new AdmissionRequestDTO(
                3,
                review.reviewId(),
                review.identity().jobId(),
                review.identity().attempt(),
                List.of(new SubmittedResultDTO(
                        review.practiceSlug(),
                        Long.toString(review.item().itemId()),
                        review.itemVersion(),
                        candidate,
                        List.of())),
                List.of(),
                null);
    }

    private List<UUID> resultIds(ClaimedReview review) {
        return results
                .findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(review.workspaceId(), review.reviewId())
                .stream()
                .map(Result::getId)
                .toList();
    }

    private void silence(boolean engaged) {
        var current = settings.get();
        if (current.isSilentModeEngaged() != engaged)
            settings.updateSilentMode(
                    engaged,
                    engaged ? "restored after the delivery contract test" : null,
                    null,
                    EntityTagPrecondition.parse("\"" + current.getVersion() + "\""));
    }

    private record ClaimedReview(
            ResultAdmissionService.AdmissionIdentity identity,
            UUID reviewId,
            long practiceId,
            String practiceSlug,
            ItemRef item,
            String itemVersion,
            long developerId,
            long pullRequestId,
            String repository,
            int pullRequestNumber,
            PreparedJobInputs inputs,
            ReviewAdmissionData.Pending pending,
            ClaimedWork work)
            implements AutoCloseable {
        long workspaceId() {
            return identity.workspaceId();
        }

        @Override
        public void close() {
            inputs.close();
        }
    }

    private UUID earlierFeedback(ClaimedReview review, UUID result, UUID problem) {
        var earlier = AnsweredProblemsIntegrationTest.copyEarlier(jdbc, review.reviewId(), result, problem);
        return deliveredFeedback(review, earlier.review(), earlier.result(), earlier.problem());
    }

    private UUID deliveredFeedback(ClaimedReview review, UUID priorReview, UUID result, UUID problem) {
        var prior = feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(review.workspaceId())
                .reviewId(priorReview)
                .itemId(review.item().itemId())
                .developerId(review.developerId())
                .destination(FeedbackDestination.CONVERSATION)
                .state(FeedbackState.DELIVERED)
                .body("Review an earlier failure.")
                .createdAt(Instant.now().minusSeconds(60))
                .deliveredAt(Instant.now().minusSeconds(60))
                .build());
        basis.saveAndFlush(FeedbackBasis.builder()
                .id(FeedbackIds.basis(prior.getId(), result, problem))
                .workspaceId(review.workspaceId())
                .feedbackId(prior.getId())
                .resultId(result)
                .problemId(problem)
                .developerId(review.developerId())
                .ordinal(0)
                .build());
        return prior.getId();
    }
}
