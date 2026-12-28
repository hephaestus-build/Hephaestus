package de.tum.cit.aet.hephaestus.reviews.job;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.practice.ReviewEngineBuild;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunReaper;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.runtime.AgentResult;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.SandboxTestLimits;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.SandboxResult;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnection;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.config.RunModelPortFixtures;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.aimodels.proxy.LlmCallPermitsTestFixtures;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.handler.AdmittedResultProjectionService;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.mentor.handler.FeedbackCompositionService;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewCompositionContinuation;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionContext;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedFeedback;
import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.answers.ReviewInputFiles;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmittedResultFixtures;
import de.tum.cit.aet.hephaestus.reviews.handler.DefaultReviewExecutionHandler;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practice.PracticePiAdapter;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultProofMapper;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewEngines;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Verifies orphan recovery, retry fencing, and claim eligibility against PostgreSQL. */
@DisplayName("Orphan recovery over PostgreSQL Integration")
class AgentOrphanRecoveryIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private RunModelUsage modelUsage;

    private static final SandboxResult TIMED_OUT =
            new SandboxResult(124, Map.of(), "stopped", true, Duration.ofMinutes(15));

    @Autowired
    private ReviewJobCompletionService completion;

    @Autowired
    private PracticeVersionService runtimePracticeVersions;

    @Autowired
    private AgentRunReaper reaper;

    @Autowired
    private ReviewRunKind reviewRuns;

    @Autowired
    private AgentRunAuthority authority;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ReviewStart reviewStart;

    @Autowired
    private AgentRuns agentRuns;

    @Autowired
    private ReviewJobLifecycleService lifecycle;

    @Autowired
    private PersonDataRegistry personData;

    /** The jobs each test worker holds, by the worker's name. */
    private final Map<String, List<UUID>> owned = new HashMap<>();

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private ReviewJobRepository jobRepository;

    @Autowired
    private ReviewRuntimeRepository runtimeRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceModelAssignmentRepository modelAssignmentRepository;

    @Autowired
    private LlmConnectionRepository connectionRepository;

    @Autowired
    private LlmModelRepository modelRepository;

    @Autowired
    private LlmModelPriceRepository priceRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private PracticeRepository practiceRepository;

    @Autowired
    private PracticeVersionRepository practiceVersionRepository;

    @Autowired
    private ResultRepository practiceResultRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private IdentityProviderRepository identityProviderRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewCompositionContinuation continuation;

    @Autowired
    private ReviewCompositionBasisRepository compositionBasisRepository;

    @Autowired
    private CompositionAdmissions admissions;

    @Autowired
    private ReviewService reviews;

    @Autowired
    private ReviewMethodVerifier methods;

    @Autowired
    private AccountRepository privateAccounts;

    @Autowired
    private IdentityRepository privateIdentities;

    @Autowired
    private MembershipRepository privateMemberships;

    @Autowired
    private ProblemRepository privateProblems;

    @Autowired
    private ResultProofMapper privateProof;

    @Autowired
    private FeedbackCompositionService privateComposition;

    @Autowired
    private ConnectionRepository privateConnections;

    @Autowired
    private RepositoryRepository privateRepositories;

    @Autowired
    private RepositoryToMonitorRepository privateMonitors;

    @Autowired
    private PullRequestRepository privatePullRequests;

    @Autowired
    private ItemRepository privateItems;

    @Autowired
    private ScmItemService privateItemSource;

    @Autowired
    private ScmItemSourceAccess privateSourceAccess;

    private Workspace workspace;
    private LlmModel instanceModel;
    private Practice practice;
    private User developer;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        workspace = TestEntities.activeWorkspace("orphan-recovery-ws");
        workspace.getFeatures().setPracticesEnabled(true);
        workspace = WorkspaceTestFixtures.saveWithSettings(workspaceRepository, jdbc, workspace);

        LlmConnection connection = connectionRepository.save(LlmCatalogTestFixtures.connection("orphan-recovery"));
        instanceModel =
                modelRepository.save(LlmCatalogTestFixtures.model(connection, "orphan-recovery-model", "test-model"));

        LlmModelPrice price = new LlmModelPrice();
        price.setModel(instanceModel);
        price.setPricingMode(PricingMode.NO_CHARGE);
        price.setNote("Integration-test model has no per-token charge");
        price.setEffectiveFrom(Instant.now().minusSeconds(60));
        priceRepository.save(price);

        WorkspaceModelAssignment binding = new WorkspaceModelAssignment();
        binding.setWorkspaceId(workspace.getId());
        binding.setPurpose(ModelPurpose.PRACTICE_REVIEW);
        binding.setEnabled(true);
        binding.setInstanceModel(instanceModel);
        modelAssignmentRepository.save(binding);

        practice = runtimePracticeVersions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "orphan-recovery-practice",
                new ItemKind("scm.pull_request"),
                // About no role, so that an assignment of it can also name nobody.
                DefinitionTestFixtures.withAbout(
                        DefinitionTestFixtures.definition(
                                new ItemKind("scm.pull_request"),
                                "Orphan recovery practice",
                                "The first definition",
                                null),
                        null),
                null,
                0,
                null));
        practice.setFeedbackMode(FeedbackMode.AUTOMATIC);
        IdentityProvider provider = identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> identityProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        developer = userRepository.save(TestUserFactory.createUser(100L, "developer", provider));
    }

    @Test
    @DisplayName("a dead worker's RUNNING job is requeued (attempt++) and becomes claimable again")
    void orphanRecoveryRequeuesAndBecomesClaimable() {
        UUID jobId = runningJobOwnedBy("dead-replica", Instant.now().minus(Duration.ofMinutes(5)), 0);
        expireLeasesOf("dead-replica");

        reaper.reap();

        ReviewJob requeued = jobRepository.findById(jobId).orElseThrow();
        assertThat(requeued.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.runState(jdbc, requeued)).isEqualTo("QUEUED");
        assertThat(requeued.getAttempt())
                .as("a job that waits keeps the number of its last attempt")
                .isZero();
        assertThat(RuntimeJobTestData.nextAttempt(jdbc, requeued)).isEqualTo(1);
        assertThat(RuntimeJobTestData.spent(jdbc, requeued)).isEqualTo(1);

        fastForwardAvailableAt(jobId);

        assertThat(eligibleForClaim(jobId)).isTrue();
    }

    @Test
    @DisplayName("a direct claim attempt made WHILE still backed off does not succeed")
    void claimAttemptWhileStillBackedOffDoesNotSucceed() {
        UUID jobId = runningJobOwnedBy("dead-replica-5", Instant.now().minus(Duration.ofMinutes(5)), 0);
        expireLeasesOf("dead-replica-5");

        reaper.reap();

        ReviewJob requeued = jobRepository.findById(jobId).orElseThrow();
        assertThat(requeued.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.availableAt(jdbc, requeued))
                .as("the backoff-computed available_at is still in the future")
                .isAfter(Instant.now());

        assertThat(eligibleForClaim(jobId)).isFalse();
        ReviewJob stillQueued = jobRepository.findById(jobId).orElseThrow();
        assertThat(stillQueued.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
    }

    @Test
    @DisplayName("a job whose available_at is in the future is not offered as a poll candidate")
    void jobWithFutureAvailableAtIsNotClaimed() {
        UUID jobId = runningJobOwnedBy("dead-replica-4", Instant.now().minus(Duration.ofMinutes(5)), 0);
        expireLeasesOf("dead-replica-4");

        reaper.reap();

        // The requeue's backoff puts available_at far enough out that this is not a race with the clock.
        ReviewJob requeued = jobRepository.findById(jobId).orElseThrow();
        assertThat(requeued.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.availableAt(jdbc, requeued)).isAfter(Instant.now());

        assertThat(eligibleForClaim(jobId))
                .as("a not-yet-eligible QUEUED job must not be offered to a claim")
                .isFalse();
    }

    @Test
    @DisplayName("an orphan already at the retry cap is failed, not requeued again")
    void orphanPastRetryCapIsFailedNotRequeued() {
        UUID jobId = runningJobOwnedBy("dead-replica-2", Instant.now().minus(Duration.ofMinutes(5)), 5);
        expireLeasesOf("dead-replica-2");

        reaper.reap();

        ReviewJob failed = jobRepository.findById(jobId).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(failed.getErrorMessage()).contains("retry limit is reached");
        assertThat(RuntimeJobTestData.runState(jdbc, failed)).isEqualTo("ENDED");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCancelAReviewWithErasedInputsWhenItsRunExpires(boolean beforeClaim) {
        String worker = "erased-input-review";
        UUID jobId = beforeClaim
                ? jobWithRun(worker, null, 0, null, ReviewJobStatus.QUEUED, ReviewOrigin.REQUEST)
                : runningJobOwnedBy(worker, Instant.now(), 5);
        UUID runId = runOf(jobId);
        if (beforeClaim) {
            jdbc.update("UPDATE agent_run SET deadline=now()-interval '1 second' WHERE id=?", runId);
        } else {
            expireLeasesOf(worker);
        }
        jdbc.update("UPDATE review_job SET capture=jsonb_build_object('inputsErased', true) WHERE id=?", jobId);

        reaper.reap();

        ReviewJob stopped = jobRepository.findById(jobId).orElseThrow();
        assertThat(stopped.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(stopped.getCancellationReason()).isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
        assertThat(stopped.getErrorMessage()).isNull();
        assertThat(RuntimeJobTestData.runState(jdbc, stopped)).isEqualTo("ENDED");
        assertThat(jdbc.queryForObject("SELECT stop_reason FROM agent_run WHERE id=?", String.class, runId))
                .isEqualTo(AgentRunStopReason.CANCELLED.name());
    }

    @Test
    @DisplayName("a requeue is fenced on the epoch — a stale caller cannot steal a job a later claim took")
    void requeueOrphanDoesNotStealAJobReclaimedBySomeoneElse() {
        UUID jobId = runningJobOwnedBy("dead-replica", Instant.now(), 0);
        var stale = RuntimeJobTestData.fence(jdbc, jobRepository.findById(jobId).orElseThrow());
        claimAgainAfterLoss(jobId);

        Boolean requeued = transactionTemplate.execute(
                s -> reviewRuns.requeue(jobId, stale, AgentRuns.Charge.SPEND, Duration.ZERO, null));

        assertThat(requeued)
                .as("the stale caller's epoch no longer holds the run")
                .isFalse();
        ReviewJob untouched = jobRepository.findById(jobId).orElseThrow();
        assertThat(untouched.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
        assertThat(RuntimeJobTestData.fence(jdbc, untouched).epoch()).isEqualTo(stale.epoch() + 1);
        assertThat(untouched.getAttempt()).isEqualTo(1);
    }

    @Test
    @DisplayName(
            "an orphan whose results were admitted and whose review retained no inputs is handed on with them kept,"
                    + " after its practice changed")
    void shouldHandOnALostAdmittedReviewThatRetainedNoInputsWithItsResultsKept() {
        UUID jobId = runningJobOwnedBy("dead-replica-6", Instant.now().minus(Duration.ofMinutes(5)), 0);
        Result observed = admitWithResult(jobId);
        changePracticeDefinition();
        expireLeasesOf("dead-replica-6");
        ReviewJob before = jobRepository.findById(jobId).orElseThrow();

        reaper.reap();

        // The next attempt measures nothing: it withholds each destination still open, so no retry fails the review.
        ReviewJob failed = jobRepository.findById(jobId).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.nextAttempt(jdbc, failed)).isEqualTo(1);
        assertThat(ResultAdmissionService.isAdmitted(failed)).isTrue();
        assertThat(failed.getInput()).isEqualTo(before.getInput());
        assertThat(failed.getCapture()).isEqualTo(before.getCapture());
        Result kept = practiceResultRepository.findById(observed.getId()).orElseThrow();
        assertThat(kept.getReviewId()).isEqualTo(before.getReviewId());
        Long originalVersionId = requireNonNull(observed.getPracticeVersionId());
        assertThat(kept.getPracticeVersionId()).isEqualTo(originalVersionId);
        assertThat(practiceVersionRepository
                        .findById(originalVersionId)
                        .orElseThrow()
                        .getDefinition()
                        .path("criteria")
                        .asString())
                .isEqualTo("The first definition");
        var currentCriteria = transactionTemplate.execute(status -> practiceRepository
                .findById(practice.getId())
                .orElseThrow()
                .getCurrentVersion()
                .getDefinition()
                .path("criteria")
                .asString());
        assertThat(currentCriteria).isEqualTo("The second definition");
        assertThat(kept.getEvidence()).isEqualTo(observed.getEvidence());
    }

    @Test
    @DisplayName(
            "a lost admitted review whose original inputs are vouched for continues as one writer of its admission")
    void shouldContinueALostAdmittedReviewUnderItsOriginalAdmissionAsANewAttempt() {
        UUID jobId = runningJobOwnedBy("dead-replica-9", Instant.now().minus(Duration.ofMinutes(5)), 0);
        Result observed = admitWithResult(jobId);
        keepOriginalInputs(jobId, 0, "READY", "COMPLETE", Instant.now().plus(Duration.ofHours(1)));
        spentBeforeItWasLost(jobId, 3);
        expireLeasesOf("dead-replica-9");
        ReviewJob before = jobRepository.findById(jobId).orElseThrow();

        reaper.reap();

        ReviewJob continuing = jobRepository.findById(jobId).orElseThrow();
        assertThat(continuing.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.nextAttempt(jdbc, continuing)).isEqualTo(1);
        // The admission and the evidence it was verified against are the original attempt's, untouched.
        assertThat(continuing.getInput()).isEqualTo(before.getInput());
        assertThat(continuing.getCapture()).isEqualTo(before.getCapture());
        assertThat(ResultAdmissionService.isAdmitted(continuing)).isTrue();
        assertThat(ResultAdmissionService.citationAttempt(continuing)).isZero();
        assertThat(practiceResultRepository.findById(observed.getId())).isPresent();
        // The lost claim's open calls are settled as its own; the new attempt starts from nothing.
        assertThat(usageCalls(jobId))
                .containsExactly("SETTLED:UNVERIFIABLE", "SETTLED:UNVERIFIABLE", "SETTLED:UNVERIFIABLE");
        // The lost worker's own attempt is gone: its requeue matches nothing now.
        Boolean staleRequeue = transactionTemplate.execute(s -> reviewRuns.requeue(
                jobId, requireNonNull(lostFence.get(jobId)), AgentRuns.Charge.SPEND, Duration.ZERO, null));
        assertThat(staleRequeue).isFalse();
        fastForwardAvailableAt(jobId);
        assertThat(eligibleForClaim(jobId)).isTrue();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
            strings = {
                "erased receipt",
                "receipt not indexing its copies",
                "expired inputs",
                "inputs from another admission",
                "suppressed person"
            })
    @DisplayName(
            "a lost admitted review whose original inputs cannot be continued is handed on, and its next attempt decides"
                    + " what to withhold")
    void shouldHandOnTheLostAdmittedReviewWhenItsOriginalInputsCannotBeContinued(String why) {
        UUID jobId = runningJobOwnedBy("dead-replica-10", Instant.now().minus(Duration.ofMinutes(5)), 0);
        admitWithResult(jobId);
        Instant fresh = Instant.now().plus(Duration.ofHours(1));
        switch (why) {
            case "erased receipt" -> keepOriginalInputs(jobId, 0, "ERASED", "COMPLETE", fresh);
            case "suppressed person" -> {
                keepOriginalInputs(jobId, 0, "READY", "COMPLETE", fresh);
                jdbc.update(
                        "INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind) VALUES"
                                + " (?,?,?,'','ERASED')",
                        UUID.randomUUID(),
                        developer.getProviderId(),
                        "100");
            }
            case "receipt not indexing its copies" -> keepOriginalInputs(jobId, 0, "READY", "UNKNOWN", fresh);
            case "expired inputs" ->
                keepOriginalInputs(jobId, 0, "READY", "COMPLETE", Instant.now().minusSeconds(1));
            case "inputs from another admission" -> {
                keepOriginalInputs(jobId, 0, "READY", "COMPLETE", fresh);
                jdbc.update(
                        "UPDATE review_composition_basis SET admission_digest = ? WHERE job_id = ?",
                        "another-admission-digest",
                        jobId);
            }
            default -> throw new IllegalArgumentException("Unknown recovery case: " + why);
        }
        spentBeforeItWasLost(jobId, 2);
        expireLeasesOf("dead-replica-10");

        reaper.reap();

        ReviewJob handedOn = jobRepository.findById(jobId).orElseThrow();
        assertThat(handedOn.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.nextAttempt(jdbc, handedOn)).isEqualTo(1);
        assertThat(ResultAdmissionService.isAdmitted(handedOn)).isTrue();
        assertThat(usageCalls(jobId)).containsExactly("SETTLED:UNVERIFIABLE", "SETTLED:UNVERIFIABLE");
    }

    @Test
    @DisplayName("an admitted review lost at the retry limit gets one more attempt, which only withholds what is open")
    void shouldHandOnceMoreAnAdmittedReviewLostAtTheRetryLimit() {
        UUID jobId = runningJobOwnedBy("dead-replica-11", Instant.now().minus(Duration.ofMinutes(5)), 5);
        admitWithResult(jobId);
        expireLeasesOf("dead-replica-11");

        reaper.reap();

        ReviewJob closing = jobRepository.findById(jobId).orElseThrow();
        assertThat(closing.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.nextAttempt(jdbc, closing)).isEqualTo(6);
        assertThat(ResultAdmissionService.isAdmitted(closing)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {6, 7})
    @DisplayName("an admitted review lost after the retry limit gets further attempts that only withhold what is open")
    void shouldHandOnAnAdmittedReviewWhoseWithholdingAttemptIsLost(int attempt) {
        UUID jobId = runningJobOwnedBy("dead-replica-13", Instant.now().minus(Duration.ofMinutes(5)), attempt);
        admitWithResult(jobId);
        expireLeasesOf("dead-replica-13");

        reaper.reap();

        ReviewJob closing = jobRepository.findById(jobId).orElseThrow();
        assertThat(closing.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.nextAttempt(jdbc, closing)).isEqualTo(attempt + 1);
    }

    @Test
    @DisplayName("a review whose access narrows before it admits stops at its next source read, cancelled for it")
    void shouldCancelAReviewWhoseAccessNarrowedBeforeItMeasured() {
        UUID jobId = runningJobOwnedBy("narrowed-before", Instant.now(), 0);
        // A sandbox reads only once its attempt's execution started; the claim bound the review's items to its job.
        UUID reviewId = jobRepository.findById(jobId).orElseThrow().getReviewId();
        jdbc.update(
                "UPDATE review_job SET execution_started_at = now(), output = '{\"rawOutput\": \"{}\"}',"
                        + " measured_status = 'FAILED', measured_error = 'An earlier error.' WHERE id = ?",
                jobId);
        jdbc.update("UPDATE review_item SET job_id=? WHERE review_id=?", jobId, reviewId);
        AgentRunFence fence =
                RuntimeJobTestData.fence(jdbc, jobRepository.findById(jobId).orElseThrow());
        UUID colleaguesJob = runningJobOwnedBy("narrowed-colleague", Instant.now(), 0);
        long reviewed = reviewedPerson(jobId);
        long colleague = reviewedPerson(colleaguesJob);
        jdbc.update("UPDATE membership SET role = 'ADMIN' WHERE account_id = ?", colleague);
        AgentRunFence colleagues = RuntimeJobTestData.fence(
                jdbc, jobRepository.findById(colleaguesJob).orElseThrow());
        assertThatCode(() -> authority.require(fence, AuthorityBoundary.CONTEXT_READ))
                .doesNotThrowAnyException();

        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", reviewed);
        jdbc.update("UPDATE membership SET role = 'MEMBER' WHERE account_id = ?", colleague);

        assertThatThrownBy(() -> authority.require(fence, AuthorityBoundary.CONTEXT_READ))
                .isInstanceOf(AuthorityRefusedException.class);
        assertThatCode(() -> authority.require(colleagues, AuthorityBoundary.CONTEXT_READ))
                .as("the review of a colleague goes on, also when they lose a role")
                .doesNotThrowAnyException();
        // A second refusal of the same claim, as a parallel call of the runner makes, finds the job ended already.
        assertThatCode(() -> transactionTemplate.executeWithoutResult(
                        status -> reviewRuns.ended(fence.run(), fence.epoch(), AgentRunStopReason.AUTHORITY_CHANGED)))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> authority.require(fence, AuthorityBoundary.CONTEXT_READ))
                .isInstanceOf(StaleRunException.class);
        settle();

        ReviewJob ended = jobRepository.findById(jobId).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(ended.getOutcome()).isEqualTo(RefusalOutcome.AUTHORITY_CHANGED);
        assertThat(ended.getOutput()).as("the outcome replaces the report").isNull();
        assertThat(ended.getMeasuredStatus()).isNull();
        assertThat(ended.getMeasuredError()).isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT state||'/'||stop_reason FROM agent_run WHERE id=?", String.class, fence.runId()))
                .isEqualTo("ENDED/AUTHORITY_CHANGED");
        assertThat(jdbc.queryForObject(
                        "SELECT status||'/'||stop_reason FROM review WHERE id=?", String.class, ended.getReviewId()))
                .isEqualTo("CANCELLED/AUTHORITY_CHANGED");
        assertThat(jdbc.queryForList(
                        "SELECT state||'/'||reason FROM review_item WHERE review_id=?", String.class, reviewId))
                .as("each practice is carried, so a follow-up measures it under the new access")
                .containsOnly("WITHHELD/NOT_RUN");
    }

    @Test
    @DisplayName(
            "an admitted review whose workspace turns practices off before it composes keeps its results and closes as partial")
    void shouldKeepTheResultsOfAnAdmittedReviewWhenItsWorkspaceTurnsPracticesOff() {
        UUID jobId = runningJobOwnedBy("narrowed-admitted", Instant.now(), 0);
        Result observed = admitWithResult(jobId);
        AgentRunFence fence =
                RuntimeJobTestData.fence(jdbc, jobRepository.findById(jobId).orElseThrow());
        reviewedPerson(jobId);
        assertThatCode(() -> authority.require(fence, AuthorityBoundary.CONTEXT_READ))
                .doesNotThrowAnyException();

        jdbc.update("UPDATE workspace SET practices_enabled = false WHERE id = ?", workspace.getId());

        assertThatThrownBy(() -> authority.require(fence, AuthorityBoundary.CONTEXT_READ))
                .isInstanceOf(AuthorityRefusedException.class);
        settle();

        ReviewJob ended = jobRepository.findById(jobId).orElseThrow();
        assertThat(practiceResultRepository.findById(observed.getId())).isPresent();
        assertThat(jdbc.queryForObject(
                        "SELECT status||'/'||stop_reason FROM review WHERE id=?", String.class, ended.getReviewId()))
                .isEqualTo("PARTIAL/PRACTICES_DISABLED");
    }

    /**
     * Every cause that ends the running review of a person's work, with what the review records. {@code change} takes the
     * workspace and the person. Only an admin's switch has a reason of its own: the review of a person has
     * other readers, and a cause that lies with the person is theirs to tell.
     */
    private enum EndsAReview {
        PRACTICES_OFF("UPDATE workspace SET practices_enabled = false WHERE id = %1$d"),
        PAUSED("UPDATE workspace SET status = 'SUSPENDED' WHERE id = %1$d"),
        CLOSING("UPDATE workspace SET status = 'SUSPENDED', closing_at = now() WHERE id = %1$d"),
        WORKSPACE_REMOVED("UPDATE workspace SET status = 'PURGED' WHERE id = %1$d"),
        LEFT("UPDATE membership SET left_at = now() WHERE workspace_id = %1$d AND account_id = %2$d"),
        MEMBERSHIP_REMOVED("DELETE FROM membership WHERE workspace_id = %1$d AND account_id = %2$d"),
        LEFT_AND_CAME_BACK("UPDATE membership SET left_at = now() WHERE workspace_id = %1$d AND account_id = %2$d"),
        CHOSE_NO_AI("UPDATE account SET ai_choice = 'NO_AI', ai_choice_at = now() WHERE id = %2$d"),
        BLOCKED("UPDATE account SET status = 'BLOCKED' WHERE id = %2$d"),
        BEING_REMOVED("UPDATE account SET status = 'DELETING' WHERE id = %2$d");

        private final String change;

        EndsAReview(String change) {
            this.change = change;
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = EndsAReview.class,
            names = {"LEFT", "CHOSE_NO_AI"})
    void shouldRecheckTheDeveloperOfATrialWhileItRuns(EndsAReview cause) {
        UUID jobId = jobWithRun("trial-owner", Instant.now(), 0, null, ReviewJobStatus.RUNNING, ReviewOrigin.TRIAL);
        var job = jobRepository.findById(jobId).orElseThrow();
        jdbc.update("UPDATE review_item SET job_id = ? WHERE review_id = ?", jobId, job.getReviewId());
        long person = reviewedPerson(jobId);
        var fence = RuntimeJobTestData.fence(jdbc, job);
        assertThatCode(() -> authority.require(fence, AuthorityBoundary.CONTEXT_READ))
                .doesNotThrowAnyException();

        jdbc.update(cause.change.formatted(workspace.getId(), person));

        assertThatThrownBy(() -> authority.require(fence, AuthorityBoundary.CONTEXT_READ))
                .isInstanceOf(AuthorityRefusedException.class);
    }

    @ParameterizedTest
    @EnumSource
    void shouldEndAReviewWithAReasonAndASentenceThatAreTrueForItsCause(EndsAReview cause) {
        UUID jobId = runningJobOwnedBy("cause-" + cause, Instant.now(), 0);
        jdbc.update(
                "UPDATE review_item SET job_id = ? WHERE review_id = ?",
                jobId,
                jobRepository.findById(jobId).orElseThrow().getReviewId());
        long person = reviewedPerson(jobId);
        AgentRunFence fence =
                RuntimeJobTestData.fence(jdbc, jobRepository.findById(jobId).orElseThrow());
        assertThatCode(() -> authority.require(fence, AuthorityBoundary.CONTEXT_READ))
                .doesNotThrowAnyException();

        jdbc.update(cause.change.formatted(workspace.getId(), person));
        if (cause == EndsAReview.LEFT_AND_CAME_BACK)
            jdbc.update("UPDATE membership SET left_at = NULL WHERE account_id = ?", person);

        assertThatThrownBy(() -> authority.require(fence, AuthorityBoundary.CONTEXT_READ))
                .isInstanceOf(AuthorityRefusedException.class);
        settle();

        boolean practicesOff = cause == EndsAReview.PRACTICES_OFF;
        ReviewJob ended = jobRepository.findById(jobId).orElseThrow();
        assertThat(ended.getErrorMessage())
                .isEqualTo(
                        practicesOff
                                ? "Practice reviews were turned off while the review ran, so it stopped."
                                : "Something changed while the review ran, so it stopped.");
        assertThat(jdbc.queryForObject(
                        "SELECT status||'/'||stop_reason FROM review WHERE id=?", String.class, ended.getReviewId()))
                .isEqualTo(practicesOff ? "CANCELLED/PRACTICES_DISABLED" : "CANCELLED/AUTHORITY_CHANGED");
    }

    /** The workspace's rule on team work names no person, so the job may say it. */
    @Test
    void shouldStoreThatTheTeamMentorIsOffWhenARunIsRefusedForIt() {
        UUID jobId = runningJobOwnedBy("team-ai-off", Instant.now(), 0);
        ReviewJob running = jobRepository.findById(jobId).orElseThrow();
        var run = new AgentRunRef(requireNonNull(running.getRunId()), workspace.getId());

        transactionTemplate.executeWithoutResult(status -> {
            reviewRuns.refused(run, running.getAttempt(), ServingAnswer.EndReason.TEAM_AI_OFF);
            RuntimeJobTestData.agree(jdbc, jobId);
        });

        ReviewJob refused = jobRepository.findById(jobId).orElseThrow();
        assertThat(refused.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(refused.getOutcome()).isEqualTo(RefusalOutcome.TEAM_AI_NOT_PERMITTED);
    }

    /**
     * One settlement pass. A pass holds its scheduler lock for at least a second, so the lock that an earlier pass of
     * this or another class left is released first: otherwise this pass would settle nothing.
     */
    private void settle() {
        ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
        completion.tick();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLetAReviewGoOnWhenAMemberLeavesWhomItIsNotAbout(boolean aboutAPerson) {
        UUID jobId = runningJobOwnedBy("colleague-left", Instant.now(), 0);
        if (aboutAPerson) reviewedPerson(jobId);
        long colleague = member();
        AgentRunFence fence =
                RuntimeJobTestData.fence(jdbc, jobRepository.findById(jobId).orElseThrow());

        leave(colleague);

        assertThatCode(() -> authority.require(fence, AuthorityBoundary.CONTEXT_READ))
                .doesNotThrowAnyException();
        assertThat(jobRepository.findById(jobId).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldEndAReviewAboutTwoPeopleWhenEitherOfThemLeftAndCameBack(boolean first) {
        UUID jobId = runningJobOwnedBy("two-people", Instant.now(), 0);
        withPrivateRecoverySibling(jobId);
        long one = reviewedPerson(jobId);
        long other = member();
        jdbc.update(
                "UPDATE review_item SET detail = jsonb_build_object('developerId', ?::bigint)"
                        + " WHERE review_id = ? AND practice_id <> ?",
                other,
                jobRepository.findById(jobId).orElseThrow().getReviewId(),
                practice.getId());
        AgentRunFence fence =
                RuntimeJobTestData.fence(jdbc, jobRepository.findById(jobId).orElseThrow());
        assertThatCode(() -> authority.require(fence, AuthorityBoundary.CONTEXT_READ))
                .doesNotThrowAnyException();

        leaveAndComeBack(first ? one : other);

        assertThatThrownBy(() -> authority.require(fence, AuthorityBoundary.CONTEXT_READ))
                .isInstanceOf(AuthorityRefusedException.class);
    }

    /** The assignments of a private review name nobody, so only its request tells for whom it runs. */
    @Test
    void shouldEndAPrivateReviewWhenTheMemberWhoAskedLeftAndCameBackButNotWhenAColleagueLeaves() {
        UUID jobId = runningJobOwnedBy("private-review", Instant.now(), 0);
        long requester = member();
        // A private review runs only on a model that its requester chose.
        jdbc.update("UPDATE account SET ai_choice='CLOUD', ai_choice_at=now() WHERE id=?", requester);
        long colleague = member();
        privateReview(jobId, requester);
        AgentRunFence fence =
                RuntimeJobTestData.fence(jdbc, jobRepository.findById(jobId).orElseThrow());

        leave(colleague);
        assertThatCode(() -> authority.require(fence, AuthorityBoundary.MODEL_DISPATCH))
                .doesNotThrowAnyException();

        leaveAndComeBack(requester);
        assertThatThrownBy(() -> authority.require(fence, AuthorityBoundary.MODEL_DISPATCH))
                .isInstanceOf(AuthorityRefusedException.class);
    }

    @Test
    void shouldEndAPrivateReviewWhenAnErasureRemovedTheMemberWhoAsked() {
        UUID jobId = runningJobOwnedBy("private-review-erased", Instant.now(), 0);
        privateReview(jobId, null);
        AgentRunFence fence =
                RuntimeJobTestData.fence(jdbc, jobRepository.findById(jobId).orElseThrow());

        assertThatThrownBy(() -> authority.require(fence, AuthorityBoundary.MODEL_DISPATCH))
                .isInstanceOf(AuthorityRefusedException.class);
    }

    /** Makes the job's review a private one of {@code requester}; null as an erasure leaves it. */
    private void privateReview(UUID jobId, @Nullable Long requester) {
        transactionTemplate.executeWithoutResult(status -> {
            // The audience of a review never changes and only an erasure removes its requester, so the guards refuse
            // this fixture write.
            jdbc.execute("SET LOCAL session_replication_role = replica");
            jdbc.update(
                    "UPDATE review SET audience = 'PERSONAL', version_kind = 'SUBMITTED_VERSION', requested_by_id = ?"
                            + " WHERE id = ?",
                    requester,
                    jobRepository.findById(jobId).orElseThrow().getReviewId());
        });
    }

    @Test
    void shouldEndACompositionWhenItsPersonLeftAndCameBackButNotWhenAColleagueLeaves() {
        UUID jobId = runningJobOwnedBy("composition", Instant.now(), 0);
        admitWithResult(jobId);
        long person = reviewedPerson(jobId);
        long colleague = member();
        keepOriginalInputs(jobId, 0, "READY", "COMPLETE", Instant.now().plus(Duration.ofHours(1)));
        ReviewJob measured = jobRepository.findById(jobId).orElseThrow();
        assertThat(results()
                        .measured(
                                jobId, measured, RuntimeJobTestData.fence(jdbc, measured), 0, TIMED_OUT, Instant.now()))
                .isNull();
        ReviewJob composing = jobRepository.findById(jobId).orElseThrow();
        String subject = requireNonNull(jdbc.queryForObject(
                "SELECT concurrency_key FROM agent_run WHERE id=?", String.class, composing.getRunId()));
        var claims = reviewClaims();
        AgentRunFence fence = requireNonNull(transactionTemplate.execute(status -> {
            var lease = agentRuns.claimSubject(workspace.getId(), subject, Set.of(AgentRunKind.REVIEW_COMPOSE));
            return claims.claimLeased(lease.orElseThrow().fence()).orElseThrow().fence();
        }));

        leave(colleague);
        assertThatCode(() -> authority.require(fence, AuthorityBoundary.MODEL_DISPATCH))
                .doesNotThrowAnyException();

        leaveAndComeBack(person);
        assertThatThrownBy(() -> authority.require(fence, AuthorityBoundary.MODEL_DISPATCH))
                .isInstanceOf(AuthorityRefusedException.class);
        assertThat(RuntimeJobTestData.runState(jdbc, composing)).isEqualTo("ENDED");
    }

    /** Makes the job's review one of the work of a new member. */
    private long reviewedPerson(UUID jobId) {
        long account = member();
        jdbc.update(
                "UPDATE review_item SET detail = coalesce(detail, '{}') || jsonb_build_object('developerId', ?::bigint)"
                        + " WHERE review_id = ?",
                account,
                jobRepository.findById(jobId).orElseThrow().getReviewId());
        return account;
    }

    private long member() {
        long account = requireNonNull(
                jdbc.queryForObject("INSERT INTO account (display_name) VALUES ('Member') RETURNING id", Long.class));
        jdbc.update(
                "INSERT INTO membership (workspace_id, account_id, role) VALUES (?, ?, 'MEMBER')",
                workspace.getId(),
                account);
        return account;
    }

    private void leave(long account) {
        jdbc.update(
                "UPDATE membership SET left_at = now() WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                account);
    }

    private void leaveAndComeBack(long account) {
        leave(account);
        jdbc.update(
                "UPDATE membership SET left_at = NULL WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                account);
    }

    @Test
    @DisplayName("an admitted review whose every attempt is lost closes as partial with its own reason, results kept")
    void shouldCloseAnAdmittedReviewAsPartialWhenEveryAttemptIsLost() {
        UUID jobId = runningJobOwnedBy("dead-replica-12", Instant.now().minus(Duration.ofMinutes(5)), 8);
        Result observed = admitWithResult(jobId);
        expireLeasesOf("dead-replica-12");
        var unrecorded = meterRegistry.counter(
                AgentMetrics.AGENT_JOB_COMPOSITION_STOPPED, "cause", "retries_exhausted", "outcome", "unrecorded");
        double unrecordedBefore = unrecorded.count();

        reaper.reap();
        settle();

        ReviewJob ended = jobRepository.findById(jobId).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(unrecorded.count() - unrecordedBefore).isEqualTo(1);
        assertThat(practiceResultRepository.findById(observed.getId())).isPresent();
        assertThat(jdbc.queryForObject(
                        "SELECT status||'/'||stop_reason FROM review WHERE id=?", String.class, ended.getReviewId()))
                .isEqualTo("PARTIAL/COMPOSITION_UNCONFIRMED");
    }

    /** The seal of such a producer is the review's last step, so no destination was due after it (#5551). */
    @ParameterizedTest
    @EnumSource(value = FeedbackProducer.class, names = "LEGACY", mode = EnumSource.Mode.EXCLUDE)
    void shouldCompleteAReviewThatLosesItsRunAfterASealThatComposesNothing(FeedbackProducer producer) {
        UUID jobId = runningJobOwnedBy("dead-replica-13", Instant.now().minus(Duration.ofMinutes(5)), 8);
        Result observed = admitWithResult(jobId);
        jdbc.update("UPDATE review_job SET feedback_producer=? WHERE id=?", producer.name(), jobId);
        expireLeasesOf("dead-replica-13");
        var unrecorded = meterRegistry.counter(
                AgentMetrics.AGENT_JOB_COMPOSITION_STOPPED, "cause", "retries_exhausted", "outcome", "unrecorded");
        double unrecordedBefore = unrecorded.count();

        reaper.reap();
        settle();

        ReviewJob ended = jobRepository.findById(jobId).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ReviewJobStatus.COMPLETED);
        assertThat(RuntimeJobTestData.runState(jdbc, ended)).isEqualTo("ENDED");
        assertThat(unrecorded.count()).isEqualTo(unrecordedBefore);
        assertThat(practiceResultRepository.findById(observed.getId())).isPresent();
        assertThat(jdbc.queryForObject(
                        "SELECT status||'/'||COALESCE(stop_reason,'-') FROM review WHERE id=?",
                        String.class,
                        ended.getReviewId()))
                .isEqualTo("COMPLETE/-");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldFinishASealedTrialWhenItsNextClaimOrDeadlineEndsTheRun(boolean deadline) {
        UUID jobId = jobWithRun("trial-owner", Instant.now(), 0, null, ReviewJobStatus.RUNNING, ReviewOrigin.TRIAL);
        ReviewJob job = jobRepository.findById(jobId).orElseThrow();
        jdbc.update("UPDATE review_item SET state='TRIED',job_id=? WHERE review_id=?", jobId, job.getReviewId());
        jdbc.update("UPDATE review_job SET admission_attempt=0,admission_digest='trial' WHERE id=?", jobId);
        expireLeasesOf("trial-owner");
        reaper.reap();
        assertThat(RuntimeJobTestData.runState(jdbc, job)).isEqualTo("QUEUED");

        if (deadline) {
            jdbc.update("UPDATE agent_run SET deadline=now()-interval '1 second' WHERE id=?", job.getRunId());
            reaper.reap();
        } else {
            fastForwardAvailableAt(jobId);
            String subject = requireNonNull(jdbc.queryForObject(
                    "SELECT concurrency_key FROM agent_run WHERE id=?", String.class, job.getRunId()));
            var claims = reviewClaims();
            transactionTemplate.executeWithoutResult(status -> {
                var lease = agentRuns.claimSubject(workspace.getId(), subject, Set.of(AgentRunKind.REVIEW));
                assertThat(claims.claimLeased(lease.orElseThrow().fence())).isEmpty();
            });
        }
        settle();

        assertThat(RuntimeJobTestData.runState(jdbc, job)).isEqualTo("ENDED");
        assertThat(jobRepository.findById(jobId).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.COMPLETED);
        assertThat(jdbc.queryForObject("SELECT status FROM review WHERE id=?", String.class, job.getReviewId()))
                .isEqualTo("COMPLETE");
    }

    @Test
    @DisplayName(
            "prepared private pieces decide their practices per destination, a not-composed withholding included, and"
                    + " a replayed package stores nothing twice")
    void shouldReadPrivateProgressPerDestinationAndReplayALostReceipt() {
        TestUserFactory.ensureAccountForUser(privateAccounts, privateIdentities, developer);
        long providerId = requireNonNull(developer.getProviderId());
        long accountId = requireNonNull(privateIdentities
                .findActiveByProviderSubject(providerId, "100", null)
                .orElseThrow()
                .getAccount()
                .getId());
        var member = new Membership();
        member.setWorkspace(workspace);
        member.setId(new Membership.Id(workspace.getId(), accountId));
        member.setReviewSelected(true);
        privateMemberships.saveAndFlush(member);
        UUID jobId = runningJobOwnedBy("live-owner", Instant.now(), 0, privateRecoveryWork());
        Practice sibling = withPrivateRecoverySibling(jobId);
        pinScriptAssignments(jobId);
        Result carded = admitPrivateNegative(jobId, practice, accountId);
        Result open = admitPrivateNegative(jobId, sibling, accountId);
        acceptPublicReview(jobId);
        assertThat(reviews.start(
                        workspace.getId(),
                        jobRepository.findById(jobId).orElseThrow().getReviewId()))
                .isTrue();

        UUID card =
                preparePrivately(jobId, privateQuietDecision(FeedbackDestination.PRACTICE_PAGE, carded), carded, open);
        // The same package again, as a resumed attempt would send it after the first answer was lost.
        assertThat(preparePrivately(
                        jobId, privateQuietDecision(FeedbackDestination.PRACTICE_PAGE, carded), carded, open))
                .isEqualTo(card);
        UUID notComposed = preparePrivately(jobId, notComposed(FeedbackDestination.CONVERSATION, open), carded, open);

        var progress = admissions.privateProgress(jobRepository.findById(jobId).orElseThrow());
        // The page card closes its practice on the page only; the conversation is still open for it.
        assertThat(progress.decidedByDestination())
                .containsOnly(
                        Map.entry(FeedbackDestination.PRACTICE_PAGE, Set.of(carded.getId())),
                        Map.entry(FeedbackDestination.CONVERSATION, Set.of(open.getId())));
        assertThat(progress.practicePageDeliveries()).isZero();
        assertThat(progress.conversationDeliveries()).isZero();
        // Preparation re-decides each destination, so its own refusal may replace the composer's reason.
        assertThat(jdbc.queryForList(
                        "SELECT state FROM feedback WHERE workspace_id=? AND id IN (?,?)",
                        String.class,
                        workspace.getId(),
                        card,
                        notComposed))
                .containsExactly("WITHHELD", "WITHHELD");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM feedback WHERE workspace_id=? AND id=?",
                        Integer.class,
                        workspace.getId(),
                        card))
                .isEqualTo(1);
    }

    private UUID preparePrivately(UUID jobId, ComposedFeedback piece, Result... admitted) {
        var rows = Arrays.stream(admitted).map(privateProof::snapshot).toList();
        var accepted = requireNonNull(transactionTemplate.execute(status -> {
            ReviewJob owned = jobRepository.lockById(jobId).orElseThrow();
            var receipt = privateComposition.prepare(
                    owned,
                    new FeedbackPackage(
                            Arrays.stream(admitted).map(Result::getId).toList(),
                            List.of(piece),
                            false,
                            null,
                            null,
                            null),
                    new AdmittedResultProjectionService.Admitted(rows, Set.of(), Map.of()),
                    new FeedbackCompositionService.Read(
                            new FeedbackCompositionContext(null, null),
                            List.of(),
                            List.of(),
                            null,
                            Map.of(),
                            null,
                            null),
                    false);
            jobRepository.saveAndFlush(owned);
            return receipt;
        }));
        return accepted.pieces().stream()
                .map(PreparedFeedback::feedbackId)
                .toList()
                .getFirst();
    }

    private static ComposedFeedback notComposed(FeedbackDestination destination, Result result) {
        return new ComposedFeedback(
                destination,
                List.of(result.getId()),
                null,
                List.of(),
                FeedbackStopReason.NOT_COMPOSED,
                new FeedbackCompositionTrace(
                        List.of(),
                        List.of(new FeedbackCompositionTrace.QuietDecision(
                                List.of(new FeedbackCompositionTrace.Support(result.getId(), null)),
                                FeedbackCompositionTrace.QuietDecision.NOT_COMPOSED,
                                List.of())),
                        null,
                        result.getId()),
                null);
    }

    private static ComposedFeedback privateQuietDecision(FeedbackDestination destination, Result result) {
        return new ComposedFeedback(
                destination,
                List.of(result.getId()),
                null,
                List.of(),
                FeedbackStopReason.COMPOSER_WITHHELD,
                new FeedbackCompositionTrace(
                        List.of(),
                        List.of(new FeedbackCompositionTrace.QuietDecision(
                                List.of(new FeedbackCompositionTrace.Support(result.getId(), null)),
                                "BELOW_BAR",
                                List.of())),
                        null,
                        null),
                null);
    }

    private ItemRef privateRecoveryWork() {
        var now = Instant.now();
        var connection = new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(17L, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        privateConnections.saveAndFlush(connection);
        var repository = new Repository();
        repository.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        repository.setProviderId(developer.getProviderId());
        repository.setName("private-recovery");
        repository.setNameWithOwner("private-recovery/work");
        repository.setHtmlUrl("https://github.com/private-recovery/work");
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setPushedAt(now);
        repository.setCreatedAt(now);
        repository.setUpdatedAt(now);
        repository = privateRepositories.saveAndFlush(repository);
        var monitor = WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId());
        privateMonitors.saveAndFlush(monitor);
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProviderId(developer.getProviderId());
        pull.setRepository(repository);
        pull.setNumber(17);
        pull.setTitle("Preserve failure context");
        pull.setBody("verified quote");
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(developer);
        pull.setHtmlUrl(repository.getHtmlUrl() + "/pull/17");
        pull.setCreatedAt(now);
        pull.setUpdatedAt(now);
        pull.setHeadRefOid("a".repeat(40));
        pull.setBaseRefOid("b".repeat(40));
        pull.setHeadRefName("failure-context");
        pull.setBaseRefName("main");
        pull = privatePullRequests.saveAndFlush(pull);
        var parent = new Item();
        parent.setWorkspaceId(workspace.getId());
        parent.setKind(ScmItemEvents.REPOSITORY);
        parent.setSourceId(repository.getId());
        parent.setCreatedAt(now);
        parent = privateItems.saveAndFlush(parent);
        var item = new Item();
        item.setWorkspaceId(workspace.getId());
        item.setKind(ScmItemEvents.PULL_REQUEST);
        item.setParentId(parent.getId());
        item.setSourceId(pull.getId());
        item.setCreatedAt(now);
        item = privateItems.saveAndFlush(item);
        var ref = new ItemRef(
                workspace.getId(), item.getId(), item.getKind(), item.getSourceId(), item.getParentId(), null);
        assertThat(privateRepositories.isMonitored(workspace.getId(), repository.getId()))
                .isTrue();
        assertThat(privateSourceAccess.permits(ref, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
        return ref;
    }

    private Practice withPrivateRecoverySibling(UUID jobId) {
        Practice sibling = runtimePracticeVersions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "private-recovery-sibling",
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(
                        new ItemKind("scm.pull_request"), "Private recovery sibling", "The sibling definition", null),
                null,
                0,
                null));
        transactionTemplate.executeWithoutResult(status -> {
            ReviewJob job = jobRepository.findById(jobId).orElseThrow();
            long itemId = job.getInput().itemId();
            jdbc.update(
                    "INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status,level,method)"
                            + " SELECT review_id,workspace_id,?,?,status,level,method FROM review_practice"
                            + " WHERE review_id=? AND workspace_id=? AND practice_id=?",
                    sibling.getId(),
                    sibling.getCurrentVersion().getId(),
                    job.getReviewId(),
                    workspace.getId(),
                    practice.getId());
            jdbc.update(
                    "INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_path,item_version)"
                            + " SELECT ?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),(SELECT path FROM item WHERE id=? AND workspace_id=?),item_version FROM review WHERE workspace_id=? AND id=?",
                    job.getReviewId(),
                    workspace.getId(),
                    sibling.getId(),
                    itemId,
                    itemId,
                    workspace.getId(),
                    itemId,
                    workspace.getId(),
                    workspace.getId(),
                    job.getReviewId());
            job.setInput(new ReviewJobInput(
                    itemId,
                    List.of(
                            new ReviewAssignmentId(job.getReviewId(), practice.getId(), itemId),
                            new ReviewAssignmentId(job.getReviewId(), sibling.getId(), itemId))));
            jobRepository.saveAndFlush(job);
        });
        return sibling;
    }

    private Result admitPrivateNegative(UUID jobId, Practice about, long accountId) {
        return requireNonNull(transactionTemplate.execute(status -> {
            ReviewJob job = jobRepository.findById(jobId).orElseThrow();
            var evidence = AdmittedResultFixtures.evidence("scm.pull-request.core");
            String version = requireNonNull(jdbc.queryForObject(
                    "SELECT item_version FROM review WHERE workspace_id=? AND id=?",
                    String.class,
                    workspace.getId(),
                    job.getReviewId()));
            var workItem = privateItems
                    .findByIdAndWorkspaceId(job.getInput().itemId(), job.getWorkspaceId())
                    .orElseThrow();
            var row = practiceResultRepository.saveAndFlush(Result.builder()
                    .id(UUID.randomUUID())
                    .workspaceId(job.getWorkspaceId())
                    .reviewId(job.getReviewId())
                    .practiceId(about.getId())
                    .practiceVersionId(about.getCurrentVersion().getId())
                    .itemId(job.getInput().itemId())
                    .itemKind(workItem.getKind().value())
                    .itemPath(workItem.getPath())
                    .itemVersion(version)
                    .developerId(accountId)
                    .outcome(ResultOutcome.NOT_MET)
                    .severity(Severity.MAJOR)
                    .summary("Keep failure context")
                    .explanation("The captured event loses its failure context.")
                    .evidence(evidence)
                    .evidenceVersion((short) 1)
                    .coverage(
                            objectMapper.readTree(
                                    "{\"source\":\"host\",\"complete\":true,\"reads\":1,\"truncatedReads\":0,\"failedReads\":0,\"receipts\":[]}"))
                    .recordedAt(Instant.now())
                    .build());
            privateProblems.saveAndFlush(Problem.builder()
                    .id(UUID.randomUUID())
                    .workspaceId(job.getWorkspaceId())
                    .resultId(row.getId())
                    .position(0)
                    .severity(Severity.MAJOR)
                    .summary("Keep failure context")
                    .explanation("The captured event loses its failure context.")
                    .citations(evidence.path("citations"))
                    .basis(objectMapper
                            .createObjectNode()
                            .put("type", "introduced")
                            .put("head", 0)
                            .put("explanation", "The captured change introduces the gap."))
                    .build());
            jdbc.update(
                    "UPDATE review_item SET state='JUDGED',result_id=?,job_id=?,"
                            + " detail=jsonb_build_object('developerId',?,'admissionAttempt',0)"
                            + " WHERE workspace_id=? AND review_id=? AND practice_id=? AND item_id=?",
                    row.getId(),
                    job.getId(),
                    accountId,
                    job.getWorkspaceId(),
                    job.getReviewId(),
                    about.getId(),
                    job.getInput().itemId());
            job.setAdmissionDigest("admitted-digest");
            job.setAdmissionAttempt(0);
            job.setCapture(objectMapper
                    .createObjectNode()
                    .set("manifest", objectMapper.createObjectNode().put("contractVersion", "3.2.0")));
            jobRepository.saveAndFlush(job);
            return row;
        }));
    }

    @ParameterizedTest(name = "private piece prepared: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("a lost admitted review with an accepted public review continues whatever private piece it prepared")
    void shouldContinueALostAdmittedReviewWithAnAcceptedPublicReview(boolean privatePiece) {
        UUID jobId = runningJobOwnedBy("dead-replica-11", Instant.now().minus(Duration.ofMinutes(5)), 0);
        admitWithResult(jobId);
        acceptPublicReview(jobId);
        if (privatePiece)
            PostgreSQLTestContainer.ownerJdbc()
                    .update("UPDATE composition_record SET practice_page_prepared_at = now() WHERE job_id = ?", jobId);
        keepOriginalInputs(jobId, 0, "READY", "COMPLETE", Instant.now().plus(Duration.ofHours(1)));
        expireLeasesOf("dead-replica-11");

        reaper.reap();

        // The new attempt's admission answer says which practices the prepared pieces decide; it composes the rest.
        ReviewJob continuing = jobRepository.findById(jobId).orElseThrow();
        assertThat(continuing.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.nextAttempt(jdbc, continuing)).isEqualTo(1);
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT public_review_digest FROM composition_record WHERE job_id = ?",
                                String.class,
                                jobId))
                .isEqualTo("b".repeat(64));
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT practice_page_prepared_at IS NOT NULL FROM composition_record WHERE job_id = ?",
                                Boolean.class,
                                jobId))
                .isEqualTo(privatePiece);
    }

    @Test
    @DisplayName("a timed-out run that admitted nothing ends timed out and drops its retained inputs")
    void shouldEndATimedOutRunAsTimedOutAndDropItsRetainedInputs() {
        int attempt = 0;
        UUID jobId = runningJobOwnedBy("live-owner", Instant.now(), attempt);
        keepOriginalInputs(jobId, attempt, "READY", "COMPLETE", Instant.now().plus(Duration.ofHours(1)));
        spentBeforeItWasLost(jobId, 2);
        jdbc.update(
                "UPDATE review_job SET outcome = 'WORKSPACE_REFUSED', measured_status = 'FAILED',"
                        + " measured_error = 'An earlier error.' WHERE id = ?",
                jobId);
        ReviewJob running = jobRepository.findById(jobId).orElseThrow();

        assertThat(results()
                        .measured(jobId, running, RuntimeJobTestData.fence(jdbc, running), 0, TIMED_OUT, Instant.now()))
                .isEqualTo(ReviewJobStatus.TIMED_OUT);

        ReviewJob ended = jobRepository.findById(jobId).orElseThrow();
        assertThat(ended.getOutput()).as("the attempt's own report").isNotNull();
        assertThat(ended.getOutcome())
                .as("an earlier outcome goes with the output")
                .isNull();
        assertThat(ended.getMeasuredStatus()).isNull();
        assertThat(ended.getMeasuredError()).isNull();
        assertThat(ended.getStatus()).isEqualTo(ReviewJobStatus.TIMED_OUT);
        assertThat(ended.getAttempt()).isEqualTo(attempt);
        assertThat(ended.getErrorMessage()).isEqualTo("The container timed out.");
        assertThat(compositionBasisRepository.findByWorkspaceIdAndJobId(workspace.getId(), jobId))
                .isEmpty();
        assertThat(usageCalls(jobId))
                .as("the end of the run settles the calls it left open")
                .containsExactly("SETTLED:UNVERIFIABLE", "SETTLED:UNVERIFIABLE");
    }

    @Test
    void shouldLeaveTheJobUnlockedWhileItsCompositionHandoffWaitsForTheReview() throws Exception {
        UUID jobId = runningJobOwnedBy("handoff-owner", Instant.now(), 0);
        admitWithResult(jobId);
        keepOriginalInputs(jobId, 0, "READY", "COMPLETE", Instant.now().plus(Duration.ofHours(1)));
        ReviewJob running = jobRepository.findById(jobId).orElseThrow();
        ReviewAttemptResults results = results();
        var locked = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var holder = pool.submit(() -> transactionTemplate.executeWithoutResult(tx -> {
                jdbc.queryForObject(
                        "SELECT id FROM review WHERE id=? AND workspace_id=? FOR NO KEY UPDATE",
                        UUID.class,
                        running.getReviewId(),
                        running.getWorkspaceId());
                locked.countDown();
                awaitBlockedTransaction();
                // A reaper that holds the review must still acquire its job; the handoff waits before locking it.
                assertThat(jdbc.queryForObject(
                                "SELECT id FROM review_job WHERE id=? AND workspace_id=? FOR UPDATE NOWAIT",
                                UUID.class,
                                jobId,
                                running.getWorkspaceId()))
                        .isEqualTo(jobId);
            }));
            var handoff = pool.submit(() -> {
                assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();
                return results.measured(
                        jobId, running, RuntimeJobTestData.fence(jdbc, running), 0, TIMED_OUT, Instant.now());
            });
            holder.get(30, TimeUnit.SECONDS);
            assertThat(handoff.get(30, TimeUnit.SECONDS)).isNull();
        } finally {
            pool.shutdownNow();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        }
        ReviewJob waiting = jobRepository.findById(jobId).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(jdbc.queryForObject("SELECT kind FROM agent_run WHERE id=?", String.class, waiting.getRunId()))
                .isEqualTo("REVIEW_COMPOSE");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"public review not accepted", "expired inputs", "retry limit reached"})
    @DisplayName("a timed-out run of an admitted review hands it on, and its composition run ends it timed out")
    @ExtendWith(OutputCaptureExtension.class)
    void shouldEndAnAdmittedTimedOutReviewTimedOutWhenItsCompositionEnds(String why, CapturedOutput output) {
        int attempt = why.equals("retry limit reached") ? 5 : 0;
        UUID jobId = runningJobOwnedBy("live-owner", Instant.now(), attempt);
        admitWithResult(jobId);
        if (!why.equals("public review not accepted")) acceptPublicReview(jobId);
        keepOriginalInputs(
                jobId,
                attempt,
                "READY",
                "COMPLETE",
                why.equals("expired inputs")
                        ? Instant.now().minusSeconds(1)
                        : Instant.now().plus(Duration.ofHours(1)));
        spentBeforeItWasLost(jobId, 2);
        ReviewJob running = jobRepository.findById(jobId).orElseThrow();

        // The measuring attempt keeps what it measured and hands the review on to the run that composes it.
        assertThat(results()
                        .measured(jobId, running, RuntimeJobTestData.fence(jdbc, running), 0, TIMED_OUT, Instant.now()))
                .isNull();
        ReviewJob waiting = jobRepository.findById(jobId).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(jdbc.queryForObject("SELECT kind FROM agent_run WHERE id=?", String.class, waiting.getRunId()))
                .isEqualTo("REVIEW_COMPOSE");

        // Its composition run, as its sandbox's pull and end drive it.
        String subject = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT concurrency_key FROM agent_run WHERE id=?", String.class, waiting.getRunId()));
        var claims = reviewClaims();
        var terminal = SandboxReviewClaims.terminal(context);
        var claimed = Objects.requireNonNull(transactionTemplate.execute(status -> {
            var lease = agentRuns.claimSubject(workspace.getId(), subject, Set.of(AgentRunKind.REVIEW_COMPOSE));
            assertThat(lease).as("the composition run is due").isPresent();
            return claims.claimLeased(lease.orElseThrow().fence());
        }));
        assertThat(claimed).as("the composition run's claim starts it").isPresent();
        var fence = claimed.orElseThrow().fence();
        Boolean completed = transactionTemplate.execute(status -> terminal.completeComposed(jobId, fence));
        assertThat(completed).isTrue();

        ReviewJob ended = jobRepository.findById(jobId).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ReviewJobStatus.TIMED_OUT);
        assertThat(ended.getErrorMessage()).isEqualTo("The container timed out.");
        // A timed-out composition is never resumed, so the release after its commit removes the inputs it kept (#5491).
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(
                        () -> assertThat(compositionBasisRepository.findByWorkspaceIdAndJobId(workspace.getId(), jobId))
                                .isEmpty());
        assertThat(output).doesNotContain("Could not remove original composition inputs");
        assertThat(usageCalls(jobId)).containsExactly("SETTLED:UNVERIFIABLE", "SETTLED:UNVERIFIABLE");
    }

    /**
     * Erasure reaches a composer answer only through the job: it cancels the job, the job's cancel ends the run that the
     * job points at, and that run's trigger clears the answer. So the job must point at its composition run once the
     * measuring run handed the review on, or the answer would outlive the cancel.
     */
    @Test
    @DisplayName("cancelling a job that handed off to its composition run clears the answer that run's claim kept")
    void shouldClearTheComposerAnswerWhenTheJobThatHandedOffToItsCompositionRunIsCancelled() {
        UUID jobId = runningJobOwnedBy("cancelled-owner", Instant.now(), 0);
        admitWithResult(jobId);
        acceptPublicReview(jobId);
        keepOriginalInputs(jobId, 0, "READY", "COMPLETE", Instant.now().plus(Duration.ofHours(1)));
        ReviewJob running = jobRepository.findById(jobId).orElseThrow();
        assertThat(results()
                        .measured(jobId, running, RuntimeJobTestData.fence(jdbc, running), 0, TIMED_OUT, Instant.now()))
                .isNull();
        UUID composeRun = jobRepository.findById(jobId).orElseThrow().getRunId();
        String subject = Objects.requireNonNull(
                jdbc.queryForObject("SELECT concurrency_key FROM agent_run WHERE id=?", String.class, composeRun));
        var claims = reviewClaims();
        var claimed = Objects.requireNonNull(transactionTemplate.execute(status -> {
            var lease = agentRuns.claimSubject(workspace.getId(), subject, Set.of(AgentRunKind.REVIEW_COMPOSE));
            return claims.claimLeased(lease.orElseThrow().fence());
        }));
        AgentRunFence fence = claimed.orElseThrow().fence();
        assertThat(fence.runId()).as("the composition run holds the review").isEqualTo(composeRun);
        jdbc.update(
                "INSERT INTO composer_transcript_part (id, workspace_id, run_id, lease_epoch, kind, digest, answer)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, 'SERVED', 'conversation-1', ?)",
                workspace.getId(),
                fence.runId(),
                fence.epoch(),
                "{\"choices\":[]}".getBytes(StandardCharsets.UTF_8));

        // Erasure selects the job's transcript through the composition run, which wrote the answer, not the measuring
        // run.
        var owner = personData.stores().stream()
                .filter(store -> store.store().equals("composer_transcript_part"))
                .findFirst()
                .orElseThrow();
        var selected = owner.select(
                new PersonScope(null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(jobId)));
        assertThat(jobRepository.findById(jobId).orElseThrow().getHandedOffRunId())
                .as("the measuring run that handed the job on")
                .isNotNull()
                .isNotEqualTo(composeRun);
        assertThat(selected.rows())
                .hasSize(1)
                .extracting(row -> row.columns().get("id"))
                .containsExactlyElementsOf(jdbc.queryForList(
                        "SELECT id::text FROM composer_transcript_part WHERE run_id=?", String.class, composeRun));

        lifecycle.cancel(workspace.getId(), jobId);

        assertThat(jobRepository.findById(jobId).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(jdbc.queryForObject(
                        "SELECT answer IS NULL FROM composer_transcript_part WHERE run_id=? AND kind='SERVED'",
                        Boolean.class,
                        composeRun))
                .as("the cancelled job's composition run keeps no answer")
                .isTrue();
    }

    /**
     * The claim of a review or composition run, as the review sandbox's kind makes it, for a developer who allows AI reviews. The
     * fixture freezes no assignment rows, so the claim reads the review's one assignment from a stub.
     */
    private ReviewJobClaimService reviewClaims() {
        var policy = mock(ReviewMemberAiPolicy.class);
        SandboxReviewClaims.answering(policy, true);
        when(policy.route(any(), any()))
                .thenReturn(Optional.of(new ModelRoute(
                        requireNonNull(workspace.getId()),
                        0L,
                        UsageFundingSource.WORKSPACE,
                        DataHandlingTier.UNDECLARED,
                        ModelTarget.NONE)));
        var assignments = mock(ReviewJobAssignments.class);
        when(assignments.load(any())).thenReturn(List.of(RuntimeReviewTestData.assignment(null, null)));
        var budgets = mock(RunModelBudgets.class);
        when(budgets.verdict(anyLong(), any())).thenReturn(LlmBudgetBlockReason.NONE);
        var pools = LlmCallPermitsTestFixtures.idle();
        return new ReviewJobClaimService(
                jobRepository,
                policy,
                SandboxReviewClaims.permission(context, policy, assignments),
                mock(ReviewMethodVerifier.class),
                assignments,
                context.getBean(ReviewStart.class),
                budgets,
                RunModelPortFixtures.keepingFrozenModels(context.getBean(RunModelAdmission.class)),
                context.getBean(ReviewJobTelemetry.class),
                SandboxReviewClaims.poolAdmission(context, pools),
                agentRuns,
                reviewRuns);
    }

    /**
     * The steps after a review sandbox's result over this database, with the real recovery, continuation, usage and
     * script-run owners. The sandbox reported a hard timeout without any runner output.
     */
    private ReviewAttemptResults results() {
        var agent = mock(PracticePiAdapter.class);
        when(agent.parseResult(TIMED_OUT)).thenReturn(new AgentResult(false, Map.of()));
        var telemetry = new ReviewJobTelemetry(meterRegistry, Tracer.NOOP);
        var terminal = new ReviewJobTerminal(jobRepository, agentRuns, continuation, context);
        return new ReviewAttemptResults(
                jobRepository,
                mock(ResultAdmissionService.class),
                agent,
                new ReviewAttemptPreparation(
                        jobRepository,
                        mock(DefaultReviewExecutionHandler.class),
                        mock(ResultAdmissionService.class),
                        agent,
                        mock(AttemptTokenIssuer.class),
                        SandboxTestLimits.REVIEW,
                        transactionTemplate,
                        objectMapper,
                        telemetry,
                        context.getBean(JobEvidenceFiles.class),
                        context.getBean(AgentRunAuthority.class),
                        context.getBean(RunModelAdmission.class),
                        mock(ReviewInputFiles.class)),
                terminal,
                reviewRuns,
                context.getBean(ProviderOutages.class),
                new ReviewAttemptOutputs(
                        jobRepository,
                        terminal,
                        reviewRuns,
                        transactionTemplate,
                        objectMapper,
                        meterRegistry,
                        modelUsage),
                transactionTemplate,
                objectMapper,
                meterRegistry,
                telemetry);
    }

    @Test
    @DisplayName("a timed-out run reported by a worker that no longer owns it neither continues nor ends the job")
    void shouldLeaveATimedOutRunAloneWhenAnotherWorkerReportsIt() {
        UUID jobId = runningJobOwnedBy("live-owner", Instant.now(), 0);
        admitWithResult(jobId);
        acceptPublicReview(jobId);
        keepOriginalInputs(jobId, 0, "READY", "COMPLETE", Instant.now().plus(Duration.ofHours(1)));
        spentBeforeItWasLost(jobId, 2);
        ReviewJob running = jobRepository.findById(jobId).orElseThrow();
        // The stranger claimed this attempt once, under an epoch that a later claim has since replaced.
        var stranger = RuntimeJobTestData.fence(jdbc, running);
        claimAgainAfterLoss(jobId);
        var callsBefore = usageCalls(jobId);

        assertThat(results().measured(jobId, running, stranger, 0, TIMED_OUT, Instant.now()))
                .isNull();

        ReviewJob kept = jobRepository.findById(jobId).orElseThrow();
        assertThat(kept.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
        assertThat(kept.getAttempt()).isEqualTo(1);
        assertThat(compositionBasisRepository.findByWorkspaceIdAndJobId(workspace.getId(), jobId))
                .isPresent();
        assertThat(usageCalls(jobId)).as("a stranger settles nothing").isEqualTo(callsBefore);
    }

    @Test
    @DisplayName("a drained review runs again under a new attempt number without spending a retry")
    void shouldRequeueADrainedReviewUnderANewAttemptWithoutSpendingARetry() {
        UUID jobId = runningJobOwnedBy("live-owner", Instant.now(), 2);

        assertThat(drain(jobId)).isTrue();

        ReviewJob requeued = jobRepository.findById(jobId).orElseThrow();
        assertThat(requeued.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.nextAttempt(jdbc, requeued))
                .as("the drained attempt ran, so the next one has its own number")
                .isEqualTo(3);
        assertThat(RuntimeJobTestData.spent(jdbc, requeued))
                .as("a drain spends no retry")
                .isEqualTo(2);
        assertThat(RuntimeJobTestData.runState(jdbc, requeued)).isEqualTo("QUEUED");

        claimForReal(jobId);
        ReviewJob claimed = jobRepository.findById(jobId).orElseThrow();
        assertThat(claimed.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
        assertThat(claimed.getAttempt()).isEqualTo(3);
        assertThat(RuntimeJobTestData.spent(jdbc, claimed)).isEqualTo(2);
    }

    @Autowired
    private ReviewEngines engines;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEndTheLostReviewOfAnotherEngineAtItsNextClaimAndKeepSealedResults(boolean sealed) throws Exception {
        UUID id = runningJobOwnedBy("dead", Instant.now(), 0);
        var job = jobRepository.findById(id).orElseThrow();
        jdbc.update("UPDATE review SET status='RUNNING' WHERE id=?", job.getReviewId());
        var result = sealed ? admitWithResult(id) : null;
        if (sealed) jdbc.update("UPDATE review SET sealed_at=now() WHERE id=?", job.getReviewId());
        spentBeforeItWasLost(id, 2);
        markForSwitch();
        assertThat(engineOf(id)).isEqualTo("before-steps");
        expireLeasesOf("dead");
        reaper.reap();
        fastForwardAvailableAt(id);
        offerToDifferentEngine(id);
        assertEngineStop(id);
        settle();
        assertThat(usageCalls(id))
                .as("each call of the lost attempt counts once")
                .containsExactly("SETTLED:UNVERIFIABLE", "SETTLED:UNVERIFIABLE");
        if (result != null)
            assertThat(practiceResultRepository.findById(result.getId())).isPresent();
        assertThat(jdbc.queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM feedback WHERE workspace_id=? AND review_id=?)",
                        Boolean.class,
                        workspace.getId(),
                        job.getReviewId()))
                .isFalse();
    }

    @Test
    void shouldEndAHeldReviewOfAnotherEngineAtItsFirstClaimAndSpendNoAttempt() throws Exception {
        UUID id = queued();
        RuntimeJobTestData.hold(jdbc, jobRepository.findById(id).orElseThrow(), AgentRunHold.BUDGET);
        markForSwitch();
        assertThat(jobRepository.findById(id).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        transactionTemplate.executeWithoutResult(
                tx -> assertThat(agentRuns.releaseHolds(workspace.getId(), AgentRunHold.BUDGET))
                        .isOne());
        offerToDifferentEngine(id);
        assertEngineStop(id);
        assertThat(RuntimeJobTestData.spent(jdbc, jobRepository.findById(id).orElseThrow()))
                .isZero();
    }

    @Test
    void shouldNeverEndAReviewUnderAnotherWorkspacesBinding() throws Exception {
        UUID id = queued();
        UUID review = jobRepository.findById(id).orElseThrow().getReviewId();
        markForSwitch();
        var other = WorkspaceTestFixtures.saveWithSettings(
                workspaceRepository, jdbc, TestEntities.activeWorkspace("other-engine"));
        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(tx -> {
                    context.getBean(OwnerScope.class).ofWorkspaceJob(other.getId());
                    engines.check(workspace.getId(), review);
                }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Workspace owner scope");
        assertThat(jobRepository.findById(id).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
    }

    @Test
    void shouldEndOnlyTheOpenFeedbackOfAResumedComposition() throws Exception {
        UUID id = queued();
        UUID review = jobRepository.findById(id).orElseThrow().getReviewId();
        jdbc.update("UPDATE review SET status='COMPLETE', completed_at=now() WHERE id=?", review);
        jdbc.queryForMap(
                "SELECT * FROM public.record_review_feedback(?,?,'WORK',NULL,'OPEN',NULL,true)",
                workspace.getId(),
                review);
        markForSwitch();
        offerToDifferentEngine(id);
        assertThat(jobRepository.findById(id).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        transactionTemplate.executeWithoutResult(tx -> {
            context.getBean(OwnerScope.class).ofWorkspaceJob(workspace.getId());
            assertThat(jdbc.queryForObject("""
                SELECT r.status || '/' || f.state || '/' || f.reason FROM review r
                JOIN review_feedback f ON f.workspace_id=r.workspace_id AND f.review_id=r.id
                WHERE r.workspace_id=? AND r.id=? AND f.audience='WORK'
                """, String.class, workspace.getId(), review))
                    .isEqualTo("COMPLETE/SILENT/NOT_WRITTEN");
        });
    }

    @Test
    void shouldPinEveryPracticeOnTheFirstClaimAndGoOnAfterARequeue() {
        UUID id = queued();
        assertThat(engineOf(id)).isNull();
        claimForReal(id);
        String build = ReviewEngineBuild.CURRENT.digest();
        assertThat(engineOf(id)).isEqualTo(build);
        assertThat(jdbc.queryForList("""
                SELECT p.method->>'engineBuild' FROM review_practice p JOIN review_job j
                    ON j.workspace_id=p.workspace_id AND j.review_id=p.review_id
                WHERE j.id=? AND j.workspace_id=?
                """, String.class, id, workspace.getId())).containsExactly(build);
        assertThat(drain(id)).isTrue();
        claimForReal(id);
        assertThat(engineOf(id)).isEqualTo(build);
    }

    @Test
    void shouldDeferTheClaimOfAnotherEnginesReviewWhileAnErasureHoldsTheCopyFence() throws Exception {
        UUID id = queued();
        markForSwitch();
        try (var pool = Executors.newSingleThreadExecutor();
                var erasure = context.getBean(PersonDataCopyFence.class).erase()) {
            assertThat(erasure.jdbc()).isNotNull();
            pool.submit(() -> offerToDifferentEngine(id)).get(5, TimeUnit.SECONDS);
            assertThat(jdbc.queryForObject("""
                SELECT state='QUEUED' AND deferred_until < clock_timestamp()+interval '10 seconds'
                FROM agent_run WHERE id=?
                """, Boolean.class, runOf(id))).isTrue();
        }
    }

    private UUID queued() {
        return jobWithRun("queued", null, 0, null, ReviewJobStatus.QUEUED, ReviewOrigin.REQUEST);
    }

    private void offerToDifferentEngine(UUID id) {
        String subject = requireNonNull(
                jdbc.queryForObject("SELECT concurrency_key FROM agent_run WHERE id=?", String.class, runOf(id)));
        var claims = reviewClaims();
        transactionTemplate.executeWithoutResult(tx -> {
            var lease = agentRuns
                    .claimSubject(workspace.getId(), subject, Set.of(AgentRunKind.REVIEW))
                    .orElseThrow();
            assertThat(claims.claimLeased(lease.fence())).isEmpty();
        });
    }

    @Test
    void shouldCancelOnlyTheWaitingJobWhenAReviewAlreadyFinishedOneJob() throws Exception {
        UUID waiting = queued();
        var job = jobRepository.findById(waiting).orElseThrow();
        UUID run = RuntimeJobTestData.insertRun(
                JdbcClient.create(jdbc), workspace.getId(), job.getReviewId(), "COMPLETED", 0);
        UUID done = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review_job(id, review_id, workspace_id, run_id, attempt, status, processing_status,
                    trace_id, input, config_snapshot, submitted_at, completed_at)
                SELECT ?, review_id, workspace_id, ?, 0, 'COMPLETED', 'DONE', ?, input, config_snapshot, now(), now()
                FROM review_job WHERE id=?
                """, done, run, done.toString().replace("-", ""), waiting);
        markForSwitch();
        offerToDifferentEngine(waiting);
        assertEngineStop(waiting);
        assertThat(jobRepository.findById(done).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.COMPLETED);
    }

    private void markForSwitch() throws Exception {
        String mark = PracticeMigrationFixture.statement("-feat-review-engine-build.xml", 2)
                .strip();
        jdbc.update(mark.substring(0, mark.length() - 1) + " AND r.workspace_id=?", workspace.getId());
    }

    private @Nullable String engineOf(UUID job) {
        return jdbc.queryForObject(
                "SELECT engine_build FROM review WHERE id=? AND workspace_id=?",
                String.class,
                jobRepository.findById(job).orElseThrow().getReviewId(),
                workspace.getId());
    }

    private void assertEngineStop(UUID id) {
        var job = jobRepository.findById(id).orElseThrow();
        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(RuntimeJobTestData.runState(jdbc, job)).isEqualTo("ENDED");
        assertThat(jdbc.queryForObject(
                        "SELECT status || '/' || stop_reason FROM review WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace.getId(),
                        job.getReviewId()))
                .isEqualTo("CANCELLED/ENGINE_CHANGED");
    }

    /** The job is as the previous release leaves it when its servers stop: that release writes no number on it. */
    @ParameterizedTest(name = "its attempt is lost: {0}")
    @ValueSource(booleans = {true, false})
    void shouldGoOnWithTheReviewThatRanWhenTheServersStoppedForTheUpgrade(boolean lost) throws Exception {
        UUID jobId = runningJobOwnedBy("stopped-server", Instant.now(), 2);
        jdbc.update("UPDATE review_job SET attempt=-1 WHERE id=?", jobId);
        PostgreSQLTestContainer.ownerJdbc()
                .execute(PracticeMigrationFixture.statement("-feat-review-job-attempt.xml", 2));
        AgentRunFence attempt = ownFence(jobId);

        if (lost) {
            expireLeasesOf("stopped-server");
            reaper.reap();
            ReviewJob queued = jobRepository.findById(jobId).orElseThrow();
            assertThat(queued.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
            assertThat(RuntimeJobTestData.nextAttempt(jdbc, queued)).isEqualTo(3);

            fastForwardAvailableAt(jobId);
            claimForReal(jobId);
            ReviewJob claimed = jobRepository.findById(jobId).orElseThrow();
            assertThat(claimed.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
            assertThat(claimed.getAttempt()).isEqualTo(3);
            assertThat(claimed.isHeldBy(attempt)).isFalse();
        } else {
            // The sandbox outlived the stop. Its attempt comes back to a new server and ends the review.
            assertThat(jobRepository.findById(jobId).orElseThrow().isHeldBy(attempt))
                    .isTrue();
            var terminal = SandboxReviewClaims.terminal(context);
            assertThat(transactionTemplate.<Integer>execute(status -> terminal.transition(
                            jobId, attempt, ReviewJobStatus.FAILED, Instant.now(), "the attempt's own end")))
                    .isEqualTo(1);
            assertThat(jobRepository.findById(jobId).orElseThrow().getAttempt()).isEqualTo(2);
        }
    }

    /** The holder ends the job that it runs. Only the reaper, which no attempt holds the job against, ends a waiting one. */
    @Test
    void shouldLetOnlyTheReaperEndAnAdmittedReviewThatWaits() {
        UUID jobId = runningJobOwnedBy("live-owner", Instant.now(), 0);
        admitWithResult(jobId);
        AgentRunFence attempt = ownFence(jobId);
        assertThat(drain(jobId)).isTrue();

        assertThat(transactionTemplate.<Boolean>execute(status -> reviewRuns.endProviderUnavailable(jobId, attempt)))
                .isFalse();
        ReviewJob waiting = jobRepository.findById(jobId).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(waiting.getOutcome()).isNull();

        jdbc.update("UPDATE agent_run SET deadline=now()-interval '1 second' WHERE id=?", waiting.getRunId());
        reaper.reap();
        ReviewJob ended = jobRepository.findById(jobId).orElseThrow();
        assertThat(ended.getStatus()).isEqualTo(ReviewJobStatus.FAILED);
        assertThat(ended.getOutcome()).isEqualTo(RefusalOutcome.COMPOSITION_UNCONFIRMED);
    }

    @Test
    @DisplayName("a requeued review reads queued until its next claim starts it, and keeps the time it first started")
    void shouldQueueTheReviewWithItsJobAndKeepItsFirstStartWhenTheNextClaimStartsIt() {
        UUID jobId = runningJobOwnedBy("live-owner", Instant.now(), 0);
        ReviewJob job = jobRepository.findById(jobId).orElseThrow();
        jdbc.update(
                "UPDATE review SET status='RUNNING',checks=checks||jsonb_build_object('startedAt','2026-01-01T00:00:00Z')"
                        + " WHERE workspace_id=? AND id=?",
                job.getWorkspaceId(),
                job.getReviewId());

        assertThat(drain(jobId)).isTrue();

        assertThat(reviewState(job)).isEqualTo("QUEUED/2026-01-01T00:00:00Z");
        Boolean started =
                transactionTemplate.execute(status -> reviewStart.start(job.getWorkspaceId(), job.getReviewId()));
        assertThat(started).isTrue();
        assertThat(reviewState(job)).isEqualTo("RUNNING/2026-01-01T00:00:00Z");
    }

    private @Nullable String reviewState(ReviewJob job) {
        return jdbc.queryForObject(
                "SELECT status||'/'||(checks->>'startedAt') FROM review WHERE workspace_id=? AND id=?",
                String.class,
                job.getWorkspaceId(),
                job.getReviewId());
    }

    @Test
    @DisplayName("a review drained at its retry limit still runs again, and a later failure counts only spent retries")
    void shouldRequeueADrainedReviewAtItsRetryLimitAndCountOnlySpentRetriesAfterwards() {
        UUID jobId = runningJobOwnedBy("live-owner", Instant.now(), 5);

        assertThat(drain(jobId)).isTrue();
        claimAgain(jobId, "live-owner");

        expireLeasesOf("live-owner");
        reaper.reap();
        ReviewJob failed = jobRepository.findById(jobId).orElseThrow();
        assertThat(failed.getStatus())
                .as("the worker was lost: 5 retries spent of 5, so the review fails")
                .isEqualTo(ReviewJobStatus.FAILED);
        assertThat(failed.getAttempt()).isEqualTo(6);
        assertThat(RuntimeJobTestData.spent(jdbc, failed)).isEqualTo(6);
    }

    @Test
    @DisplayName("a sandbox that its node evicts again and again spends a retry each time, unbilled, until the limit")
    void shouldBoundTheRetriesOfASandboxThatIsEvictedEveryTime() {
        UUID jobId = runningJobOwnedBy("live-owner", Instant.now(), 4);

        // An eviction before the sandbox ran: no model call to bill, as for a workspace that overfills its volume.
        assertThat(retryUnadmitted(jobId)).isTrue();
        assertThat(RuntimeJobTestData.nextAttempt(
                        jdbc, jobRepository.findById(jobId).orElseThrow()))
                .isEqualTo(5);
        claimAgain(jobId, "live-owner");

        assertThat(retryUnadmitted(jobId))
                .as("5 retries spent of 5: the next eviction fails the review")
                .isFalse();
        assertThat(jobRepository.findById(jobId).orElseThrow().getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
    }

    @Test
    @DisplayName("an attempt that moved the review on spends no retry, and starts its next attempt now")
    void shouldSpendNoRetryWhenAnAttemptMovedTheReviewOn() {
        UUID jobId = runningJobOwnedBy("live-owner", Instant.now(), 5);

        Boolean continued = transactionTemplate.execute(
                status -> reviewRuns.requeue(jobId, ownFence(jobId), AgentRuns.Charge.FREE, Duration.ZERO, null));

        assertThat(continued).isTrue();
        ReviewJob next = jobRepository.findById(jobId).orElseThrow();
        assertThat(next.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.nextAttempt(jdbc, next)).isEqualTo(6);
        assertThat(RuntimeJobTestData.spent(jdbc, next)).isEqualTo(5);
        assertThat(RuntimeJobTestData.availableAt(jdbc, next)).isBeforeOrEqualTo(Instant.now());
        claimAgain(jobId, "live-owner");

        assertThat(retryUnadmitted(jobId))
                .as("5 retries spent of 5: an attempt that moves nothing still spends the last of them")
                .isFalse();
    }

    @Test
    @DisplayName("an admitted review that a drain stops is handed on as before, spending no retry")
    void shouldHandOnADrainedAdmittedReviewWithoutCountingTheDrain() {
        UUID jobId = runningJobOwnedBy("live-owner", Instant.now(), 0);
        admitWithResult(jobId);
        acceptPublicReview(jobId);
        keepOriginalInputs(jobId, 0, "READY", "COMPLETE", Instant.now().plus(Duration.ofHours(1)));

        assertThat(drain(jobId)).isTrue();

        ReviewJob handedOn = jobRepository.findById(jobId).orElseThrow();
        assertThat(handedOn.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.nextAttempt(jdbc, handedOn)).isEqualTo(1);
        assertThat(RuntimeJobTestData.spent(jdbc, handedOn)).isZero();
        assertThat(ResultAdmissionService.isAdmitted(handedOn)).isTrue();
    }

    @Test
    @DisplayName("the queue counts a review that waits for sandbox room as waiting, and only a budget hold as held")
    void shouldCountASandboxRoomHoldAsWaitingAndOnlyABudgetHoldAsHeld() {
        UUID room = runningJobOwnedBy("live-owner", Instant.now(), 0);
        UUID budget = runningJobOwnedBy("live-owner", Instant.now(), 0);
        heldBy(room, AgentRunHold.SANDBOX_ROOM);
        heldBy(budget, AgentRunHold.BUDGET);

        var held = agentRuns.queuedHeld(workspace.getId(), AgentRunHold.BUDGET);
        ReviewRuntimeRepository.QueueCounts counts =
                runtimeRepository.queueCounts(workspace.getId(), Instant.now(), held);

        assertThat(counts.waiting())
                .as("this test's workspace holds only its own two reviews")
                .isEqualTo(1);
        assertThat(counts.held()).isEqualTo(1);
    }

    /** The job waits in the queue on the hold. */
    private void heldBy(UUID jobId, AgentRunHold hold) {
        transactionTemplate.executeWithoutResult(status -> {
            ReviewJob job = jobRepository.findById(jobId).orElseThrow();
            ReviewJobFixtures.withStatus(job, ReviewJobStatus.QUEUED);
            jobRepository.saveAndFlush(RuntimeJobTestData.persistParent(jdbc, job));
            RuntimeJobTestData.hold(jdbc, job, hold);
        });
    }

    /** A drain hands the attempt back without spending a retry. */
    private boolean drain(UUID jobId) {
        return Boolean.TRUE.equals(transactionTemplate.execute(
                status -> reviewRuns.requeue(jobId, ownFence(jobId), AgentRuns.Charge.FREE, Duration.ZERO, null)));
    }

    /** The retry of an attempt that failed before admission: it spends a retry while one is left. */
    private boolean retryUnadmitted(UUID jobId) {
        ReviewJob job = jobRepository.findById(jobId).orElseThrow();
        if (!reviewRuns.mayRetry(job)) return false;
        return Boolean.TRUE.equals(transactionTemplate.execute(
                status -> reviewRuns.requeue(jobId, ownFence(jobId), AgentRuns.Charge.SPEND, Duration.ZERO, null)));
    }

    private AgentRunFence ownFence(UUID jobId) {
        return RuntimeJobTestData.fence(jdbc, jobRepository.findById(jobId).orElseThrow());
    }

    private UUID runOf(UUID jobId) {
        return jobRepository.findById(jobId).orElseThrow().getRunId();
    }

    /** The fences of the lost holders, by job, as their leases were when they expired. */
    private final Map<UUID, AgentRunFence> lostFence = new HashMap<>();

    /** The next claim of the queued job, as a sandbox's pull takes it. */
    private void claimForReal(UUID jobId) {
        String subject = requireNonNull(
                jdbc.queryForObject("SELECT concurrency_key FROM agent_run WHERE id=?", String.class, runOf(jobId)));
        var claims = reviewClaims();
        transactionTemplate.executeWithoutResult(status -> {
            var lease = agentRuns.claimSubject(workspace.getId(), subject, Set.of(AgentRunKind.REVIEW));
            assertThat(claims.claimLeased(lease.orElseThrow().fence())).isPresent();
        });
    }

    /** The lost holder's lease expired, and a later claim leased the job again. */
    private void claimAgainAfterLoss(UUID jobId) {
        transactionTemplate.executeWithoutResult(status -> {
            ReviewJob job = jobRepository.lockById(jobId).orElseThrow();
            RuntimeJobTestData.reclaim(jdbc, job);
        });
    }

    /** The next claim of the requeued job by the worker. */
    private void claimAgain(UUID jobId, String workerId) {
        owned.computeIfAbsent(workerId, ignored -> new ArrayList<>()).add(jobId);
        transactionTemplate.executeWithoutResult(status -> {
            ReviewJob job = jobRepository.findById(jobId).orElseThrow();
            ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
            job.setStartedAt(Instant.now());
            jobRepository.saveAndFlush(RuntimeJobTestData.persistParent(jdbc, job));
        });
    }

    @ParameterizedTest(name = "admission committed: {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("recovery waiting on the admission's row lock decides on what the admission left behind")
    void shouldDecideOnTheCommittedAdmissionWhenRecoveryWaitsForItsRowLock(boolean committed) throws Exception {
        UUID jobId = runningJobOwnedBy("dead-replica-7", Instant.now().minus(Duration.ofMinutes(5)), 0);
        expireLeasesOf("dead-replica-7");

        whileRecoveryWaits(jobId, committed, job -> {
            job.setAdmissionDigest("admitted-digest");
            job.setAdmissionAttempt(job.getAttempt());
        });

        ReviewJob after = jobRepository.findById(jobId).orElseThrow();
        if (committed) {
            // Admitted without retained inputs: handed on as a composition-only attempt.
            assertThat(after.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
            assertThat(RuntimeJobTestData.nextAttempt(jdbc, after)).isEqualTo(1);
            assertThat(ResultAdmissionService.isAdmitted(after)).isTrue();
        } else {
            assertThat(after.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
            assertThat(RuntimeJobTestData.nextAttempt(jdbc, after)).isEqualTo(1);
            assertThat(ResultAdmissionService.isAdmitted(after)).isFalse();
        }
    }

    @Test
    @DisplayName("recovery leaves alone an attempt a new claim took while it waited for the row lock")
    void shouldLeaveTheNewClaimAloneWhenTheOrphanWasReclaimedWhileRecoveryWaited() throws Exception {
        UUID jobId = runningJobOwnedBy("dead-replica-8", Instant.now().minus(Duration.ofMinutes(5)), 5);
        expireLeasesOf("dead-replica-8");

        whileRecoveryWaits(jobId, true, job -> RuntimeJobTestData.reclaim(jdbc, job));

        ReviewJob after = jobRepository.findById(jobId).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(ReviewJobStatus.RUNNING);
        assertThat(RuntimeJobTestData.runState(jdbc, after)).isEqualTo("LEASED");
        assertThat(after.getAttempt()).isEqualTo(6);
        assertThat(after.getErrorMessage()).isNull();
    }

    private void whileRecoveryWaits(UUID jobId, boolean commit, Consumer<ReviewJob> change) throws Exception {
        whileLocked(jobId, commit, change, reaper::reap);
    }

    /*
     * Holds the job's row lock as the admission or a preparation does, changes it, and lets the contender run
     * against it: the contender blocks on the lock, then decides on what this transaction committed or rolled back.
     */
    private void whileLocked(UUID jobId, boolean commit, Consumer<ReviewJob> change, Runnable contender)
            throws Exception {
        var locked = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var holder = pool.submit(() -> transactionTemplate.executeWithoutResult(tx -> {
                ReviewJob job = jobRepository.lockById(jobId).orElseThrow();
                change.accept(job);
                jobRepository.saveAndFlush(RuntimeJobTestData.persistParent(jdbc, job));
                locked.countDown();
                awaitBlockedTransaction();
                if (!commit) tx.setRollbackOnly();
            }));
            var waiting = pool.submit(() -> {
                assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();
                contender.run();
                return null;
            });
            holder.get(30, TimeUnit.SECONDS);
            waiting.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        }
    }

    private void awaitBlockedTransaction() {
        Integer holderPid = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
        Awaitility.await().pollInSameThread().atMost(30, TimeUnit.SECONDS).until(() -> {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            return Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE CAST(? AS integer) ="
                            + " ANY(pg_blocking_pids(pid)))",
                    Boolean.class,
                    holderPid));
        });
    }

    private void pinScriptAssignments(UUID jobId) {
        transactionTemplate.executeWithoutResult(status -> {
            ReviewJob job = jobRepository.findById(jobId).orElseThrow();
            var binding = modelAssignmentRepository
                    .findByWorkspaceIdAndPurpose(workspace.getId(), ModelPurpose.PRACTICE_REVIEW)
                    .getFirst();
            var frozen = methods.freeze(RunModelPortFixtures.route(
                    requireNonNull(workspace.getId()), binding, context.getBean(LlmModelResolver.class)));
            var slots = List.of(new BoundModelSlot("review", ModelKind.CHAT, frozen));
            String digest = requireNonNull(jdbc.queryForObject(
                    "SELECT review_model_digest(CAST(? AS jsonb))",
                    String.class,
                    objectMapper.writeValueAsString(slots)));
            jdbc.update(
                    "UPDATE review_practice SET method=CAST(? AS jsonb) WHERE workspace_id=? AND review_id=?",
                    objectMapper.writeValueAsString(new ReviewMethod(1, digest, slots)),
                    workspace.getId(),
                    job.getReviewId());
            jdbc.update(
                    "UPDATE review_item SET detail=jsonb_build_object('developerId',?) WHERE workspace_id=? AND review_id=?",
                    developer.getId(),
                    workspace.getId(),
                    job.getReviewId());
        });
    }

    private void acceptPublicReview(UUID jobId) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO composition_record (id, workspace_id, review_id, job_id, public_review_digest)"
                                + " SELECT gen_random_uuid(), workspace_id, review_id, id, ? FROM review_job WHERE id = ?",
                        "b".repeat(64),
                        jobId);
    }

    /** The state and verification of each call row of the job. */
    private List<@Nullable String> usageCalls(UUID jobId) {
        return jdbc.queryForList(
                "SELECT call_state || ':' || measurement_verification FROM llm_usage_event WHERE source_id = ?"
                        + " ORDER BY id",
                String.class,
                jobId);
    }

    private Result admitWithResult(UUID jobId) {
        return Objects.requireNonNull(transactionTemplate.execute(status -> {
            ReviewJob job = jobRepository.findById(jobId).orElseThrow();
            UUID id = UUID.randomUUID();
            var workItem = privateItems
                    .findByIdAndWorkspaceId(job.getInput().itemId(), job.getWorkspaceId())
                    .orElseThrow();
            var row = Result.builder()
                    .id(id)
                    .workspaceId(job.getWorkspaceId())
                    .reviewId(job.getReviewId())
                    .practiceId(practice.getId())
                    .practiceVersionId(practice.getCurrentVersion().getId())
                    .itemId(job.getInput().itemId())
                    .itemKind(workItem.getKind().value())
                    .itemPath(workItem.getPath())
                    .itemVersion("fixture:one")
                    .developerId(null)
                    .outcome(ResultOutcome.MET)
                    .summary("Stored result")
                    .explanation("The recorded quote supports it.")
                    .evidence(AdmittedResultFixtures.evidence("scm.pull-request.core"))
                    .coverage(
                            objectMapper.readTree(
                                    "{\"source\":\"host\",\"complete\":true,\"reads\":1,\"truncatedReads\":0,\"failedReads\":0,\"receipts\":[]}"))
                    .recordedAt(Instant.now())
                    .build();
            practiceResultRepository.saveAndFlush(row);
            jdbc.update(
                    "UPDATE review_item SET state='JUDGED',result_id=?,job_id=? WHERE workspace_id=? AND review_id=?"
                            + " AND practice_id=? AND item_id=?",
                    row.getId(),
                    job.getId(),
                    job.getWorkspaceId(),
                    job.getReviewId(),
                    practice.getId(),
                    job.getInput().itemId());
            job.setAdmissionDigest("admitted-digest");
            job.setAdmissionAttempt(job.getAttempt());
            job.setCapture(objectMapper
                    .createObjectNode()
                    .set("manifest", objectMapper.createObjectNode().put("contractVersion", "3.2.0")));
            jobRepository.saveAndFlush(job);
            return row;
        }));
    }

    private void keepOriginalInputs(
            UUID jobId, int attempt, String receiptState, String dependencies, Instant expiresAt) {
        keepOriginalInputs(jobId, attempt, receiptState, dependencies, expiresAt, Map.of());
    }

    private void keepOriginalInputs(
            UUID jobId,
            int attempt,
            String receiptState,
            String dependencies,
            Instant expiresAt,
            Map<String, byte[]> files) {
        UUID copyId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload) "
                        + "VALUES (?,?,?,?,CAST(? AS jsonb))",
                copyId,
                workspace.getId(),
                jobId,
                receiptState,
                objectMapper
                        .createObjectNode()
                        .put("attempt", attempt)
                        .put("dependencies", dependencies)
                        .set(
                                "identities",
                                objectMapper.valueToTree(
                                        List.of(new PersonCopyIdentity("GITHUB", "https://github.com", "100", null))))
                        .toString());
        var basis = new ReviewCompositionBasis();
        basis.setJobId(jobId);
        basis.setWorkspaceId(workspace.getId());
        basis.setAdmissionAttempt(attempt);
        basis.setAdmissionDigest("admitted-digest");
        basis.setBasisVersion(ReviewCompositionBasis.VERSION);
        basis.setBasisDigest(ReviewCompositionBasis.digest(files));
        basis.setCopyId(copyId);
        basis.setExpiresAt(expiresAt);
        var retained = objectMapper.createObjectNode();
        files.forEach((path, bytes) -> retained.put(path, Base64.getEncoder().encodeToString(bytes)));
        basis.setPayload(objectMapper.createObjectNode().set("files", retained));
        transactionTemplate.executeWithoutResult(status -> compositionBasisRepository.save(basis));
    }

    /** The attempt made {@code calls} model calls whose provider had not answered when it was lost. */
    private void spentBeforeItWasLost(UUID jobId, int calls) {
        jdbc.update("UPDATE review_job SET execution_started_at = now() WHERE id = ?", jobId);
        for (int i = 0; i < calls; i++) jdbc.update("""
                    INSERT INTO llm_usage_event (id, workspace_id, run_id, lease_epoch, call_state, job_type,
                        source_type, source_id, source_attempt, review_id, model_kind, pricing_state, funding_source,
                        cost_usd, started_at, occurred_at)
                    SELECT gen_random_uuid(), j.workspace_id, j.run_id, r.lease_epoch, 'OPEN', 'PRACTICE_REVIEW',
                        'REVIEW_JOB', j.id, r.lease_epoch - 1, j.review_id, 'CHAT', 'PRICED', 'INSTANCE', 0, now(), now()
                    FROM review_job j JOIN agent_run r ON r.id = j.run_id WHERE j.id = ?
                    """, jobId);
    }

    private void changePracticeDefinition() {
        var kind = practice.getKind();
        runtimePracticeVersions.append(
                practice,
                DefinitionTestFixtures.definition(kind, "Updated standard", "The second definition", null),
                null);
    }

    private UUID runningJobOwnedBy(String workerId, Instant startedAt, int attempt) {
        return runningJobOwnedBy(workerId, startedAt, attempt, null);
    }

    private UUID runningJobOwnedBy(String workerId, Instant startedAt, int attempt, @Nullable ItemRef preparedWork) {
        return jobWithRun(workerId, startedAt, attempt, preparedWork, ReviewJobStatus.RUNNING, ReviewOrigin.REQUEST);
    }

    private UUID jobWithRun(
            String workerId,
            @Nullable Instant startedAt,
            int attempt,
            @Nullable ItemRef preparedWork,
            ReviewJobStatus status,
            ReviewOrigin origin) {
        ReviewJob job = new ReviewJob();
        RuntimeJobTestData.initialize(job, workspace.getId());

        ReviewJobFixtures.withStatus(job, status);
        job.setConfigSnapshot(new ConfigSnapshot(
                        ConfigSnapshot.SCHEMA_VERSION,
                        new FrozenModel(
                                LlmApiProtocol.OPENAI_COMPLETIONS,
                                "https://api.openai.com/v1",
                                "test-model",
                                UsageFundingSource.INSTANCE,
                                instanceModel.getConnection().getId(),
                                instanceModel.getId(),
                                workspace.getId(),
                                null,
                                null,
                                null,
                                false),
                        null,
                        null,
                        600)
                .withPriceSnapshot(new LlmPriceSnapshot(
                        UsageFundingSource.INSTANCE, UsagePricingState.NO_CHARGE, null, null, null, null, null, null))
                .toJson(objectMapper));
        job.setStartedAt(startedAt);
        if (status != ReviewJobStatus.QUEUED) RuntimeJobTestData.attempt(job, attempt);
        long itemId;
        String itemVersion;
        if (preparedWork == null) {
            itemId = requireNonNull(jdbc.queryForObject(
                    "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES (?,?,?,now()) RETURNING id",
                    Long.class,
                    workspace.getId(),
                    practice.getKind().value(),
                    (job.getReviewId().getLeastSignificantBits() & Long.MAX_VALUE) | 1));
            itemVersion = "fixture:one";
        } else {
            assertThat(preparedWork.workspaceId()).isEqualTo(workspace.getId());
            assertThat(preparedWork.kind()).isEqualTo(practice.getKind());
            itemId = preparedWork.itemId();
            itemVersion = privateItemSource.pin(preparedWork, null).version().value();
        }
        jdbc.update(
                "INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,ordered_at,version_kind,audience) VALUES"
                        + " (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,?,?,now(),'ITEM_REVISION',?)",
                job.getReviewId(),
                workspace.getId(),
                itemId,
                itemId,
                workspace.getId(),
                origin == ReviewOrigin.TRIAL ? "TRIAL" : "ITEM",
                itemVersion,
                origin.name(),
                origin == ReviewOrigin.TRIAL ? "OPERATIONAL" : "PERSONAL");
        var slots = List.of(new BoundModelSlot(
                "review",
                ModelKind.CHAT,
                new de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel(
                        "instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of())));
        String digest = requireNonNull(jdbc.queryForObject(
                "SELECT review_model_digest(CAST(? AS jsonb))", String.class, objectMapper.writeValueAsString(slots)));
        jdbc.update(
                "INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status,level,method)"
                        + " VALUES (?,?,?,?,'READY','ITEM',CAST(? AS jsonb))",
                job.getReviewId(),
                workspace.getId(),
                practice.getId(),
                practice.getCurrentVersion().getId(),
                objectMapper.writeValueAsString(new ReviewMethod(1, digest, slots)));
        jdbc.update(
                "INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_path,item_version,detail) VALUES"
                        + " (?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),(SELECT path FROM item WHERE id=? AND workspace_id=?),?,'{\"developerId\":null}')",
                job.getReviewId(),
                workspace.getId(),
                practice.getId(),
                itemId,
                itemId,
                workspace.getId(),
                itemId,
                workspace.getId(),
                itemVersion);
        job.setInput(new ReviewJobInput(
                itemId, List.of(new ReviewAssignmentId(job.getReviewId(), practice.getId(), itemId))));
        // Each earlier attempt of the job was lost, so each spent a retry.
        RuntimeJobTestData.persistRun(jdbc, job, attempt);
        owned.computeIfAbsent(workerId, ignored -> new ArrayList<>()).add(job.getId());
        return jobRepository.saveAndFlush(job).getId();
    }

    /** The worker stopped renewing the leases of its jobs, which the reaper judges on the database clock. */
    private void expireLeasesOf(String workerId) {
        for (UUID jobId : owned.getOrDefault(workerId, List.of())) {
            ReviewJob job = jobRepository.findById(jobId).orElseThrow();
            if (!"LEASED".equals(RuntimeJobTestData.runState(jdbc, job))) continue;
            lostFence.put(jobId, RuntimeJobTestData.fence(jdbc, job));
            RuntimeJobTestData.leaseUntil(jdbc, job, Instant.now().minusSeconds(1));
        }
    }

    /** Whether a claim offers the job's run now: queued, due, and its job queued with it. */
    private boolean eligibleForClaim(UUID jobId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM review_job j JOIN agent_run r ON r.id = j.run_id WHERE j.id = ?"
                        + " AND j.status = 'QUEUED' AND r.state = 'QUEUED' AND r.available_at <= clock_timestamp())",
                Boolean.class,
                jobId));
    }

    private void fastForwardAvailableAt(UUID jobId) {
        jdbc.update("UPDATE agent_run SET available_at = now() WHERE id = ?", runOf(jobId));
    }
}
