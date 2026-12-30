package de.tum.cit.aet.hephaestus.agentruns.practice.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxGatewayConnector;
import de.tum.cit.aet.hephaestus.agentruns.practice.PracticeAgentRequest;
import de.tum.cit.aet.hephaestus.agentruns.practice.PracticeSandboxSpec;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.aimodels.catalog.CreateWorkspaceLlmConnectionRequestDTO;
import de.tum.cit.aet.hephaestus.aimodels.catalog.CreateWorkspaceLlmModelRequestDTO;
import de.tum.cit.aet.hephaestus.aimodels.catalog.InstanceLlmSettings;
import de.tum.cit.aet.hephaestus.aimodels.catalog.InstanceLlmSettingsRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmAuthMode;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmDataOperator;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmConnection;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmConnectionService;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmModelService;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelAssignmentRequestDTO;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelAssignmentService;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackMessage;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.WithoutKubernetes;
import de.tum.cit.aet.hephaestus.practices.catalog.BundledPracticeCatalogLoader;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowPin;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowVersionService;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobClaimService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.practice.PracticePiAdapter;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueue;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.LiveLlmCredentials;
import de.tum.cit.aet.hephaestus.testconfig.LiveLlmTest;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewRepositoryPreparer;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.FileSystemUtils;
import tools.jackson.databind.ObjectMapper;

// The agent runtime holds the gateway and the proxy. Background work is off in tests, so nothing claims the fixture
// job.
@LiveLlmTest
@WithoutKubernetes
class PracticeReviewProxyLiveLlmTest extends AbstractWorkspaceIntegrationTest {
    private static final Logger LOG = LoggerFactory.getLogger(PracticeReviewProxyLiveLlmTest.class);

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ItemIndexService itemWriter;

    @Autowired
    private ReviewService reviews;

    @Autowired
    private ReviewQueue reviewQueue;

    @Autowired
    private PracticeVersionService runtimePracticeVersions;

    @Autowired
    private BundledPracticeCatalogLoader bundled;

    @Autowired
    private WorkflowVersionService workflows;

    private static final String TITLE = "Count the items in the cart";
    private static final String BODY = "Show the total number of items when the cart changes.";
    private static final String SOURCE_BRANCH = "feat/cart";

    private static final Path FABRIC_ROOT = temporaryDirectory("practice-script-live-fabric-");

    @DynamicPropertySource
    static void sandboxRuntime(DynamicPropertyRegistry registry) {
        registry.add("hephaestus.integration.slack.enabled", () -> "true");
        registry.add("hephaestus.integration.outline.enabled", () -> "true");
        registry.add("hephaestus.integration.outline.allowed-origins", () -> "https://wiki.example.com");
        registry.add("hephaestus.git.enabled", () -> "true");
        registry.add("hephaestus.agent.enabled", () -> "true");
        registry.add("hephaestus.sandbox.gateway.port", () -> "8081");
        registry.add("hephaestus.sandbox.kubernetes.namespace", () -> "practice-script-live");
        registry.add("hephaestus.fabric.root", FABRIC_ROOT::toString);
        registry.add("hephaestus.agent.image.reference", LiveRunnerWorkspace::image);
    }

    @Autowired
    private InstanceLlmSettingsRepository instanceLlmSettings;

    @Autowired
    private WorkspaceLlmConnectionService connections;

    @Autowired
    private WorkspaceLlmModelService models;

    @Autowired
    private ModelAssignmentService bindings;

    @Autowired
    private ReviewJobRepository jobRepository;

    @Autowired
    private AttemptTokenIssuer jwtIssuer;

    @Autowired
    private SandboxGatewayConnector gateway;

    @Autowired
    private PracticePiAdapter practiceAdapter;

    @Autowired
    private PracticeRepository practiceRepository;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AgentRuns runs;

    @Autowired
    private ReviewJobClaimService claims;

    @Autowired
    private ReviewRunKind reviewRuns;

    @Autowired
    private ReviewAttemptCustody custody;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private ConnectionRepository providers;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private SlackMessageRepository messages;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private BoardStorageData boards;

    @MockitoSpyBean
    private ReviewRepositoryPreparer git;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private ObjectMapper objectMapper;

    @TempDir
    Path workDir;

    @BeforeAll
    static void requireAgentImage() {
        LiveRunnerWorkspace.requireImage();
    }

    @AfterEach
    void cleanUp() {
        WorkspaceContextHolder.clearContext();
    }

    @AfterAll
    static void removeFabricRoot() throws IOException {
        FileSystemUtils.deleteRecursively(FABRIC_ROOT);
    }

    enum Work {
        CHANGE("scm.pull_request"),
        ISSUE("scm.issue"),
        THREAD("chat.thread"),
        DOCUMENT("docs.document"),
        BOARD("design.board"),
        RESUME("scm.issue");

        private final String kind;

        Work(String kind) {
            this.kind = kind;
        }

        ItemKind kind() {
            return new ItemKind(kind);
        }
    }

    @ParameterizedTest
    @EnumSource(Work.class)
    @Timeout(value = 20, unit = TimeUnit.MINUTES)
    void shouldStoreResultsThroughTheProxyWhenReviewingCapturedWork(Work work) throws Exception {
        LiveLlmCredentials chat = LiveLlmCredentials.fromEnv();
        User developer = persistUser("practice-script-live-developer");
        TestUserFactory.ensureAccountForUser(accountRepository, identities, developer);
        Workspace workspace = workspace(developer);
        WorkspaceContext context =
                WorkspaceContext.fromWorkspace(workspace, Set.of(Membership.WorkspaceRole.ADMIN), null);
        WorkspaceContextHolder.setContext(context);
        bind(
                context,
                ModelPurpose.PRACTICE_REVIEW,
                LlmApiProtocol.OPENAI_COMPLETIONS,
                chat.baseUrl(),
                chat.apiKey(),
                chat.model());
        Practice practice = runtimePracticeVersions.create(practiceFor(workspace.getId(), work));
        practice.setFeedbackMode(FeedbackMode.AUTOMATIC);
        practice = practiceRepository.saveAndFlush(practice);
        long author = accountId(developer);
        var item = switch (work) {
            case CHANGE, ISSUE, RESUME -> scm(work, workspace, developer);
            case DOCUMENT -> document(workspace, author);
            case THREAD -> thread(workspace, author);
            case BOARD -> board(workspace, author);
        };
        warmUp(chat);
        ReviewJob job = runningJob(item, practice, author);
        ConfigSnapshot snapshot = ConfigSnapshot.fromJson(job.getConfigSnapshot(), objectMapper);
        Instant workDeadline = Instant.now().plus(Duration.ofSeconds(LiveRunnerWorkspace.TIMEOUT_SECONDS + 300L));
        UUID sandbox = UUID.randomUUID();
        String subject = ReviewRunKind.subject(job.getReviewId());
        var expires = workDeadline.plus(Duration.ofMinutes(10));
        jdbc.update("""
                INSERT INTO agent_sandbox (id, workspace_id, subject_key, kind, claim_name, shutdown_at)
                VALUES (?, ?, ?, 'REVIEW', ?, ?)
                """, sandbox, context.id(), subject, "live-" + sandbox, Timestamp.from(expires));
        String jobToken = jwtIssuer.issueForSandbox(sandbox, context.id(), subject, expires);
        PracticeSandboxSpec spec = practiceAdapter.buildSandboxSpec(new PracticeAgentRequest(
                snapshot.model().apiProtocol().wire(),
                snapshot.model().upstreamModelId(),
                snapshot.contextWindow(),
                snapshot.maxOutputTokens(),
                snapshot.model().reasoningEffort(),
                jobToken,
                LiveRunnerWorkspace.TIMEOUT_SECONDS,
                false,
                1));
        assertThat(spec.environment())
                .as("one job token, no second credential")
                .doesNotContainKey("PRACTICE_SCRIPT_PROXY_TOKEN");
        Instant started = Instant.now();
        var log = new StringBuilder();
        try {
            if (work == Work.RESUME) {
                int killed = run(spec, jobToken, job, true, log);
                verify(job, practice, work, item, started, killed, log.toString(), true);
                var paid = paidCalls(job);
                assertThat(paid).isNotEmpty();
                transactions.executeWithoutResult(status -> {
                    var fence = RuntimeJobTestData.fence(jdbc, job);
                    runs.requireCurrent(fence);
                    assertThat(reviewRuns.requeue(job.getId(), fence, AgentRuns.Charge.FREE, Duration.ZERO, null))
                            .isTrue();
                    custody.releaseJob(job.getId());
                });
                var next = claim(job.getWorkspaceId(), job.getReviewId());
                assertThat(next.getId()).isEqualTo(job.getId());
                assertThat(next.getAttempt()).isEqualTo(job.getAttempt() + 1);
                int resumed = run(spec, jobToken, next, false, log);
                verify(next, practice, work, item, started, resumed, log.toString(), false);
                assertThat(paidCalls(job))
                        .as("the new attempt reused the answered call")
                        .isEqualTo(paid);
            } else {
                int exit = run(spec, jobToken, job, false, log);
                verify(job, practice, work, item, started, exit, log.toString(), false);
            }
        } finally {
            custody.releaseJob(job.getId());
        }
    }

    private List<UUID> paidCalls(ReviewJob job) {
        return jdbc.query(
                """
                SELECT id FROM llm_usage_event WHERE workspace_id = ? AND review_id = ? ORDER BY id
                """,
                (row, index) -> Objects.requireNonNull(row.getObject(1, UUID.class)),
                job.getWorkspaceId(),
                job.getReviewId());
    }

    private int run(PracticeSandboxSpec spec, String token, ReviewJob job, boolean interrupt, StringBuilder log)
            throws IOException {
        var file = workDir.resolve("runner.log");
        try (var runner = LiveRunnerWorkspace.runner(workDir, spec, "http://127.0.0.1:" + gateway.port(), token)
                .withEnv("LIVE_REVIEW_RUN", job.getRunId().toString())
                .withEnv("LIVE_REVIEW_EPOCH", Integer.toString(ReviewRunKind.epoch(job.getAttempt())))
                .withEnv("LIVE_INTERRUPT", Boolean.toString(interrupt))) {
            // The interrupted process must be a child. Linux protects a PID namespace's init from signals.
            if (interrupt)
                runner.withCreateContainerCmdModifier(command ->
                        Objects.requireNonNull(command.getHostConfig()).withInit(true));
            int exit = LiveRunnerWorkspace.run(runner, file);
            log.append(Files.readString(file));
            return exit;
        }
    }

    private void verify(
            ReviewJob job,
            Practice practice,
            Work work,
            Fixture item,
            Instant started,
            int exit,
            String runnerLog,
            boolean interrupted) {
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(job.getWorkspaceId());
            ReviewJob ended = jobRepository.findById(job.getId()).orElseThrow();

            // The journal says why a workflow or a model call failed, and it is gone after this test.
            var calls = jdbc.queryForList(
                    "SELECT to_jsonb(step)::text FROM review_step step WHERE workspace_id = ? AND job_id = ? ORDER BY asked_at",
                    String.class,
                    job.getWorkspaceId(),
                    job.getId());
            var results = jdbc.queryForList("""
                SELECT person_account_id, outcome, summary, explanation FROM result
                WHERE workspace_id = ? AND review_id = ? AND practice_id = ?
                """, job.getWorkspaceId(), job.getReviewId(), practice.getId());
            var agents = jdbc.queryForMap("""
                SELECT count(*) AS calls, count(*) FILTER (WHERE status = 'SUCCEEDED' AND ended_at IS NOT NULL) AS answered
                FROM review_step WHERE workspace_id = ? AND job_id = ? AND kind = 'AGENT'
                """, job.getWorkspaceId(), job.getId());
            var usage = jdbc.queryForList("""
                SELECT model, sum(total_calls) AS calls, sum(input_tokens) AS input, sum(output_tokens) AS output,
                       sum(cache_read_tokens) AS cached, sum(cache_write_tokens) AS written FROM llm_usage_event
                WHERE workspace_id = ? AND review_id = ? GROUP BY model
                """, job.getWorkspaceId(), job.getReviewId());
            LOG.info(
                    "Live review {} {} attempt {} took {} with agents {}, usage {}, results {}",
                    work,
                    job.getReviewId(),
                    job.getAttempt(),
                    Duration.between(started, Instant.now()),
                    agents,
                    usage,
                    results);
            String diagnostic = "capture %s%n%s%n%s".formatted(ended.getCapture(), String.join("\n", calls), runnerLog);
            assertThat(exit).as("runner exit, %s", diagnostic).isEqualTo(interrupted ? 137 : 0);
            var capture = Objects.requireNonNull(ended.getCapture());
            assertThat(capture.has("manifest")).isFalse();
            assertThat(capture.path("sourceSummary").path("capturedAt").isString())
                    .isTrue();
            assertThat((Long) Objects.requireNonNull(agents.get("answered")))
                    .as("successful agent call, %s", diagnostic)
                    .isPositive();
            if (interrupted) {
                assertThat(agents).containsEntry("answered", 1L);
                assertThat(results).isEmpty();
                assertThat(ResultAdmissionService.isAdmitted(ended)).isFalse();
                return;
            }
            assertThat(usage).as("model usage, %s", diagnostic).isNotEmpty();
            var stored = assertThat(results).as("stored results for this practice, %s", diagnostic);
            if (item.people().isEmpty())
                stored.singleElement()
                        .satisfies(
                                row -> assertThat(row.get("person_account_id")).isNull());
            else
                stored.extracting(row -> row.get("person_account_id"))
                        .containsExactlyInAnyOrderElementsOf(item.people());
            assertThat(ResultAdmissionService.isAdmitted(ended))
                    .as("sealed review, %s", diagnostic)
                    .isTrue();
            assertThat(ended.getAdmissionAttempt()).isEqualTo(job.getAttempt());
        });
    }

    private Workspace workspace(User developer) {
        InstanceLlmSettings settings = instanceLlmSettings.findById((short) 1).orElseGet(() -> {
            InstanceLlmSettings created = new InstanceLlmSettings();
            created.setId((short) 1);
            return created;
        });
        settings.setAllowWorkspaceConnections(true);
        instanceLlmSettings.save(settings);

        String slug = "practice-script-live-" + System.nanoTime();
        Workspace workspace = createWorkspace(
                slug, "Practice script live", slug + "-org", AccountType.ORG, persistUser(slug + "-owner"));
        workspace.getFeatures().setPracticesEnabled(true);
        workspace = workspaces.saveAndFlush(workspace);
        ensureAdminMembership(workspace);
        ensureMembership(workspace, developer, Membership.WorkspaceRole.MEMBER);
        connectActivitySource(workspace, ensureGitHubProvider());
        return workspace;
    }

    private void bind(
            WorkspaceContext context,
            ModelPurpose purpose,
            LlmApiProtocol protocol,
            String baseUrl,
            String apiKey,
            String upstreamModelId) {
        String name = purpose.name().toLowerCase(Locale.ROOT).replace('_', '-');
        WorkspaceLlmConnection connection = connections.create(
                context,
                new CreateWorkspaceLlmConnectionRequestDTO(
                        null, name, baseUrl, protocol, LlmAuthMode.BEARER, apiKey, true, null));
        var settings = LiveModelSettings.fromSystemProperties();
        Long modelId = models.create(
                        context,
                        connection.getId(),
                        new CreateWorkspaceLlmModelRequestDTO(
                                null,
                                name,
                                upstreamModelId,
                                settings.contextWindow(),
                                settings.maxOutputTokens(),
                                settings.reasoningEffort(),
                                LlmDataOperator.PROVIDER,
                                null,
                                true,
                                PricingMode.PRICED,
                                new BigDecimal("0.10"),
                                new BigDecimal("0.40"),
                                // Some endpoints report cache reads and writes; an unknown rate leaves the row
                                // UNPRICED.
                                new BigDecimal("0.05"),
                                new BigDecimal("0.10"),
                                null,
                                null))
                .getId();
        bindings.upsertBinding(
                context, purpose, DataHandlingTier.CLOUD, new ModelAssignmentRequestDTO(null, modelId, null, true));
    }

    private PracticeVersionService.NewPractice practiceFor(long workspace, Work work) {
        String slug = work == Work.CHANGE ? "commit-subjects-explain-each-change" : "builtin-like";
        var kind = work.kind();
        WorkflowPin pin = null;
        PracticeDefinition definition = switch (work) {
            case CHANGE -> {
                var document = bundled.catalog().practices().stream()
                        .filter(entry -> entry.slug().equals(slug))
                        .findFirst()
                        .orElseThrow()
                        .definition();
                var folder = Objects.requireNonNull(document.workflow());
                pin = new WorkflowPin(workflows.save(workspace, folder.key(), folder.files(), null), folder.practice());
                yield document.definition();
            }
            case ISSUE, RESUME ->
                DefinitionTestFixtures.definition(
                        kind,
                        "Report a reproducible defect",
                        "Give steps to reproduce the defect. State the expected and the actual behavior.",
                        null);
            case THREAD ->
                DefinitionTestFixtures.definition(
                        kind,
                        "Explain a recommendation",
                        "When you propose a solution, explain why it solves the problem. Assess only this person's own messages.",
                        null);
            case DOCUMENT ->
                DefinitionTestFixtures.definition(
                        kind,
                        "Verify a restore",
                        "The restore guide must tell the operator how to verify the restored data and which result to expect.",
                        null);
            case BOARD -> DefinitionTestFixtures.capturedBoard();
        };
        return new PracticeVersionService.NewPractice(
                workspace, slug, kind, definition, null, 0, null, PracticeState.ACTIVE, null, pin);
    }

    private record Fixture(ItemRef item, @Nullable ItemVersion version, List<Long> people) {}

    private Fixture scm(Work work, Workspace workspace, User developer)
            throws IOException, InterruptedException, GitAPIException {
        Repository repository = new Repository();
        repository.setNativeId(System.nanoTime());
        repository.setProviderId(Objects.requireNonNull(ensureGitHubProvider().getId()));
        repository.setName("fixture");
        repository.setNameWithOwner("test/fixture");
        repository.setHtmlUrl("https://github.com/test/fixture");
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository = repositories.save(repository);
        var monitor = WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId());
        monitors.saveAndFlush(monitor);
        Instant now = Instant.now();
        var holder = itemWriter.importRoot(
                new ItemRegistration(workspace.getId(), new ItemKind("scm.repository"), repository.getId(), null, null),
                monitor.getConnectionId());
        if (work != Work.CHANGE) {
            issues.upsertCore(
                    System.nanoTime(),
                    repository.getProviderId(),
                    1,
                    "The cart drops the last item",
                    "Add two apples to the cart. Reload the page. I expect two apples, but the cart shows one.",
                    "OPEN",
                    null,
                    "https://github.com/test/fixture/issues/1",
                    false,
                    null,
                    0,
                    now,
                    now,
                    now,
                    developer.getId(),
                    repository.getId(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    /* sameItemOnly= */ false,
                    "OPEN");
            var issue =
                    issues.findByRepositoryIdAndNumber(repository.getId(), 1).orElseThrow();
            var item = itemWriter.upsert(
                    new ItemRegistration(workspace.getId(), work.kind(), issue.getId(), holder.itemId(), null));
            return new Fixture(item, null, List.of(accountId(developer)));
        }

        developer.setEmail(LiveRunnerWorkspace.COMMIT_EMAIL);
        userRepository.saveAndFlush(developer);
        LiveRunnerWorkspace.stageCartChange(workDir);
        var change =
                objectMapper.readTree(workDir.resolve(LiveCapturedTexts.CHANGE).toFile());
        String base = change.path("base_sha").asString();
        String head = change.path("head_sha").asString();
        // The invented repository is already local. Only the network fetch is replaced.
        var mirror = FABRIC_ROOT
                .resolve("mirrors")
                .resolve(Long.toString(workspace.getId()))
                .resolve(repository.getId() + ".git");
        try (var cloned = Git.cloneRepository()
                .setURI(workDir.resolve(SandboxLayout.REPO_MOUNT_RELATIVE)
                        .toUri()
                        .toString())
                .setDirectory(mirror.toFile())
                .setBare(true)
                .call()) {
            assertThat(Objects.requireNonNull(cloned.getRepository().resolve("HEAD"))
                            .name())
                    .isEqualTo(head);
        }
        doNothing().when(git).fetch(any());
        pullRequests.upsertCore(
                System.nanoTime(),
                Objects.requireNonNull(ensureGitHubProvider().getId()),
                1,
                TITLE,
                BODY,
                "OPEN",
                null,
                "https://github.com/test/fixture/pull/1",
                false,
                null,
                0,
                now,
                now,
                now,
                developer.getId(),
                repository.getId(),
                null,
                null,
                false,
                false,
                1,
                10,
                0,
                1,
                null,
                null,
                null,
                SOURCE_BRANCH,
                "main",
                head,
                base,
                null,
                null,
                /* sameItemOnly= */ false,
                "OPEN");
        long pullRequestId = Objects.requireNonNull(pullRequests
                .findByRepositoryIdAndNumber(repository.getId(), 1)
                .orElseThrow()
                .getId());
        var item = itemWriter.upsert(
                new ItemRegistration(workspace.getId(), work.kind(), pullRequestId, holder.itemId(), null));
        return new Fixture(item, null, List.of(accountId(developer)));
    }

    private Fixture board(Workspace workspace, long author) {
        boards.takesBoardReviews(workspace, true);
        jdbc.update("UPDATE account SET ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?", author);
        long board = BoardRows.board(workspace.getId());
        var version = boards.version(
                workspace,
                board,
                author,
                "After the payment clears, send a receipt. If payment fails, ask for a different card.");
        var item = itemWriter.upsert(new ItemRegistration(workspace.getId(), Work.BOARD.kind(), board, null, null));
        return new Fixture(item, new ItemVersion(version.toString(), null), List.of());
    }

    private Fixture document(Workspace workspace, long author) {
        var connection = OutlineTestFixtures.connection(providers, workspace);
        link(
                author,
                IdentityProviderType.OUTLINE,
                "https://wiki.example.com",
                Objects.requireNonNull(connection.getProviderAccountId()),
                "creator");
        var document = new OutlineDocument();
        document.setWorkspaceId(workspace.getId());
        document.setConnectionId(connection.getId());
        document.setDocumentId("restore");
        document.setSlug("restore");
        document.setTitle("Restore the cart database");
        document.setCollectionId("guides");
        document.setBodyMarkdown("Stop the cart service. Run restore.sh with the last backup. "
                + "Compare the row count in the orders table to the count in the backup manifest. "
                + "Start the service only if the two counts match.");
        document.setContentHash(ProvenanceDigest.sha256Hex(
                Objects.requireNonNull(document.getBodyMarkdown()).getBytes(StandardCharsets.UTF_8)));
        document.setCreatedBySubject("creator");
        document.setCreatedByName("Mira");
        document = documents.saveAndFlush(document);
        var item = itemWriter.upsert(
                new ItemRegistration(workspace.getId(), Work.DOCUMENT.kind(), document.getId(), null, null));
        return new Fixture(item, null, List.of(author));
    }

    private Fixture thread(Workspace workspace, long first) {
        User developer = persistUser("practice-script-live-teammate");
        ensureMembership(workspace, developer, Membership.WorkspaceRole.MEMBER);
        long second = accountId(developer);
        long id = workspace.getId();
        String team = "TLIVE";
        var connection = new Connection(id, IntegrationKind.SLACK, new SlackConfig(team, null, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        providers.saveAndFlush(connection);
        link(first, IdentityProviderType.SLACK, "https://slack.com", team, "U1");
        link(second, IdentityProviderType.SLACK, "https://slack.com", team, "U2");
        var slack = new SlackThreadTestSupport(jdbc, connection.getId());
        slack.seedChannel(id, team, "C1", "ACTIVE");
        slack.seedThread(id, "C1", "1700000000.000000", "1700000001.000000", 2, "{" + first + "," + second + "}");
        message(
                id,
                connection.getId(),
                team,
                first,
                "U1",
                "1700000000.000000",
                "I suggest we retry a timed-out payment because the bank sometimes replies late.");
        message(id, connection.getId(), team, second, "U2", "1700000001.000000", "Use an idempotency key.");
        long thread = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM slack_thread WHERE workspace_id=? AND slack_channel_id=? AND slack_thread_ts=?",
                Long.class,
                id,
                "C1",
                "1700000000.000000"));
        var item = itemWriter.importRoot(
                new ItemRegistration(id, Work.THREAD.kind(), thread, null, null), connection.getId());
        return new Fixture(item, null, List.of(first, second));
    }

    private void message(
            long workspace, long connectionId, String team, long author, String subject, String ts, String text) {
        var message = new SlackMessage();
        message.setWorkspaceId(workspace);
        message.setSlackTeamId(team);
        message.setConnectionId(connectionId);
        message.setSlackChannelId("C1");
        message.setSlackTs(ts);
        message.setSlackThreadTs("1700000000.000000");
        message.setAuthorSlackUserId(subject);
        message.setAuthorAccountId(author);
        message.setText(text);
        messages.saveAndFlush(message);
    }

    private void link(long account, IdentityProviderType type, String url, String team, String subject) {
        var provider = gitProviderRepository
                .findByTypeAndServerUrl(type, url)
                .orElseGet(() -> gitProviderRepository.save(new IdentityProvider(type, url)));
        var identity = new Identity();
        identity.setAccount(accountRepository.findById(account).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(subject);
        identity.setProviderTeamId(team);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
    }

    private ReviewJob runningJob(Fixture fixture, Practice practice, long actor) {
        var item = fixture.item();
        var reviewId = reviews.request(ReviewRequest.builder()
                .workspaceId(item.workspaceId())
                .itemId(item.itemId())
                .kind(ReviewKind.ITEM)
                .version(fixture.version())
                .origin(ReviewOrigin.REQUEST)
                .requestedById(actor)
                .practiceIds(List.of(practice.getId()))
                .audience(item.kind().isCapturedWork() ? ReviewAudience.BOARD : ReviewAudience.PERSONAL)
                .build());
        var review = reviews.find(item.workspaceId(), reviewId).orElseThrow();
        UUID jobId = reviewQueue.enqueue(
                review,
                item.itemId(),
                review.practices().stream()
                        .map(selected -> new ReviewAssignmentId(reviewId, selected.practiceId(), item.itemId()))
                        .toList());
        var job = claim(item.workspaceId(), reviewId);
        assertThat(job.getId()).isEqualTo(jobId);
        return job;
    }

    private ReviewJob claim(long workspace, UUID review) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var lease = runs.claimSubject(workspace, ReviewRunKind.subject(review), Set.of(AgentRunKind.REVIEW))
                    .orElseThrow();
            var job = claims.claimLeased(lease.fence()).orElseThrow().job();
            // The test runner has no worker heartbeat.
            RuntimeJobTestData.leaseUntil(jdbc, job, Instant.now().plus(Duration.ofMinutes(30)));
            return job;
        }));
    }

    // Warm self-hosted models before script deadlines; model startup can exceed the deadline.
    private void warmUp(LiveLlmCredentials host) throws IOException, InterruptedException {
        var body = Map.of(
                "model", host.model(), "messages", List.of(Map.of("role", "user", "content", "Hi")), "max_tokens", 1);
        var request = HttpRequest.newBuilder(URI.create(host.baseUrl().replaceAll("/+$", "") + "/chat/completions"))
                .timeout(Duration.ofMinutes(4))
                .header("Authorization", "Bearer " + host.apiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(objectMapper.writeValueAsBytes(body)))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertThat(client.send(request, HttpResponse.BodyHandlers.discarding())
                            .statusCode())
                    .isEqualTo(200);
        }
    }

    private static Path temporaryDirectory(String prefix) {
        try {
            return Files.createTempDirectory(prefix);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
