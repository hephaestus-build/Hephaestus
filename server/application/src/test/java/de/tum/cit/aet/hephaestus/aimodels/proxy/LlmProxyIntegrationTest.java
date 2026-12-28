package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sun.management.ThreadMXBean;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.LlmProperties;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptKeyFixtures;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptSigningKey;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenVerifier;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.gateway.GatewayLimits;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxGatewayConnector;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunArgumentResolver;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling.PracticeSession;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling.StepRefused;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SandboxOwnerFixtures;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.EgressPolicy;
import de.tum.cit.aet.hephaestus.aimodels.catalog.InstanceLlmSettingsRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmAuthMode;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPermitRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPool;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolProperties;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnection;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionHealth;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver.ConnectionRef;
import de.tum.cit.aet.hephaestus.aimodels.catalog.ModelVisibility;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmConnection;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.aimodels.productfeedback.DraftReportRunFixture;
import de.tum.cit.aet.hephaestus.aimodels.productfeedback.drafting.ProductFeedbackDrafts;
import de.tum.cit.aet.hephaestus.aimodels.proxy.drafting.ProductFeedbackDraftCalls;
import de.tum.cit.aet.hephaestus.aimodels.usage.BudgetFixtures;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetHeadroom;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetHold;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRepricingSweeper;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorCallFixtures;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.call.ReviewCallFixtures;
import de.tum.cit.aet.hephaestus.reviews.job.RefusalOutcome;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobInput;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.job.SandboxReviewClaims;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepFixtures;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.NodeScript;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class LlmProxyIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private SystemSecrets systemSecrets;

    @Autowired
    private ApplicationContext beans;

    private static final String PRACTICE = "comment-quality";

    /** The output limit that the fixture jobs freeze for their chat model. */
    private static final int CHAT_OUTPUT_LIMIT = 4096;

    @Autowired
    private SqlStatementCounter statements;

    @Autowired
    private LlmBudgetService liveBudgetService;

    @Autowired
    private LlmUsageEventRepository usageEvents;

    @Autowired
    private LlmUsageRepricingSweeper repricing;

    @Autowired
    private InstanceLlmSettingsRepository egressSettings;

    @Autowired
    private WorkspaceLlmConnectionRepository workspaceConnections;

    @Autowired
    private WorkspaceLlmModelRepository workspaceModels;

    @Autowired
    private ReviewSnapshotQuery reviewSnapshots;

    @Autowired
    private ReviewJobRepository jobRepository;

    @Autowired
    private AgentRuns agentRuns;

    @Autowired
    private AgentRunAuthority runAuthority;

    @Autowired
    private WorkspaceModelAssignmentRepository modelAssignmentRepository;

    @Autowired
    private LlmConnectionRepository connectionRepository;

    @Autowired
    private LlmModelRepository modelRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private LlmModelResolver modelResolver;

    /** This test's worker key: the worker role, which signs attempt tokens, is off in the test context. */
    private static final AttemptSigningKey KEY = AttemptSigningKey.generate();

    private final AttemptTokenVerifier jwtVerifier =
            new AttemptTokenVerifier(AttemptKeyFixtures.keyring(KEY), new SimpleMeterRegistry());

    private final AttemptTokenIssuer jwtIssuer = new AttemptTokenIssuer(AttemptKeyFixtures.keyring(KEY));

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private LlmUsageRecorder usageRecorder;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private LlmCallPoolRepository callPools;

    @Autowired
    private LlmCallPermitRepository callRows;

    @Autowired
    private ProductFeedbackDraftCalls draftCalls;

    @Autowired
    private LlmAdmissionService modelAdmission;

    @Autowired
    private LlmModelPriceRepository modelPrices;

    @Autowired
    private AccountRepository accounts;

    private JobTokenAuthenticationFilter filter;
    private Workspace workspace;
    private SimpleMeterRegistry meterRegistry;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private PracticeReviewProperties reviewLimits;

    private final List<Practice> practices = new ArrayList<>();

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        meterRegistry = new SimpleMeterRegistry();
        filter = new JobTokenAuthenticationFilter(
                ReviewCallFixtures.attempts(jobRepository, agentRuns),
                agentRuns,
                jwtVerifier,
                null,
                Map.of(),
                Mockito.mock(ProxyAccounting.class));
        User owner = persistUser("proxy-owner");
        workspace = createWorkspace("proxy-ws", "Proxy Workspace", "proxy-org", AccountType.ORG, owner);
        practices.clear();
        for (String slug : List.of(PRACTICE, "test-coverage")) {
            var kind = new ItemKind("scm.pull_request");
            // About no role, so that an assignment of it can also name nobody.
            var definition = DefinitionTestFixtures.withAbout(
                    DefinitionTestFixtures.definition(kind, slug, "Review the work.", null), null);
            practices.add(versions.create(
                    new PracticeVersionService.NewPractice(workspace.getId(), slug, kind, definition, null, 0, null)));
        }
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @CsvSource({
        "OPENAI_COMPLETIONS,false",
        "ANTHROPIC_MESSAGES,false",
        "OPENAI_RESPONSES,false",
        "OPENAI_COMPLETIONS,true",
        "ANTHROPIC_MESSAGES,true",
        "OPENAI_RESPONSES,true"
    })
    void shouldProbeDisabledModelsThroughTheProxyWithTheirRealScopeAndLedger(LlmApiProtocol protocol, boolean byo)
            throws Exception {
        try (var upstream = new MockWebServer()) {
            upstream.start();
            String answer = switch (protocol) {
                case ANTHROPIC_MESSAGES -> "{\"content\":[],\"usage\":{\"input_tokens\":12,\"output_tokens\":3}}";
                case OPENAI_COMPLETIONS -> "{\"choices\":[],\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":3}}";
                case OPENAI_RESPONSES -> "{\"output\":[],\"usage\":{\"input_tokens\":12,\"output_tokens\":3}}";
            };
            upstream.enqueue(new MockResponse.Builder()
                    .addHeader("Content-Type", "application/json")
                    .body(answer)
                    .build());
            upstream.enqueue(new MockResponse.Builder()
                    .code(422)
                    .addHeader("Content-Type", "application/json")
                    .body("{}")
                    .build());
            ConnectionRef ref = probeModel(upstream, protocol, byo);
            var capacity = LlmCallPermitsTestFixtures.admitting();
            var policy = probePolicy();
            var proxy = proxyService(
                    guardedClient(),
                    liveBudgetService,
                    capacity,
                    new ConversationCallProperties(Duration.ofMinutes(5), Duration.ofMinutes(2)),
                    policy);
            var gateway = new LlmModelProbeGateway(proxy, objectMapper, policy, new ProxyBudgetGate(liveBudgetService));
            UUID probe = UUID.randomUUID();
            var body = objectMapper.createObjectNode().put("model", "stale-probe-alias");
            body.putArray("messages").addObject().put("role", "user").put("content", "Call probe.");
            String outputField = switch (protocol) {
                case ANTHROPIC_MESSAGES -> "max_tokens";
                case OPENAI_COMPLETIONS -> "max_completion_tokens";
                case OPENAI_RESPONSES -> "max_output_tokens";
            };
            body.put(outputField, Integer.MAX_VALUE);
            assertThat(gateway.call(probe, ref, protocol, body).status()).isEqualTo(200);
            assertThat(gateway.call(probe, ref, protocol, body).status()).isEqualTo(422);
            var sent = Objects.requireNonNull(upstream.takeRequest(5, TimeUnit.SECONDS));
            assertThat(sent.getUrl().encodedPath()).isEqualTo(protocol.upstreamPath());
            assertThat(sent.getHeaders().get("Authorization"))
                    .isEqualTo(
                            byo || protocol == LlmApiProtocol.ANTHROPIC_MESSAGES ? null : "Bearer synthetic-probe-key");
            assertThat(sent.getHeaders().get("x-api-key"))
                    .isEqualTo(!byo && protocol == LlmApiProtocol.ANTHROPIC_MESSAGES ? "synthetic-probe-key" : null);
            var actualBody =
                    objectMapper.readTree(Objects.requireNonNull(sent.getBody()).utf8());
            assertThat(actualBody.path("model").asString()).isEqualTo("live-probe-model");
            assertThat(actualBody.path(outputField).asInt()).isEqualTo(LlmModelProbeGateway.MAX_OUTPUT_TOKENS);
            var rows = jdbc.queryForList(
                    "SELECT * FROM llm_usage_event WHERE source_type='PROBE' AND source_id=? ORDER BY id", probe);
            assertThat(rows).hasSize(2);
            for (var row : rows) {
                assertThat(row.get("workspace_id")).isEqualTo(byo ? workspace.getId() : null);
                assertThat(row.get("funding_source")).isEqualTo(byo ? "WORKSPACE" : "INSTANCE");
                assertThat(row.get("run_id")).isNull();
                assertThat(row.get("lease_epoch")).isNull();
                assertThat(row.get("action_id")).isNull();
                assertThat(row.get("applied_instance_model_id")).isEqualTo(byo ? null : ref.modelId());
                assertThat(row.get("settle_after")).isNotNull();
                assertThat(row.get("call_state")).isEqualTo("ENDED");
            }
            assertThat(rows.getFirst().get("input_tokens")).isEqualTo(12L);
            assertThat(rows.getFirst().get("output_tokens")).isEqualTo(3L);
            assertThat(rows.getFirst().get("measurement_verification")).isEqualTo("VERIFIED");
            assertThat(rows.getFirst().get("pricing_state")).isEqualTo("UNPRICED");
            assertThat(rows.getFirst().get("call_failure")).isNull();
            assertThat(rows.getFirst().get("failed_at")).isNull();
            assertThat(rows.getLast().get("input_tokens")).isEqualTo(0L);
            assertThat(rows.getLast().get("pricing_state")).isEqualTo("NO_CHARGE");
            assertThat((BigDecimal) rows.getLast().get("cost_usd")).isZero();
            var failed = objectMapper.readTree(
                    Objects.requireNonNull(rows.getLast().get("call_failure")).toString());
            assertThat(failed.path("kind").asString()).isEqualTo("upstream_status");
            assertThat(failed.path("status").asInt()).isEqualTo(422);
            assertThat(rows.getLast().get("failed_at")).isNotNull();
            if (byo) {
                assertThat(liveBudgetService.decide(workspace.getId()).workspaceFunded())
                        .isEqualTo(LlmBudgetBlockReason.NONE);
                var aggregate = usageEvents
                        .aggregateByJobType(
                                workspace.getId(),
                                Instant.now().minusSeconds(60),
                                Instant.now().plusSeconds(60))
                        .stream()
                        .filter(row -> row.getJobType().equals("MODEL_CAPABILITY_PROBE"))
                        .findFirst()
                        .orElseThrow();
                assertThat(aggregate.getTotalCalls()).isEqualTo(2);
                assertThat(aggregate.getInputTokens()).isEqualTo(12);
                assertThat(aggregate.getEvents()).isZero();
                assertThat(aggregate.getUnpricedEventCount()).isEqualTo(1);
                jdbc.update(
                        "UPDATE workspace_llm_model SET pricing_mode='PRICED',per_1m_input_usd=2,per_1m_output_usd=8 WHERE id=? AND workspace_id=?",
                        ref.modelId(),
                        workspace.getId());
                repricing.repriceNow();
                assertThat(liveBudgetService.decide(workspace.getId()).workspaceFunded())
                        .isEqualTo(LlmBudgetBlockReason.NONE);
            }
            if (!byo) {
                var otherConnection = connectionRepository.saveAndFlush(
                        LlmCatalogTestFixtures.connection("same-alias-" + UUID.randomUUID()));
                modelRepository.saveAndFlush(LlmCatalogTestFixtures.model(
                        otherConnection, "same-alias-" + UUID.randomUUID(), "live-probe-model"));
                var price = new LlmModelPrice();
                price.setModel(modelRepository
                        .findById(Objects.requireNonNull(ref.modelId()))
                        .orElseThrow());
                price.setPricingMode(PricingMode.PRICED);
                price.setPer1mInputUsd(new BigDecimal("2"));
                price.setPer1mOutputUsd(new BigDecimal("8"));
                price.setEffectiveFrom(Instant.now());
                modelPrices.saveAndFlush(price);
                repricing.repriceNow();
                assertThat(jdbc.queryForObject(
                                "SELECT cost_usd FROM llm_usage_event WHERE id=?",
                                BigDecimal.class,
                                rows.getFirst().get("id")))
                        .isEqualByComparingTo("0.000048");
            }
            Mockito.verify(capacity, Mockito.times(2))
                    .acquire(anyLong(), Mockito.eq(AgentRunBand.BACKGROUND), any(), any(), any());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void shouldRefuseAnUnpricedInstanceProbeButAdmitAFreeModelUnderAFiniteBudget(int cap) throws Exception {
        BudgetFixtures.installation(jdbc, BigDecimal.valueOf(cap));
        try (var upstream = new MockWebServer()) {
            upstream.start();
            upstream.enqueue(new MockResponse.Builder()
                    .addHeader("Content-Type", "application/json")
                    .body("{\"choices\":[],\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":3}}")
                    .build());
            var ref = probeModel(upstream, LlmApiProtocol.OPENAI_COMPLETIONS, false);
            var gateway = probeGateway(new LlmConnectionHealth(CircuitBreakerRegistry.ofDefaults()));
            UUID probe = UUID.randomUUID();
            var blocked = gateway.call(probe, ref, LlmApiProtocol.OPENAI_COMPLETIONS, probeBody());
            assertThat(blocked.refusal()).isEqualTo("BUDGET");
            assertThat(blocked.body())
                    .isEqualTo("The installation budget blocked this test. Check AI models → Usage and budget.");
            assertThat(upstream.getRequestCount()).isZero();
            String sql = "SELECT pricing_state FROM llm_usage_event WHERE source_type='PROBE' AND source_id=?";
            assertThat(jdbc.queryForList(sql, String.class, probe)).isEmpty();
            var price = new LlmModelPrice();
            price.setModel(modelRepository
                    .findById(Objects.requireNonNull(ref.modelId()))
                    .orElseThrow());
            price.setPricingMode(PricingMode.NO_CHARGE);
            price.setNote("Self-hosted");
            price.setEffectiveFrom(Instant.now());
            modelPrices.saveAndFlush(price);
            assertThat(gateway.call(probe, ref, LlmApiProtocol.OPENAI_COMPLETIONS, probeBody())
                            .status())
                    .isEqualTo(200);
            assertThat(jdbc.queryForList(sql, String.class, probe)).containsExactly("NO_CHARGE");
        }
    }

    private ConnectionRef probeModel(MockWebServer upstream, LlmApiProtocol protocol, boolean byo) {
        ConnectionRef ref;
        if (byo) {
            var connection = new WorkspaceLlmConnection();
            connection.setWorkspaceId(workspace.getId());
            connection.setSlug("probe-" + UUID.randomUUID());
            connection.setDisplayName("Synthetic probe");
            connection.setBaseUrl(upstream.url("/").toString());
            connection.setApiProtocol(protocol);
            connection.setEnabled(false);
            connection = workspaceConnections.saveAndFlush(connection);
            var model = new WorkspaceLlmModel();
            model.setWorkspaceId(workspace.getId());
            model.setConnection(connection);
            model.setSlug("probe-" + UUID.randomUUID());
            model.setDisplayName("Synthetic probe");
            model.setUpstreamModelId("live-probe-model");
            model.setEnabled(false);
            model = workspaceModels.saveAndFlush(model);
            ref = new ConnectionRef(UsageFundingSource.WORKSPACE, connection.getId(), model.getId(), workspace.getId());
        } else {
            var connection = LlmCatalogTestFixtures.connection("probe-" + UUID.randomUUID());
            connection.setBaseUrl(upstream.url("/").toString());
            connection.setApiProtocol(protocol);
            connection.replaceApiKey("synthetic-probe-key", systemSecrets);
            connection.setEnabled(false);
            connection = connectionRepository.saveAndFlush(connection);
            var model = modelRepository.saveAndFlush(LlmCatalogTestFixtures.model(
                    connection, "probe-" + UUID.randomUUID(), "live-probe-model", ModelVisibility.GRANTED, false));
            ref = new ConnectionRef(UsageFundingSource.INSTANCE, connection.getId(), model.getId(), null);
        }
        return ref;
    }

    private ProxyRequestPolicy probePolicy() {
        return new ProxyRequestPolicy(
                draftCalls,
                modelResolver,
                new EgressPolicy(
                        egressSettings,
                        new LlmProperties(
                                "",
                                new LlmProperties.Egress(true, List.of(), false),
                                new LlmProperties.Fx(LlmProperties.ECB_DAILY_URL))),
                // A probe has no attempt, so it asks no owner.
                CallOwnerFixtures.owners());
    }

    private LlmModelProbeGateway probeGateway(LlmConnectionHealth health) {
        var policy = probePolicy();
        return new LlmModelProbeGateway(
                proxyService(
                        guardedClient(),
                        liveBudgetService,
                        LlmCallPermitsTestFixtures.admitting(),
                        new ConversationCallProperties(Duration.ofMinutes(5), Duration.ofMinutes(2)),
                        policy,
                        health),
                objectMapper,
                policy,
                new ProxyBudgetGate(liveBudgetService));
    }

    private ObjectNode probeBody() {
        var body = objectMapper
                .createObjectNode()
                .put("model", "test-alias")
                .put("max_completion_tokens", LlmModelProbeGateway.MAX_OUTPUT_TOKENS);
        body.putArray("messages").addObject().put("role", "user").put("content", "Call probe.");
        return body;
    }

    /** Only a 401 is about the key. The first one stays, so the page can say since when. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepSinceWhenTheProviderRefusesTheKeyUntilACallSucceeds(boolean byo) throws Exception {
        BudgetFixtures.installation(jdbc, null);
        try (var upstream = new MockWebServer()) {
            upstream.start();
            for (int status : List.of(200, 403, 500, 401, 401, 500, 200))
                upstream.enqueue(new MockResponse.Builder()
                        .code(status)
                        .addHeader("Content-Type", "application/json")
                        .body("{}")
                        .build());
            var ref = keyedProbeModel(upstream, byo);
            var gateway = probeGateway(new LlmConnectionHealth(CircuitBreakerRegistry.ofDefaults()));
            Timestamp changedByAnAdmin = connectionTime(ref, "updated_at");

            for (int status : List.of(200, 403, 500)) {
                assertThat(probe(gateway, ref)).isEqualTo(status);
                assertThat(connectionTime(ref, "key_refused_at")).isNull();
            }
            assertThat(probe(gateway, ref)).isEqualTo(401);
            Timestamp first = connectionTime(ref, "key_refused_at");
            assertThat(first).isNotNull();
            for (int status : List.of(401, 500)) {
                assertThat(probe(gateway, ref)).isEqualTo(status);
                assertThat(connectionTime(ref, "key_refused_at")).isEqualTo(first);
            }
            assertThat(probe(gateway, ref)).isEqualTo(200);
            assertThat(connectionTime(ref, "key_refused_at")).isNull();
            assertThat(connectionTime(ref, "updated_at")).isEqualTo(changedByAnAdmin);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldNotBlameTheNewKeyWhenTheRefusedCallUsedTheEarlierOne(boolean byo) throws Exception {
        try (var upstream = new MockWebServer()) {
            upstream.start();
            var ref = keyedProbeModel(upstream, byo);
            var earlier = Objects.requireNonNull(modelResolver.resolveProbeCredential(ref));
            replaceKey(ref, "synthetic-replacement-key");

            modelResolver.answered(ref, earlier, 401);
            assertThat(connectionTime(ref, "key_refused_at")).isNull();

            modelResolver.answered(ref, Objects.requireNonNull(modelResolver.resolveProbeCredential(ref)), 401);
            assertThat(connectionTime(ref, "key_refused_at")).isNotNull();
        }
    }

    /** A call can wait for a free place while another call with the same credential gets its answer. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldCompareAnAnswerWithWhatOtherCallsStoredSinceTheCallBegan(boolean byo) throws Exception {
        try (var upstream = new MockWebServer()) {
            upstream.start();
            var ref = keyedProbeModel(upstream, byo);
            var waiting = Objects.requireNonNull(modelResolver.resolveProbeCredential(ref));

            modelResolver.answered(ref, Objects.requireNonNull(modelResolver.resolveProbeCredential(ref)), 401);
            var waitingSinceTheRefusal = Objects.requireNonNull(modelResolver.resolveProbeCredential(ref));
            modelResolver.answered(ref, waiting, 200);
            assertThat(connectionTime(ref, "key_refused_at")).isNull();

            modelResolver.answered(ref, waitingSinceTheRefusal, 401);
            assertThat(connectionTime(ref, "key_refused_at")).isNotNull();
        }
    }

    private ConnectionRef keyedProbeModel(MockWebServer upstream, boolean byo) {
        var ref = probeModel(upstream, LlmApiProtocol.OPENAI_COMPLETIONS, byo);
        replaceKey(ref, "synthetic-stored-key");
        return ref;
    }

    private void replaceKey(ConnectionRef ref, String key) {
        long id = Objects.requireNonNull(ref.connectionId());
        if (ref.scope() == UsageFundingSource.WORKSPACE) {
            var connection = workspaceConnections.findById(id).orElseThrow();
            connection.replaceApiKey(key, systemSecrets);
            workspaceConnections.saveAndFlush(connection);
        } else {
            var connection = connectionRepository.findById(id).orElseThrow();
            connection.replaceApiKey(key, systemSecrets);
            connectionRepository.saveAndFlush(connection);
        }
    }

    private int probe(LlmModelProbeGateway gateway, ConnectionRef ref) throws Exception {
        return gateway.call(UUID.randomUUID(), ref, LlmApiProtocol.OPENAI_COMPLETIONS, probeBody())
                .status();
    }

    private @Nullable Timestamp connectionTime(ConnectionRef ref, String column) {
        String table = ref.scope() == UsageFundingSource.WORKSPACE ? "workspace_llm_connection" : "llm_connection";
        return jdbc.queryForObject(
                "SELECT " + column + " FROM " + table + " WHERE id = ?", Timestamp.class, ref.connectionId());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 20})
    void shouldRefuseAnUnpricedCappedProbeBeforeEgressWithoutAddingUnknownSpend(int cap) throws Exception {
        try (var upstream = new MockWebServer()) {
            upstream.start();
            var ref = probeModel(upstream, LlmApiProtocol.OPENAI_COMPLETIONS, true);
            WorkspaceTestFixtures.inWorkspace(
                    jdbc,
                    workspace.getId(),
                    boundJdbc -> boundJdbc.update(
                            "UPDATE llm_budget SET monthly_usd = ?, origin = NULL WHERE workspace_id = ? AND purse = 'WORKSPACE'",
                            cap,
                            workspace.getId()));
            var gateway = probeGateway(new LlmConnectionHealth(CircuitBreakerRegistry.ofDefaults()));
            UUID probe = UUID.randomUUID();
            assertThat(gateway.call(probe, ref, LlmApiProtocol.OPENAI_COMPLETIONS, probeBody())
                            .status())
                    .isEqualTo(429);
            assertThat(upstream.getRequestCount()).isZero();
            assertThat(jdbc.queryForList(
                            "SELECT id FROM llm_usage_event WHERE source_type='PROBE' AND source_id=?", probe))
                    .isEmpty();
            assertThat(liveBudgetService.decide(workspace.getId()).workspaceFunded())
                    .isEqualTo(cap == 0 ? LlmBudgetBlockReason.EXHAUSTED : LlmBudgetBlockReason.NONE);
        }
    }

    /**
     * An admitted mentor call leaves only inside the attempt's dispatch fence, on the real routing service and ledger,
     * and its ledger row names the attempt, its lease epoch and the review it answers, with a recovery deadline. A fence
     * that ends the attempt keeps the request from leaving, and a write fence that refuses the owner, as an erasure's
     * does, opens no row at all.
     */
    @Test
    void shouldSendAMentorCallOnlyInsideItsFenceAndBillItToTheAttemptAndItsReview() throws Exception {
        try (var upstream = new MockWebServer()) {
            upstream.start();
            upstream.enqueue(new MockResponse.Builder()
                    .addHeader("Content-Type", "application/json")
                    .body(ONE_DOLLAR_ANSWER)
                    .build());
            var ref = probeModel(upstream, LlmApiProtocol.OPENAI_COMPLETIONS, true);
            jdbc.update("UPDATE workspace_llm_connection SET enabled=true WHERE id=?", ref.connectionId());
            jdbc.update(
                    "UPDATE workspace_llm_model SET enabled=true,pricing_mode='PRICED',per_1m_input_usd=2,"
                            + "per_1m_output_usd=8 WHERE id=? AND workspace_id=?",
                    ref.modelId(),
                    workspace.getId());
            UUID review = reviewJob(upstream.url("/").toString()).getReviewId();
            UUID attempt = UUID.randomUUID();
            long model = Objects.requireNonNull(ref.modelId());
            long connection = Objects.requireNonNull(ref.connectionId());
            var sources = mock(MentorCallSources.class);
            when(sources.source(attempt, 2))
                    .thenReturn(
                            Optional.of(new MentorCallSources.Source(workspace.getId(), UUID.randomUUID(), review)));
            when(sources.holdForCall(attempt, 2)).thenReturn(true, true, false);
            var fence = mock(MentorDispatchFence.class);
            when(fence.send(
                            eq(attempt),
                            eq(2L),
                            eq(FrozenRoute.workspace(workspace.getId(), ModelCatalog.WORKSPACE, model, connection)),
                            eq(ReviewModelCalls.Session.TEAM),
                            any()))
                    .thenAnswer(call -> {
                        call.<Runnable>getArgument(4).run();
                        return MentorDispatchFence.Admission.SENT;
                    })
                    .thenReturn(MentorDispatchFence.Admission.ENDED);
            ProxyRequestPolicy policy = mock(ProxyRequestPolicy.class);
            when(policy.refusal(any())).thenReturn(null);
            var service = proxyService(
                    guardedClient(),
                    liveBudgetService,
                    new ProxyParts(
                            LlmCallPermitsTestFixtures.admitting(),
                            new ConversationCallProperties(Duration.ofMinutes(5), Duration.ofMinutes(2)),
                            policy,
                            new LlmConnectionHealth(CircuitBreakerRegistry.ofDefaults()),
                            mock(AttemptCallGuard.class)),
                    sources,
                    fence);
            var routing = new ProxyRouting(
                    "mentor-attempt:" + attempt,
                    LlmApiProtocol.OPENAI_COMPLETIONS.wire(),
                    "",
                    UsageFundingSource.WORKSPACE,
                    connection,
                    model,
                    workspace.getId(),
                    new ProxyRouting.BilledAttempt(UsageSourceType.MENTOR_ATTEMPT, attempt, 2, null, workspace.getId()),
                    Instant.now().plusSeconds(60),
                    64L,
                    ReviewModelCalls.Session.TEAM.name());
            byte[] body = "{\"model\":\"any\",\"messages\":[{\"role\":\"user\",\"content\":\"Review.\"}]}"
                    .getBytes(StandardCharsets.UTF_8);

            var sent = Objects.requireNonNull(
                    service.serve(routing, LlmApiProtocol.OPENAI_COMPLETIONS, null, new HttpHeaders(), body, null));
            assertThat(sent.getStatusCode().value()).isEqualTo(200);
            assertThat(upstream.getRequestCount()).isOne();
            var row = jdbc.queryForMap(
                    "SELECT * FROM llm_usage_event WHERE source_type='MENTOR_ATTEMPT' AND source_id=?", attempt);
            assertThat(row)
                    .containsEntry("review_id", review)
                    .containsEntry("source_attempt", 2)
                    .containsEntry("workspace_id", workspace.getId())
                    .containsEntry("run_id", null);
            assertThat(row.get("settle_after")).isNotNull();
            assertThat((BigDecimal) row.get("cost_bound_usd")).isPositive();

            var ended = Objects.requireNonNull(
                    service.serve(routing, LlmApiProtocol.OPENAI_COMPLETIONS, null, new HttpHeaders(), body, null));
            assertThat(ended.getStatusCode().value()).isEqualTo(409);
            assertThat(upstream.getRequestCount())
                    .as("a fence that ended the attempt sends nothing")
                    .isOne();

            var refused = Objects.requireNonNull(
                    service.serve(routing, LlmApiProtocol.OPENAI_COMPLETIONS, null, new HttpHeaders(), body, null));
            assertThat(refused.getStatusCode().value()).isEqualTo(409);
            assertThat(upstream.getRequestCount()).isOne();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM llm_usage_event WHERE source_type='MENTOR_ATTEMPT' AND source_id=?",
                            Integer.class,
                            attempt))
                    .as("the refused hold opened no third row")
                    .isEqualTo(2);
        }
    }

    @Test
    void shouldKeepACappedWorkspaceUsableWhenAPricedProbeReportsNoUsage() throws Exception {
        try (var upstream = new MockWebServer()) {
            upstream.start();
            upstream.enqueue(new MockResponse.Builder()
                    .addHeader("Content-Type", "application/json")
                    .body("{}")
                    .build());
            var ref = probeModel(upstream, LlmApiProtocol.OPENAI_COMPLETIONS, true);
            WorkspaceTestFixtures.inWorkspace(
                    jdbc,
                    workspace.getId(),
                    boundJdbc -> boundJdbc.update(
                            "UPDATE llm_budget SET monthly_usd = 20, origin = NULL WHERE workspace_id = ? AND purse = 'WORKSPACE'",
                            workspace.getId()));
            jdbc.update(
                    "UPDATE workspace_llm_model SET pricing_mode='PRICED',per_1m_input_usd=2,per_1m_output_usd=8 WHERE id=? AND workspace_id=?",
                    ref.modelId(),
                    workspace.getId());
            UUID probe = UUID.randomUUID();
            var gateway = probeGateway(new LlmConnectionHealth(CircuitBreakerRegistry.ofDefaults()));
            assertThat(gateway.call(probe, ref, LlmApiProtocol.OPENAI_COMPLETIONS, probeBody())
                            .status())
                    .isEqualTo(200);
            var row =
                    jdbc.queryForMap("SELECT * FROM llm_usage_event WHERE source_type='PROBE' AND source_id=?", probe);
            assertThat(row.get("measurement_verification")).isEqualTo("UNVERIFIABLE");
            assertThat(row.get("pricing_state")).isEqualTo("UNPRICED");
            assertThat((BigDecimal) row.get("cost_bound_usd")).isPositive();
            assertThat(liveBudgetService.decide(workspace.getId()).workspaceFunded())
                    .isEqualTo(LlmBudgetBlockReason.NONE);
        }
    }

    @Test
    void shouldRespectConnectionHealthWithoutSamplingDiagnosticSuccessesAndFailures() throws Exception {
        BudgetFixtures.installation(jdbc, null);
        try (var upstream = new MockWebServer()) {
            upstream.start();
            for (int status : List.of(200, 500, 200, 500))
                upstream.enqueue(new MockResponse.Builder()
                        .code(status)
                        .addHeader("Content-Type", "application/json")
                        .body("{}")
                        .build());
            var ref = probeModel(upstream, LlmApiProtocol.OPENAI_COMPLETIONS, false);
            var registry = CircuitBreakerRegistry.ofDefaults();
            var health = new LlmConnectionHealth(registry);
            var gateway = probeGateway(health);
            UUID first = UUID.randomUUID();
            UUID second = UUID.randomUUID();
            assertThat(gateway.call(first, ref, LlmApiProtocol.OPENAI_COMPLETIONS, probeBody())
                            .status())
                    .isEqualTo(200);
            assertThat(gateway.call(first, ref, LlmApiProtocol.OPENAI_COMPLETIONS, probeBody())
                            .status())
                    .isEqualTo(500);
            assertThat(gateway.call(second, ref, LlmApiProtocol.OPENAI_COMPLETIONS, probeBody())
                            .status())
                    .isEqualTo(200);
            assertThat(gateway.call(second, ref, LlmApiProtocol.OPENAI_COMPLETIONS, probeBody())
                            .status())
                    .isEqualTo(500);
            assertThat(health.isOpen(ref.scope(), ref.connectionId())).isFalse();
            assertThat(registry.getAllCircuitBreakers())
                    .allSatisfy(breaker -> assertThat(breaker.getMetrics().getNumberOfBufferedCalls())
                            .isZero());
            for (int failure = 0; failure < 3; failure++)
                Objects.requireNonNull(health.acquire(ref.scope(), ref.connectionId()))
                        .failed(new IllegalStateException("Synthetic production failure"));
            assertThat(health.isOpen(ref.scope(), ref.connectionId())).isTrue();
            assertThat(gateway.call(UUID.randomUUID(), ref, LlmApiProtocol.OPENAI_COMPLETIONS, probeBody())
                            .status())
                    .isEqualTo(503);
            assertThat(upstream.getRequestCount()).isEqualTo(4);
        }
    }

    /**
     * The model's output limit is 100 tokens in each case: an admin's value; a quarter of the context window that the
     * provider reported, when no one set a maximum output; and an admin's value over a larger one the provider reported.
     * The proxy writes it into the call and holds the call's bound with it.
     */
    @ParameterizedTest
    @CsvSource({
        "200,100,ADMIN,false",
        "429,100,ADMIN,false",
        "200,0,ADMIN,false",
        "200,100,DISCOVERED,false",
        "200,100,OVERRIDE,false",
        "200,100,ADMIN,true"
    })
    void shouldDraftThroughTheInstanceResolverAndRecordTheRunClaim(
            int providerStatus, int dailyLimit, String limits, boolean budgetPaused) throws Exception {
        if (budgetPaused) BudgetFixtures.installation(jdbc, BigDecimal.ZERO);
        try (var upstream = new MockWebServer()) {
            upstream.start();
            upstream.enqueue(new MockResponse.Builder()
                    .code(providerStatus)
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Retry-After", "5")
                    .body(
                            providerStatus == 200
                                    ? "{\"choices\":[{\"message\":{\"content\":\"{}\"}}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":2}}"
                                    : "{\"error\":{\"message\":\"rate limit\"}}")
                    .build());
            var connection = LlmCatalogTestFixtures.connection("draft-live-" + UUID.randomUUID());
            connection.setBaseUrl(upstream.url("/v1").toString());
            connection = connectionRepository.saveAndFlush(connection);
            var model = modelRepository.saveAndFlush(LlmCatalogTestFixtures.model(
                    connection, "draft-live-" + UUID.randomUUID(), "draft-live", ModelVisibility.GRANTED, true));
            if (!limits.equals("DISCOVERED")) {
                model.setMaxOutputTokens(100);
                model = modelRepository.saveAndFlush(model);
            }
            if (!limits.equals("ADMIN")) {
                long connectionId = connection.getId();
                String upstreamId = model.getUpstreamModelId();
                Integer discoveredOutput = limits.equals("OVERRIDE") ? 5_000 : null;
                transactionTemplate.executeWithoutResult(
                        tx -> modelRepository.recordDiscoveredLimits(connectionId, upstreamId, 400, discoveredOutput));
                var stored = modelRepository.findById(model.getId()).orElseThrow();
                assertThat(stored.getDiscoveredContextWindow()).isEqualTo(400);
                assertThat(stored.getMaxOutputTokens()).isEqualTo(limits.equals("OVERRIDE") ? 100 : null);
            }
            var price = new LlmModelPrice();
            price.setModel(model);
            price.setPricingMode(PricingMode.PRICED);
            price.setPer1mInputUsd(new BigDecimal("2"));
            price.setPer1mOutputUsd(new BigDecimal("8"));
            price.setEffectiveFrom(Instant.now());
            modelPrices.saveAndFlush(price);
            var account = new Account();
            account.setDisplayName("Draft reporter");
            account = accounts.saveAndFlush(account);
            UUID report = UUID.randomUUID();
            jdbc.update("""
                INSERT INTO product_feedback(id,account_id,kind,message,submission_minute,created_at)
                VALUES (?,?,'BUG','Synthetic report',clock_timestamp(),clock_timestamp())
                """, report, account.getId());
            jdbc.update("""
                INSERT INTO product_feedback_filing(feedback_id,state,attempt,allow_public,risk_latch,input_tokens,output_tokens,file_disclosed,prompt_input,
                    created_at,updated_at,next_attempt_at)
                VALUES (?,'DRAFT_QUEUED',1,false,false,0,0,true,'Synthetic report',clock_timestamp(),clock_timestamp(),clock_timestamp())
                """, report);
            var oldDestination = jdbc.queryForList(
                    "SELECT llm_model_id,daily_draft_limit FROM product_feedback_destination WHERE id=1");
            jdbc.update("""
                INSERT INTO product_feedback_destination(id,llm_model_id,daily_draft_limit,paused,notice_version,updated_at)
                VALUES (1,?,?,false,1,clock_timestamp()) ON CONFLICT(id) DO UPDATE
                    SET llm_model_id=excluded.llm_model_id,daily_draft_limit=excluded.daily_draft_limit
                """, model.getId(), dailyLimit);
            try {
                var subject = new ProductFeedbackDrafts.Subject(report, 1);
                var lease = Objects.requireNonNull(transactionTemplate.execute(tx -> {
                    agentRuns.enqueueReportDraft(subject.key(), Duration.ofMinutes(10));
                    return agentRuns
                            .claimSubject(AgentRunRef.INSTANCE_SCOPE, subject.key(), Set.of(AgentRunKind.DRAFT_REPORT))
                            .orElseThrow();
                }));
                var proxy = proxyService(guardedClient(), uncapped(), LlmCallPermitsTestFixtures.admitting());
                var request = new MockHttpServletRequest("POST", "/internal/llm/chat/completions");
                request.setRemoteAddr("127.0.0.1");
                request.setAttribute(SandboxGatewayConnector.PEER_ATTRIBUTE, "127.0.0.1");
                var response = new MockHttpServletResponse();
                var sandboxOwner = SandboxOwnerFixtures.owner(beans, jwtIssuer);
                var sandbox =
                        sandboxOwner.ensure(AgentRunRef.INSTANCE_SCOPE, subject.key(), AgentSandboxKind.DRAFT_REPORT);
                var authFilter = new JobTokenAuthenticationFilter(
                        ReviewCallFixtures.attempts(jobRepository, agentRuns),
                        agentRuns,
                        jwtVerifier,
                        sandboxOwner,
                        Map.of(AgentRunKind.DRAFT_REPORT, DraftReportRunFixture.kind(beans)),
                        mock(ProxyAccounting.class));
                request.addHeader(
                        HttpHeaders.AUTHORIZATION,
                        "Bearer "
                                + jwtIssuer.issueForSandbox(
                                        sandbox.id(),
                                        sandbox.workspaceId(),
                                        sandbox.subjectKey(),
                                        Instant.now().plusSeconds(120)));
                request.addHeader(
                        SandboxRunArgumentResolver.RUN_HEADER, lease.runId().toString());
                request.addHeader(SandboxRunArgumentResolver.EPOCH_HEADER, Integer.toString(lease.epoch()));
                var headers = new HttpHeaders();
                headers.set(ProxyRouting.DRAFT_MODEL_HEADER, Long.toString(model.getId()));
                byte[] body = """
                        {"model":"draft-live","stream":true,"max_completion_tokens":1500,
                         "messages":[{"role":"user","content":"Draft"}]}
                        """.getBytes(StandardCharsets.UTF_8);
                AtomicReference<@Nullable ResponseEntity<?>> result = new AtomicReference<>();
                authFilter.doFilter(
                        request,
                        response,
                        (incoming, outgoing) -> result.set(proxy.proxy(request, response, headers, body)));
                if (budgetPaused) {
                    assertThat(Objects.requireNonNull(result.get()).getBody())
                            .asString()
                            .contains("draft_budget:");
                    assertThat(upstream.getRequestCount()).isZero();
                    assertThat(jdbc.queryForList("SELECT id FROM llm_usage_event WHERE run_id=?", lease.runId()))
                            .isEmpty();
                    assertThat(jdbc.queryForMap(
                                    "SELECT draft_admitted_at FROM product_feedback_filing WHERE feedback_id=?",
                                    report))
                            .containsEntry("draft_admitted_at", null);
                    assertThat(meterRegistry
                                    .get(AgentMetrics.LLM_BUDGET_BLOCKED)
                                    .tags("surface", "model_call", "cap", "installation")
                                    .counter()
                                    .count())
                            .isEqualTo(1);
                    return;
                }
                if (dailyLimit == 0) {
                    var refused = Objects.requireNonNull(result.get());
                    assertThat(refused.getStatusCode().value()).isEqualTo(429);
                    assertThat(refused.getHeaders().getFirst(LlmProxyService.REFUSAL_HEADER))
                            .isEqualTo("DRAFT_QUOTA");
                    assertThat(refused.getBody()).asString().contains("draft_quota:");
                    assertThat(upstream.getRequestCount()).isZero();
                    assertThat(meterRegistry
                                    .find(AgentMetrics.LLM_BUDGET_BLOCKED)
                                    .counter())
                            .isNull();
                    assertThat(jdbc.queryForObject(
                                    "SELECT count(*) FROM llm_usage_event WHERE run_id=?", Long.class, lease.runId()))
                            .isZero();
                    return;
                }
                if (providerStatus == 429) {
                    assertThat(Objects.requireNonNull(result.get()).getBody())
                            .asString()
                            .contains("draft_unavailable:");
                }
                assertThat(upstream.getRequestCount())
                        .as("proxy response: %s, authentication status: %s", result.get(), response.getStatus())
                        .isEqualTo(1);
                var sent = Objects.requireNonNull(upstream.takeRequest(5, TimeUnit.SECONDS));
                var forwarded = objectMapper.readTree(
                        Objects.requireNonNull(sent.getBody()).utf8());
                long output = forwarded.has("max_completion_tokens")
                        ? forwarded.path("max_completion_tokens").asLong()
                        : forwarded.path("max_tokens").asLong();
                assertThat(output).isEqualTo(100);
                var row = jdbc.queryForMap("SELECT * FROM llm_usage_event WHERE run_id=?", lease.runId());
                assertThat(row)
                        .containsEntry("workspace_id", null)
                        .containsEntry("practice_id", null)
                        .containsEntry("review_step_id", null)
                        .containsEntry("run_id", lease.runId())
                        .containsEntry("lease_epoch", lease.epoch())
                        .containsEntry("call_state", "ENDED");
                if (providerStatus == 200) {
                    assertThat(row).containsEntry("input_tokens", 10L).containsEntry("output_tokens", 2L);
                    assertThat((BigDecimal) row.get("cost_usd")).isEqualByComparingTo("0.000036");
                }
            } finally {
                SecurityContextHolder.clearContext();
                jdbc.update("DELETE FROM product_feedback WHERE id=?", report);
                if (oldDestination.isEmpty()) jdbc.update("DELETE FROM product_feedback_destination WHERE id=1");
                else
                    jdbc.update(
                            "UPDATE product_feedback_destination SET llm_model_id=?,daily_draft_limit=? WHERE id=1",
                            oldDestination.getFirst().get("llm_model_id"),
                            oldDestination.getFirst().get("daily_draft_limit"));
            }
        }
    }

    @Test
    void shouldAuthenticateRunningJobTokenAgainstPersistedRouting() throws Exception {
        ReviewJob job = runningJob(true);
        AuthenticationResult result = authenticate(tokenFor(job));

        assertThat(result.status()).isEqualTo(200);
        assertThat(result.authentication())
                .isNotNull()
                .extracting(Authentication::getPrincipal)
                .isInstanceOf(ProxyIdentity.class);
    }

    @Test
    void shouldRejectLegacyOpaqueJobToken() throws Exception {
        // Only scoped per-attempt worker JWTs authorize the proxy.
        runningJob(true);

        AuthenticationResult result = authenticate("retired-opaque-token");

        assertThat(result.status()).isEqualTo(401);
        assertThat(result.authentication()).isNull();
    }

    @Test
    void shouldRejectAnAttemptTokenThatAnotherWorkerSigned() throws Exception {
        ReviewJob job = runningJob(true);
        Instant work = Instant.now().plus(Duration.ofMinutes(5));

        AuthenticationResult result =
                authenticate(new AttemptTokenIssuer(AttemptKeyFixtures.keyring(AttemptSigningKey.generate()))
                        .issueForReview(
                                job.getId(),
                                job.getWorkspaceId(),
                                ReviewRunKind.epoch(job.getAttempt()),
                                Objects.requireNonNull(job.getRunId()),
                                work,
                                work.plus(Duration.ofMinutes(10))));

        assertThat(result.status()).isEqualTo(401);
        assertThat(result.authentication()).isNull();
    }

    @Test
    void shouldRejectJobJwtBoundToAnotherWorkspace() throws Exception {
        ReviewJob job = runningJob(true);

        Instant work = Instant.now().plus(Duration.ofMinutes(5));
        AuthenticationResult result = authenticate(jwtIssuer.issueForReview(
                job.getId(),
                workspace.getId() + 1,
                ReviewRunKind.epoch(job.getAttempt()),
                Objects.requireNonNull(job.getRunId()),
                work,
                work.plus(Duration.ofMinutes(10))));

        assertThat(result.status()).isEqualTo(401);
        assertThat(result.authentication()).isNull();
    }

    /**
     * Two sandboxes share a worker, so one holding the other's token must not become the other: the
     * route and the execution it bills both come from the row the token names.
     */
    @Test
    void shouldRouteEachJobTokenOnlyToTheJobThatMintedIt() throws Exception {
        ReviewJob first = runningJob(true);
        ReviewJob second = runningJob(true);

        ProxyRouting firstRouting = routingOf(authenticate(tokenFor(first)));
        ProxyRouting secondRouting = routingOf(authenticate(tokenFor(second)));

        assertThat(firstRouting.principalDescription()).isEqualTo("job:" + first.getId());
        assertThat(firstRouting.sourceId()).isEqualTo(first.getId());
        assertThat(secondRouting.principalDescription()).isEqualTo("job:" + second.getId());
        assertThat(secondRouting.sourceId()).isEqualTo(second.getId());
    }

    /**
     * A requeue starts a new attempt with its own token, so the one the dead attempt handed its
     * sandbox has to stop working — otherwise an orphaned container keeps spending on a row that has
     * already been re-admitted.
     */
    @Test
    void shouldRejectAJobTokenMintedForAnEarlierAttempt() throws Exception {
        ReviewJob job = runningJob(true);
        String earlierAttempt = tokenFor(job);
        RuntimeJobTestData.reclaim(jdbc, job);

        AuthenticationResult result = authenticate(earlierAttempt);

        assertThat(result.status()).isEqualTo(409);
        assertThat(result.authentication()).isNull();
    }

    @Test
    void shouldFailClosedWhenCatalogModelIsDisabled() {
        ReviewJob job = runningJob(false);
        long connectionId =
                job.getConfigSnapshot().path("model").get("connectionId").asLong();
        long modelId = job.getConfigSnapshot().path("model").get("modelId").asLong();

        assertThat(modelResolver.resolveProxyCredential(
                        new ConnectionRef(UsageFundingSource.INSTANCE, connectionId, modelId, workspace.getId())))
                .isNull();
    }

    @ParameterizedTest
    @CsvSource({"GET,''", "GET,/workspace", "GET,/frames", "POST,/result"})
    void shouldAuthorizeRuntimeRoutesOnlyForThePersistedWorkerAndAttempt(String method, String suffix)
            throws Exception {
        ReviewJob job = runningJob(true);
        String token = tokenFor(job);
        String path = "/internal/llm/runtime/" + job.getId() + suffix;
        assertThat(authenticate(method, path, token).status()).isEqualTo(200);
        assertThat(authenticate(method, "/internal/llm/runtime/" + UUID.randomUUID() + suffix, token)
                        .status())
                .isEqualTo(401);

        RuntimeJobTestData.leaseUntil(jdbc, job, Instant.now().minusSeconds(1));
        assertThat(authenticate(method, path, token).status()).isEqualTo(409);

        RuntimeJobTestData.reclaim(jdbc, job);
        assertThat(authenticate(method, path, token).status()).isEqualTo(409);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/internal/llm/chat/completions",
                "/internal/llm/practice-script/decision/decisions",
                "/internal/llm/admit-results",
                "/internal/llm/stage-result"
            })
    void shouldAuthenticateTheJobsOneTokenWhenItCallsAnyModelRouteOrAdmission(String path) throws Exception {
        ReviewJob job = reviewJob("https://models.example.com/v1");

        AuthenticationResult result = authenticate("POST", path, tokenFor(job));

        assertThat(result.status()).isEqualTo(200);
        var authentication = Objects.requireNonNull(result.authentication());
        assertThat(((ProxyIdentity) Objects.requireNonNull(authentication.getPrincipal())).description())
                .isEqualTo("job:" + job.getId());
        assertThat(authentication.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("SCOPE_" + AttemptTokenIssuer.LLM_PROXY_SCOPE);
    }

    @Test
    void shouldReadMovedPoolMembershipWhenTheClaimAlreadyLoadedTheModel() {
        ReviewJob job = reviewJob("https://models.example.com/v1");
        var snapshot = ConfigSnapshot.fromJson(job.getConfigSnapshot(), objectMapper);
        var first = new LlmCallPool();
        first.setSlug("first-" + UUID.randomUUID());
        first.setDisplayName("First");
        first.setMaxConcurrentCalls(4);
        first = callPools.saveAndFlush(first);
        var second = new LlmCallPool();
        second.setSlug("second-" + UUID.randomUUID());
        second.setDisplayName("Second");
        second.setMaxConcurrentCalls(4);
        second = callPools.saveAndFlush(second);
        long firstId = first.getId();
        long secondId = second.getId();
        long modelId = Objects.requireNonNull(snapshot.model().modelId());
        jdbc.update("UPDATE llm_model SET call_pool_id=? WHERE id=?", firstId, modelId);
        transactionTemplate.executeWithoutResult(status -> {
            var cached = modelRepository.findById(modelId).orElseThrow();
            assertThat(cached.getCallPoolId()).isEqualTo(firstId);
            jdbc.update("UPDATE llm_model SET call_pool_id=? WHERE id=?", secondId, modelId);
            assertThat(modelResolver.resolveCallPool(snapshot.model().connectionRef()))
                    .isEqualTo(secondId);
            assertThat(modelResolver.resolveCallPool(
                            new ConnectionRef(UsageFundingSource.INSTANCE, Long.MAX_VALUE, modelId, workspace.getId())))
                    .isNull();
        });
    }

    /** Logos's shape when it fails: the head and a comment at once, and then nothing, with no error. */
    private static DisposableServer silentAfterAComment() {
        return HttpServer.create()
                .host("127.0.0.1")
                .port(0)
                .handle((request, response) -> response.header("Content-Type", "text/event-stream")
                        .sendString(Flux.concat(
                                Mono.just(": logos-schedule x-logos-ettft-ms=51\n\n"), Mono.<String>never())))
                .bindNow();
    }

    @Test
    void shouldLowerTheLimitWhenAStreamSendsItsHeadAndACommentAndThenNothing() throws Exception {
        var upstream = silentAfterAComment();
        try {
            var pool =
                    streamUntilTheWorkEnds("http://127.0.0.1:" + upstream.port() + "/v1", 8, 50, Duration.ofMinutes(2));
            assertThat(pool.getLearnedLimit()).isEqualTo(5);
            assertThat(pool.getThrottledAt()).isNotNull();
            assertThat(pool.getBaselineFirstTokenMs()).isEqualTo(50);
            assertThat(unansweredDecreases(pool)).isEqualTo(1);
            assertThat(callRows.countActive(pool.getId())).isZero();
            assertThat(calls(pool, "unanswered")).isEqualTo(1);
            assertThat(calls(pool, "completed")).isZero();
        } finally {
            upstream.disposeNow();
        }
    }

    @Test
    void shouldCountAModelsRefusalAsTheOutcomeOfItsCallAndNotAsTheProxysRefusal() throws Exception {
        var upstream = HttpServer.create()
                .host("127.0.0.1")
                .port(0)
                .handle((request, response) -> response.header("Content-Type", "text/event-stream")
                        .sendString(Flux.just(
                                "data: {\"choices\":[{\"delta\":{\"content\":\"I can't\"}}]}\n\n",
                                "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"content_filter\"}]}\n\n",
                                "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":11,\"completion_tokens\":4}}\n\n",
                                "data: [DONE]\n\n")))
                .bindNow();
        try {
            var pool = streamUntilTheProviderEnds(
                    "http://127.0.0.1:" + upstream.port() + "/v1", 8, null, Duration.ofMinutes(2));
            assertThat(calls(pool, "refused")).isEqualTo(1);
            assertThat(calls(pool, "completed")).isZero();
            assertThat(
                            meterRegistry
                                    .get(AgentMetrics.GEN_AI_CLIENT_OPERATION_DURATION)
                                    .tag("pool", pool.getSlug())
                                    .timers()
                                    .stream()
                                    .mapToLong(Timer::count)
                                    .sum())
                    .isEqualTo(1);
            assertThat(tokens(pool, "input")).isEqualTo(11);
            assertThat(tokens(pool, "output")).isEqualTo(4);
            assertThat(meterRegistry.get(AgentMetrics.LLM_PROXY_REFUSED).counters())
                    .allSatisfy(counter -> assertThat(counter.count()).isZero());
        } finally {
            upstream.disposeNow();
        }
    }

    @Test
    void shouldKeepAModelsRefusalThatCameWithoutContentOrUsage() throws Exception {
        var upstream = HttpServer.create()
                .host("127.0.0.1")
                .port(0)
                .handle((request, response) -> response.header("Content-Type", "text/event-stream")
                        .sendString(Flux.just(
                                "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"content_filter\"}]}\n\n",
                                "data: [DONE]\n\n")))
                .bindNow();
        try {
            var pool = streamUntilTheProviderEnds(
                    "http://127.0.0.1:" + upstream.port() + "/v1", 8, null, Duration.ofMinutes(2));
            assertThat(calls(pool, "refused")).isEqualTo(1);
            assertThat(calls(pool, "unanswered")).isZero();
        } finally {
            upstream.disposeNow();
        }
    }

    @Test
    void shouldNotRaiseTheLimitForASilentStreamBeforeAnyFirstTokenIsKnown() throws Exception {
        var upstream = silentAfterAComment();
        try {
            // At two, one background call binds the limit, which a served call would raise.
            var pool = streamUntilTheWorkEnds(
                    "http://127.0.0.1:" + upstream.port() + "/v1", 2, null, Duration.ofMinutes(2));
            assertThat(pool.getLearnedLimit()).isEqualTo(2);
            assertThat(pool.getThrottledAt()).isNull();
            assertThat(unansweredDecreases(pool)).isZero();
        } finally {
            upstream.disposeNow();
        }
    }

    @Test
    void shouldLowerTheLimitWithoutABaselineWhenTheSilenceBoundCutsTheStream() throws Exception {
        var upstream = silentAfterAComment();
        try {
            var pool = streamUntilTheProviderEnds(
                    "http://127.0.0.1:" + upstream.port() + "/v1", 8, null, Duration.ofSeconds(1));
            assertThat(pool.getLearnedLimit()).isEqualTo(5);
            assertThat(unansweredDecreases(pool)).isEqualTo(1);
        } finally {
            upstream.disposeNow();
        }
    }

    @Test
    void shouldLowerTheLimitWithoutABaselineWhenAGatewaySendsOnlyCommentsPastTheSilenceBound() throws Exception {
        // A comment every 300 ms keeps the stream from going silent, so only the work deadline ends it.
        var upstream = HttpServer.create()
                .host("127.0.0.1")
                .port(0)
                .handle((request, response) -> response.header("Content-Type", "text/event-stream")
                        .sendString(Flux.interval(Duration.ofMillis(300)).map(tick -> ": logos-schedule\n\n")))
                .bindNow();
        try {
            var pool = streamUntilTheWorkEnds(
                    "http://127.0.0.1:" + upstream.port() + "/v1", 8, null, Duration.ofSeconds(1));
            assertThat(pool.getLearnedLimit()).isEqualTo(5);
            assertThat(unansweredDecreases(pool)).isEqualTo(1);
        } finally {
            upstream.disposeNow();
        }
    }

    @Test
    void shouldLowerTheLimitAndKeepTheBaselineWhenAStreamEndsWithOnlyAnError() throws Exception {
        try (var upstream = new MockWebServer()) {
            upstream.enqueue(new MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "text/event-stream")
                    .body("data: {\"error\":{\"message\":\"overloaded\"}}\n\n")
                    .build());
            upstream.start();
            var pool = streamUntilTheProviderEnds(upstream.url("/v1").toString(), 8, 700, Duration.ofMinutes(2));
            assertThat(pool.getLearnedLimit()).isEqualTo(5);
            assertThat(pool.getBaselineFirstTokenMs()).isEqualTo(700);
            assertThat(pool.getWindowSamples()).isZero();
            assertThat(unansweredDecreases(pool)).isEqualTo(1);
        }
    }

    // Header names and reset forms: https://developers.openai.com/api/docs/guides/rate-limits
    // and https://platform.claude.com/docs/en/api/rate-limits#response-headers.
    // The stub supplies documented wire shapes; this is not a live commercial-provider test.
    @ParameterizedTest
    @CsvSource({
        "x-ratelimit-remaining-requests, x-ratelimit-reset-requests, 1s, 16",
        "x-ratelimit-remaining-tokens, x-ratelimit-reset-tokens, 6m0s, 6000",
        "anthropic-ratelimit-requests-remaining, anthropic-ratelimit-requests-reset, RFC3339, 10000",
        "anthropic-ratelimit-tokens-remaining, anthropic-ratelimit-tokens-reset, RFC3339, 10000",
        "anthropic-ratelimit-input-tokens-remaining, anthropic-ratelimit-input-tokens-reset, RFC3339, 10000",
        "anthropic-ratelimit-output-tokens-remaining, anthropic-ratelimit-output-tokens-reset, RFC3339, 10000"
    })
    void shouldApplyDocumentedRateHeadersFromAStubProviderWithoutLoweringTheLimit(
            String remaining, String reset, String resetValue, long pauseMillis) throws Exception {
        try (var upstream = new MockWebServer()) {
            String value = resetValue.equals("RFC3339")
                    ? Instant.now()
                            .plusSeconds(3600)
                            .truncatedTo(ChronoUnit.SECONDS)
                            .toString()
                    : resetValue;
            upstream.enqueue(completedStream()
                    .addHeader(remaining, "0")
                    .addHeader(reset, value)
                    .build());
            upstream.start();
            Instant began = databaseNow();
            var pool = streamUntilTheProviderEnds(upstream.url("/v1").toString(), 8, null, Duration.ofMinutes(2));

            // The pause is written on its own thread: wait only for it to exist. The bound is checked once afterwards,
            // against the database time read as soon as it appeared, so a wrong pause cannot pass once time moves on.
            Awaitility.await()
                    .atMost(Duration.ofSeconds(5))
                    .pollInterval(Duration.ofMillis(10))
                    .until(() -> callPools.findById(pool.getId()).orElseThrow().getNoCallBefore() != null);
            Instant seen = databaseNow();
            var stored = callPools.findById(pool.getId()).orElseThrow();
            assertThat(stored.getNoCallBefore())
                    .isAfterOrEqualTo(began.plusMillis(pauseMillis))
                    .isBeforeOrEqualTo(seen.plusMillis(pauseMillis));
            assertThat(stored.getLearnedLimit()).isEqualTo(8);
            assertThat(calls(pool, "completed")).isEqualTo(1);
            assertThat(upstream.getRequestCount()).isEqualTo(1);
        }
    }

    @Test
    void shouldUseTheLearnedLimitWhenTheStubProviderSendsNoRateHeaders() throws Exception {
        try (var upstream = new MockWebServer()) {
            upstream.enqueue(completedStream().build());
            upstream.start();
            var pool = streamUntilTheProviderEnds(upstream.url("/v1").toString(), 8, null, Duration.ofMinutes(2));

            // served() decides on the response head whether a bucket is empty, and only then starts the write. With no
            // rate headers it returns first, so the row and the counter read after the response are final.
            var stored = callPools.findById(pool.getId()).orElseThrow();
            assertThat(stored.getNoCallBefore()).isNull();
            assertThat(stored.getLearnedLimit()).isEqualTo(8);
            assertThat(bucketsReached(pool)).isZero();
            assertThat(calls(pool, "completed")).isEqualTo(1);
            assertThat(calls(pool, "error")).isZero();
            assertThat(upstream.getRequestCount()).isEqualTo(1);
        }
    }

    @Test
    void shouldKeepTheStubProviders429AndRetryAfterWhenItOutlastsTheCaller() throws Exception {
        // https://platform.claude.com/docs/en/api/rate-limits#response-headers specifies Retry-After in seconds.
        try (var upstream = new MockWebServer()) {
            upstream.enqueue(new MockResponse.Builder()
                    .code(429)
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Retry-After", "3600")
                    .body("{\"type\":\"error\",\"error\":{\"type\":\"rate_limit_error\",\"message\":\"Rate limited\"}}")
                    .build());
            upstream.start();
            Instant began = databaseNow();
            var call = callOnce(
                    upstream.url("/v1").toString(),
                    8,
                    null,
                    Duration.ofMinutes(2),
                    Duration.ofMinutes(5),
                    new MockHttpServletResponse());
            var pool = call.pool();

            var answer = Objects.requireNonNull(call.ownAnswer());
            assertThat(answer.getStatusCode().value()).isEqualTo(429);
            assertThat(answer.getHeaders().getFirst("Retry-After")).isEqualTo("3600");
            // The pool pauses for this test's 5 min maxCooldown, not the hour the provider asked for.
            // throttled() writes the pause in the request's own transaction, so the row is final when the call returns.
            assertThat(pool.getNoCallBefore())
                    .isNotNull()
                    .isAfterOrEqualTo(began.plus(Duration.ofMinutes(5)))
                    .isBeforeOrEqualTo(databaseNow().plus(Duration.ofMinutes(5)));
            assertThat(pool.getLearnedLimit()).isEqualTo(5);
            assertThat(callRows.countActive(pool.getId())).isZero();
            assertThat(upstream.getRequestCount()).isEqualTo(1);
        }
    }

    private double bucketsReached(LlmCallPool pool) {
        return meterRegistry
                .get(AgentMetrics.LLM_POOL_UPSTREAM_BUCKET_REACHED)
                .tag("pool", pool.getSlug())
                .counters()
                .stream()
                .mapToDouble(Counter::count)
                .sum();
    }

    private Instant databaseNow() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class))
                .toInstant();
    }

    private static MockResponse.Builder completedStream() {
        return new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "text/event-stream")
                .body("data: {\"choices\":[{\"delta\":{\"content\":\"Ready\"}}]}\n\n"
                        + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"
                        + "data: [DONE]\n\n");
    }

    /**
     * The work window of a call that only the attempt's end may end. It must outlast the proxy's work before it calls
     * the provider, so a slow machine cannot end the attempt before its call starts.
     */
    private static final Duration WORK_THAT_ENDS_THE_CALL = Duration.ofSeconds(10);

    /** A streamed review call that the provider or the silence bound ends, long before the attempt's work could. */
    private LlmCallPool streamUntilTheProviderEnds(
            String baseUrl, int limit, @Nullable Integer baselineMillis, Duration silence) throws Exception {
        return streamOnce(baseUrl, limit, baselineMillis, silence, Duration.ofMinutes(5));
    }

    /** A streamed review call that only the end of the attempt's work ends: the caller, not the provider, ends it. */
    private LlmCallPool streamUntilTheWorkEnds(
            String baseUrl, int limit, @Nullable Integer baselineMillis, Duration silence) throws Exception {
        return streamOnce(baseUrl, limit, baselineMillis, silence, WORK_THAT_ENDS_THE_CALL);
    }

    /**
     * One streamed review call on the model's own pool, which ends when the provider, the proxy's silence bound or the
     * attempt's work does. The call must reach the provider: a refused call says nothing about the pool's limit.
     */
    private LlmCallPool streamOnce(
            String baseUrl, int limit, @Nullable Integer baselineMillis, Duration silence, Duration workLeft)
            throws Exception {
        var response = new MockHttpServletResponse();
        var call = callOnce(baseUrl, limit, baselineMillis, silence, workLeft, response);
        // A streamed answer writes the response itself; an answer of the proxy's own is a call that never streamed.
        assertThat(call.ownAnswer())
                .as("the proxy answered instead of streaming the provider's call")
                .isNull();
        assertThat(response.getContentType()).startsWith("text/event-stream");
        return call.pool();
    }

    /** The pool after one call, and the answer the proxy gave itself when it did not stream. */
    private record Call(LlmCallPool pool, @Nullable ResponseEntity<?> ownAnswer) {}

    /** One review call on the model's own pool that reaches the provider. */
    private Call callOnce(
            String baseUrl,
            int limit,
            @Nullable Integer baselineMillis,
            Duration silence,
            Duration workLeft,
            MockHttpServletResponse response)
            throws Exception {
        ReviewJob job = reviewJob(baseUrl);
        job = jobRepository.saveAndFlush(job);
        var model = Objects.requireNonNull(
                ConfigSnapshot.fromJson(job.getConfigSnapshot(), objectMapper).model());
        long poolId = modelRepository
                .findById(Objects.requireNonNull(model.modelId()))
                .orElseThrow()
                .getCallPoolId();
        jdbc.update(
                "UPDATE llm_call_pool SET learned_limit=?,baseline_first_token_ms=? WHERE id=?",
                limit,
                baselineMillis,
                poolId);
        var capacity = new LlmCallPermits(
                callPools,
                callRows,
                transactionTemplate,
                new LlmCallPoolProperties(Duration.ofMinutes(1), Duration.ofMinutes(5)),
                LlmCallPermitsTestFixtures.PERMIT_AGING,
                "worker-1",
                meterRegistry,
                modelResolver);
        var service = proxyService(
                guardedClient(), uncapped(), capacity, new ConversationCallProperties(Duration.ofMinutes(5), silence));
        var request = new MockHttpServletRequest("POST", "/internal/llm/chat/completions");
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("Authorization", "Bearer " + tokenFor(job, workLeft));
        var body = objectMapper.createObjectNode().put("model", "caller-model").put("stream", true);
        body.putArray("messages").addObject().put("role", "user").put("content", "Review.");
        AtomicReference<@Nullable ResponseEntity<?>> ownAnswer = new AtomicReference<>();
        filter.doFilter(
                request,
                response,
                (ignoredRequest, ignoredResponse) -> ownAnswer.set(
                        service.proxy(request, response, new HttpHeaders(), objectMapper.writeValueAsBytes(body))));
        return new Call(callPools.findById(poolId).orElseThrow(), ownAnswer.get());
    }

    private double calls(LlmCallPool pool, String outcome) {
        return meterRegistry
                .get(AgentMetrics.GEN_AI_CLIENT_CALLS)
                .tag("pool", pool.getSlug())
                .tag("outcome", outcome)
                .counters()
                .stream()
                .mapToDouble(Counter::count)
                .sum();
    }

    private double tokens(LlmCallPool pool, String type) {
        return meterRegistry
                .get(AgentMetrics.GEN_AI_CLIENT_TOKENS)
                .tag("pool", pool.getSlug())
                .tag("type", type)
                .counters()
                .stream()
                .mapToDouble(Counter::count)
                .sum();
    }

    private double unansweredDecreases(LlmCallPool pool) {
        var counter = meterRegistry
                .find(AgentMetrics.LLM_POOL_LIMIT_DECREASES)
                .tag("pool", pool.getSlug())
                .tag("cause", "unanswered")
                .counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void shouldForwardTheModelsOutputLimitAndHoldTheCallsUpperBoundWhenTheRequestNamesNone() throws Exception {
        try (MockWebServer upstream = new MockWebServer()) {
            upstream.start();
            upstream.enqueue(json("{\"choices\":[]}"));
            ReviewJob job = reviewJob(upstream.url("/v1").toString());

            assertThat(callChat(proxyService(), job)).isEqualTo(200);

            var sent = Objects.requireNonNull(upstream.takeRequest(5, TimeUnit.SECONDS));
            var forwarded =
                    objectMapper.readTree(Objects.requireNonNull(sent.getBody()).utf8());
            assertThat(forwarded.path("max_tokens").asLong()).isEqualTo(CHAT_OUTPUT_LIMIT);
            // The answer reported no usage: the call ends unverifiable and holds its bound, the request's 78 bytes
            // and the output limit at the frozen $1 per 1M tokens.
            assertThat(calls(job)).containsExactly(new CallRow("ENDED", "UNVERIFIABLE", "UNPRICED", 0, 1));
            assertThat(jdbc.queryForObject(
                            "SELECT cost_bound_usd FROM llm_usage_event WHERE source_id = ?",
                            BigDecimal.class,
                            job.getId()))
                    .isEqualByComparingTo("0.004174");
        }
    }

    /**
     * A review's sandbox makes a model call every few seconds. Each read of the job's capture would parse a listing that
     * a repository tree makes megabytes large, so no statement of the call may select it.
     */
    @Test
    void shouldServeAReviewsModelCallWithoutReadingTheJobsCapture() throws Exception {
        try (MockWebServer upstream = new MockWebServer()) {
            upstream.start();
            upstream.enqueue(json("{\"choices\":[]}"));
            upstream.enqueue(json("{\"choices\":[]}"));
            ReviewJob job = reviewJob(upstream.url("/v1").toString());
            // A repository tree capture of a production repository: two citable texts for each of 12,000 files.
            var texts = objectMapper.createArrayNode();
            for (int file = 0; file < 12_000; file++)
                for (String commit : new String[] {"c".repeat(40), null}) {
                    String path = "server/application/src/main/java/some/deeply/nested/package/File" + file + ".java";
                    texts.addObject()
                            .put("source", "scm.repository.tree")
                            .put("path", path)
                            .put("side", "NEW")
                            .put("commit", commit)
                            .put("stagedPath", "repos/reviewed/" + path)
                            .put("sha256", "a".repeat(64));
                }
            var capture = objectMapper.createObjectNode();
            capture.putObject("manifest").set("citableTexts", texts);
            jdbc.update(
                    "UPDATE review_job SET capture = CAST(? AS jsonb) WHERE id = ?", capture.toString(), job.getId());
            // The first call builds the plans of its statements; only a steady call is measured.
            assertThat(callChat(proxyService(), job)).isEqualTo(200);
            var threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();

            long before = threads.getCurrentThreadAllocatedBytes();
            var call = statements.measure(() -> {
                try {
                    return callChat(proxyService(), job);
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
            });
            long allocated = threads.getCurrentThreadAllocatedBytes() - before;

            assertThat(call.value()).isEqualTo(200);
            assertThat(call.sql())
                    .isNotEmpty()
                    .noneMatch(sql -> CAPTURE_COLUMN.matcher(sql).find());
            assertThat(allocated)
                    .as(
                            "bytes one model call allocates with a %d-byte capture",
                            capture.toString().length())
                    .isLessThan(capture.toString().length());
        }
    }

    @Test
    void shouldRefuseAReviewsModelCallBeforeItLeavesWhenItsPersonLeftAndCameBack() throws Exception {
        try (MockWebServer upstream = new MockWebServer()) {
            upstream.start();
            upstream.enqueue(json("{\"choices\":[]}"));
            ReviewJob job = reviewJob(upstream.url("/v1").toString());
            long person = reviewedPerson(job);
            for (String leftAt : List.of("now()", "NULL"))
                jdbc.update(
                        "UPDATE membership SET left_at = " + leftAt + " WHERE workspace_id = ? AND account_id = ?",
                        workspace.getId(),
                        person);
            var request = new MockHttpServletRequest("POST", "/internal/llm/chat/completions");
            request.setRemoteAddr("127.0.0.1");
            request.addHeader("Authorization", "Bearer " + tokenFor(job));
            var response = new MockHttpServletResponse();
            byte[] body = REVIEW_CHAT.getBytes(StandardCharsets.UTF_8);
            var service = proxyService();
            AtomicReference<@Nullable ResponseEntity<?>> served = new AtomicReference<>();

            filter.doFilter(
                    request,
                    response,
                    (filtered, ignored) -> served.set(service.proxy(request, response, new HttpHeaders(), body)));

            var refused = Objects.requireNonNull(served.get());
            assertThat(refused.getStatusCode().value()).isEqualTo(409);
            assertThat(refused.getHeaders().getFirst(LlmProxyService.REFUSAL_HEADER))
                    .isEqualTo(ProxyRefusal.AUTHORITY_CHANGED.name());
            assertThat(refused.getBody()).isEqualTo(ProxyAttempt.ATTEMPT_ENDED);
            assertThat(upstream.getRequestCount()).isZero();
            assertThat(jdbc.queryForObject(
                            "SELECT state || '/' || stop_reason FROM agent_run WHERE id = ? AND workspace_id = ?",
                            String.class,
                            job.getRunId(),
                            workspace.getId()))
                    .isEqualTo("ENDED/AUTHORITY_CHANGED");
            assertThat(meterRegistry
                            .get(AgentMetrics.LLM_PROXY_REFUSED)
                            .tag("refusal", "authority_changed")
                            .counter()
                            .count())
                    .isEqualTo(1);
        }
    }

    @Test
    void shouldRecordThePracticeThatTheSandboxNamesOnlyWhenTheJobMeasuresIt() throws Exception {
        try (MockWebServer upstream = new MockWebServer()) {
            upstream.start();
            ReviewJob job = reviewJob(upstream.url("/v1").toString());
            long assigned = job.getInput().assignments().getFirst().practiceId();
            var named = List.of(
                    Long.toString(assigned), Long.toString(assigned + 998), "abc", "0", "-1", "99999999999999999999");
            named.forEach(_ -> upstream.enqueue(json("{\"choices\":[]}")));

            for (String practice : named)
                assertThat(callChat(proxyService(), job, practiceHeader(practice)))
                        .isEqualTo(200);

            assertThat(jdbc.queryForList(
                            "SELECT practice_id FROM llm_usage_event WHERE source_id = ?", Long.class, job.getId()))
                    .containsExactlyInAnyOrder(assigned, null, null, null, null, null);
        }
    }

    private static List<Long> practiceIds(ReviewJob job) {
        return job.getInput().assignments().stream()
                .map(ReviewAssignmentId::practiceId)
                .sorted()
                .toList();
    }

    /** The open step of the first practice, in one run for both practices or in a run of its own. */
    private PracticeSession session(ReviewJob job, boolean together) {
        var ids = practiceIds(job);
        var runs = together
                ? List.of(new WorkflowInvocation(10, ids))
                : List.of(
                        new WorkflowInvocation(10, List.of(ids.getFirst())),
                        new WorkflowInvocation(20, List.of(ids.getLast())));
        return new PracticeSession(ReviewStepFixtures.agents(job, runs).getFirst(), ids.getFirst());
    }

    private static HttpHeaders stepHeaders(PracticeSession session) {
        var headers = practiceHeader(Long.toString(session.practiceId()));
        headers.set(
                ProxyCallLedger.STEP_HEADER,
                Objects.requireNonNull(session.stepId()).toString());
        return headers;
    }

    @Test
    void shouldLetTheRunnerContinueWithTheSecondPracticeAfterTwoRefusals(@TempDir Path directory) throws Exception {
        try (var upstream = new MockWebServer();
                var gateway = new MockWebServer()) {
            upstream.start();
            var job = reviewJob(upstream.url("/v1").toString());
            var ids = practiceIds(job);
            var steps = ReviewStepFixtures.agents(
                    job,
                    List.of(
                            new WorkflowInvocation(10, List.of(ids.getFirst())),
                            new WorkflowInvocation(20, List.of(ids.getLast()))));
            // One answer spends the responding practice's input allowance.
            var answer = new MockResponse.Builder()
                    .addHeader("Content-Type", "text/event-stream")
                    .body(
                            "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"Ready\"},\"finish_reason\":\"stop\"}]}\n\n"
                                    + "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":1000000,\"completion_tokens\":1,\"total_tokens\":1000001}}\n\n"
                                    + "data: [DONE]\n\n")
                    .build();
            upstream.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    return answer;
                }
            });
            var service = proxyService();
            var failure = new AtomicReference<Exception>();
            gateway.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    try {
                        var headers = new HttpHeaders();
                        request.getHeaders().toMultimap().forEach(headers::addAll);
                        var reply = chatResponse(
                                service,
                                job,
                                Objects.requireNonNull(request.getBody()).utf8(),
                                headers);
                        var result = new MockResponse.Builder()
                                .code(reply.getStatusCode().value());
                        var rule = reply.getHeaders().getFirst(LlmProxyService.REFUSAL_HEADER);
                        if (rule != null) result.addHeader(LlmProxyService.REFUSAL_HEADER, rule);
                        else result.addHeader("Content-Type", "text/event-stream");
                        return result.body(Objects.toString(reply.getBody(), ""))
                                .build();
                    } catch (Exception error) {
                        failure.set(error);
                        return new MockResponse.Builder().code(500).build();
                    }
                }
            });
            gateway.start();
            var ended = NodeScript.run(
                    Path.of("src/test/resources/agent/review-call-client.ts"), new byte[0],
                    directory.toString(), gateway.url("/internal/llm").toString(),
                    ids.getFirst().toString(), steps.getFirst().toString(),
                    ids.getLast().toString(), steps.getLast().toString());
            assertThat(failure.get()).isNull();
            assertThat(ended.exitCode()).as(ended::errors).isZero();
            assertThat(gateway.getRequestCount()).isEqualTo(4);
            assertThat(upstream.getRequestCount()).isEqualTo(2);
            assertThat(jdbc.queryForList(
                            "SELECT review_step_id FROM llm_usage_event WHERE workspace_id=? AND source_id=? AND total_calls > 0 ORDER BY practice_id",
                            UUID.class,
                            workspace.getId(),
                            job.getId()))
                    .containsExactlyElementsOf(steps);
        }
    }

    @Test
    void shouldPayOnceForACallAndCountItForItsPractice() throws Exception {
        try (MockWebServer upstream = new MockWebServer()) {
            upstream.start();
            var job = reviewJob(upstream.url("/v1").toString());
            var session = session(job, true);
            var headers = stepHeaders(session);
            upstream.enqueue(json(ONE_DOLLAR_ANSWER));
            var service = proxyService();
            var before = usageEvents.reviewSpend(workspace.getId(), job.getReviewId());
            assertThat(before.cost()).isZero();
            assertThat(callChat(service, job, headers)).isEqualTo(200);
            var sent = Objects.requireNonNull(upstream.takeRequest(5, TimeUnit.SECONDS));
            assertThat(sent.getHeaders().get(ProxyCallLedger.STEP_HEADER)).isNull();
            assertThat(sent.getHeaders().get(ProxyCallLedger.PRACTICE_HEADER)).isNull();
            assertThat(jdbc.queryForMap("""
                SELECT review_step_id, practice_id, total_calls FROM llm_usage_event WHERE workspace_id=? AND source_id=?
                """, workspace.getId(), job.getId()))
                    .containsEntry("review_step_id", session.stepId())
                    .containsEntry("practice_id", session.practiceId())
                    .containsEntry("total_calls", 1);
            assertThat(usageEvents
                            .reviewSpend(workspace.getId(), job.getReviewId())
                            .cost())
                    .isEqualByComparingTo("1");
            assertThat(usageEvents
                            .reviewSpend(workspace.getId() + 1, job.getReviewId())
                            .cost())
                    .isZero();
            assertThat(usageEvents
                            .aggregateSpend(
                                    workspace.getId(),
                                    Instant.now().minusSeconds(120),
                                    Instant.now().plusSeconds(120))
                            .getInstanceConfirmedUsd())
                    .isEqualByComparingTo("1");
            assertThat((BigDecimal) instanceBalance().get("confirmed_usd")).isEqualByComparingTo("1");
            // The measured input of the first call spent the room of the practice.
            assertRefusal(service, job, headers, ProxyRefusal.PRACTICE_BUDGET);
            assertThat(calls(job)).hasSize(1);
            assertThat(upstream.getRequestCount()).isOne();
        }
    }

    @Test
    void shouldHoldOnlyTheLastCallOfAPracticeWithRoomForOne() throws Exception {
        var job = reviewJob("http://127.0.0.1:9/v1");
        var session = session(job, true);
        // Calls without a step count too.
        int previous = ReviewCallFixtures.WORK_MARGIN * reviewLimits.practiceModelCalls() - 1;
        jdbc.update(
                """
            INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,source_attempt,review_id,
                model_kind,practice_id,started_at,occurred_at,pricing_state,cost_usd)
            SELECT gen_random_uuid(),?,'PRACTICE_REVIEW','REVIEW_JOB',?,?,?,'CHAT',?,now(),now(),'PRICED',0
            FROM generate_series(1,?)
            """,
                workspace.getId(),
                job.getId(),
                job.getAttempt(),
                job.getReviewId(),
                session.practiceId(),
                previous);
        var route = routingOf(authenticate(tokenFor(job)));
        var ledger = ledger(new ProxyBudgetGate(uncapped()), CallOwnerFixtures.owners(beans));
        var bound = new ProxyCallLedger.Bound(100, 100L);
        var race = meetings.meet(
                Tx.stopping(() -> ledger.open(route, bound, "chat-upstream", session), "INSERT INTO llm_usage_event"),
                Tx.running(() -> {
                    try {
                        ledger.open(route, bound, "chat-upstream", session);
                        return "sent";
                    } catch (ProxyCallLedger.BudgetHeld held) {
                        return held.refusal.name();
                    }
                }));
        assertThat(race.secondWaited()).isTrue();
        assertThat(race.second()).isEqualTo("PRACTICE_BUDGET");
        assertThat(calls(job)).hasSize(previous + 1);
        assertThat(usageEvents.reviewSpend(workspace.getId(), job.getReviewId()).cost())
                .isEqualByComparingTo("0.000200");
        // Cancel the review with the reservation still open. A late measurement replaces the bound only once.
        beans.getBean(ReviewJobLifecycleService.class).cancel(job.getWorkspaceId(), job.getId());
        assertThat(jdbc.queryForObject("SELECT call_state FROM llm_usage_event WHERE id=?", String.class, race.first()))
                .isEqualTo("SETTLED");
        var usage = new LlmUsageRecorder.CallUsage(40, 10, 0, 0, 0, 0);
        ledger.complete(route, race.first(), usage, null);
        ledger.complete(route, race.first(), usage, null);
        assertThat(usageEvents.reviewSpend(workspace.getId(), job.getReviewId()).cost())
                .isEqualByComparingTo("0.000050");
        assertThat(calls(job)).hasSize(previous + 1);
    }

    @Test
    void shouldMakeTheStepFinishWaitForTheCallToOpen() throws Exception {
        var job = reviewJob("http://127.0.0.1:9/v1");
        var session = session(job, true);
        var step = Objects.requireNonNull(session.stepId());
        var route = routingOf(authenticate(tokenFor(job)));
        var ledger = ledger(new ProxyBudgetGate(uncapped()), CallOwnerFixtures.owners(beans));
        var bound = new ProxyCallLedger.Bound(100, 100L);
        var race = meetings.meet(
                Tx.stopping(() -> ledger.open(route, bound, "chat-upstream", session), "INSERT INTO llm_usage_event"),
                Tx.running(() -> transactionTemplate.execute(tx -> ReviewStepFixtures.finishAgent(beans, job, step))));
        assertThat(race.secondWaited()).isTrue();
        assertThat(race.second()).isOne();
        ledger.complete(route, race.first(), LlmUsageRecorder.CallUsage.NONE, null);
        assertThatThrownBy(() -> ledger.open(route, bound, "chat-upstream", session))
                .isInstanceOf(StepRefused.class);
    }

    @Test
    void shouldStopAtTheOutputLimitAloneAfterAllowingTheGatewayMargin() throws Exception {
        var job = reviewJob("http://127.0.0.1:9/v1");
        var session = session(job, true);
        var route = routingOf(authenticate(tokenFor(job)));
        var ledger = ledger(new ProxyBudgetGate(uncapped()), CallOwnerFixtures.owners(beans));
        int output = reviewLimits.practiceOutputTokens();
        var bound = new ProxyCallLedger.Bound(100, (long) output);
        var usage = new LlmUsageRecorder.CallUsage(0, output, 0, 0, 0, 0);
        for (int i = 0; i < ReviewCallFixtures.WORK_MARGIN; i++) {
            var call = ledger.open(route, bound, "chat-upstream", session);
            ledger.complete(route, call, usage, null);
        }
        assertThatThrownBy(() -> ledger.open(route, bound, "chat-upstream", session))
                .isInstanceOfSatisfying(
                        ProxyCallLedger.BudgetHeld.class,
                        held -> assertThat(held.refusal).isEqualTo(ProxyRefusal.PRACTICE_BUDGET));
    }

    @Test
    void shouldAllowTwoOpenCallsButKeepThePracticeOfTheStep() throws Exception {
        var job = reviewJob("http://127.0.0.1:9/v1");
        var session = session(job, true);
        var route = routingOf(authenticate(tokenFor(job)));
        var ledger = ledger(new ProxyBudgetGate(uncapped()), CallOwnerFixtures.owners(beans));
        var bound = new ProxyCallLedger.Bound(100, 100L);
        var first = ledger.open(route, bound, "chat-upstream", session);
        var second = ledger.open(route, bound, "chat-upstream", session);
        assertThat(second).isNotEqualTo(first);
        var changed = new PracticeSession(session.stepId(), practiceIds(job).getLast());
        assertThatThrownBy(() -> ledger.open(route, bound, "chat-upstream", changed))
                .isInstanceOf(StepRefused.class);
        assertThat(calls(job)).hasSize(2);
        ledger.complete(route, first, LlmUsageRecorder.CallUsage.NONE, null);
        ledger.complete(route, second, LlmUsageRecorder.CallUsage.NONE, null);
    }

    @Test
    void shouldSpendARetryWhenTheGatewayRefusesAStepAfterAProviderOutage() throws Exception {
        var job = reviewJob("http://127.0.0.1:9/v1");
        var session = session(job, true);
        var fence = RuntimeJobTestData.fence(jdbc, job);
        var usage = beans.getBean(RunModelUsage.class);
        ledger(new ProxyBudgetGate(liveBudgetService), CallOwnerFixtures.owners(beans))
                .recordPaused(routingOf(authenticate(tokenFor(job))), "chat-upstream", session);
        assertThat(usage.latestOutage(fence.workspaceId(), fence.runId(), fence.epoch()))
                .isNotNull();
        var work = usage.reviewAttemptWork(fence.workspaceId(), job.getId(), job.getAttempt());
        var balance = instanceBalance();

        ReviewStepFixtures.closeAgent(job);
        var service = proxyService();
        String refusal = """
            SELECT id, failed_at, total_calls, cost_usd, pricing_state, input_tokens, output_tokens FROM llm_usage_event
            WHERE workspace_id=? AND run_id=? AND lease_epoch=? AND call_failure->>'kind'='refused_step_refused'
            """;
        assertRefusal(service, job, stepHeaders(session), ProxyRefusal.STEP_REFUSED);
        var first = jdbc.queryForMap(refusal, fence.workspaceId(), fence.runId(), fence.epoch());
        assertRefusal(service, job, stepHeaders(session), ProxyRefusal.STEP_REFUSED);
        var second = jdbc.queryForMap(refusal, fence.workspaceId(), fence.runId(), fence.epoch());

        assertThat(usage.latestFailure(fence.workspaceId(), fence.runId(), fence.epoch()))
                .isEqualTo(new ModelCallFailure("refused_step_refused", 403));
        assertThat(usage.reviewAttemptWork(fence.workspaceId(), job.getId(), job.getAttempt()))
                .isEqualTo(work);
        assertThat(instanceBalance()).isEqualTo(balance);
        assertThat((Timestamp) second.get("failed_at")).isAfter((Timestamp) first.get("failed_at"));
        assertThat(second)
                .containsEntry("id", first.get("id"))
                .containsEntry("total_calls", 0)
                .containsEntry("pricing_state", "NO_CHARGE")
                .containsEntry("input_tokens", 0L)
                .containsEntry("output_tokens", 0L)
                .hasEntrySatisfying(
                        "cost_usd", cost -> assertThat((BigDecimal) cost).isZero());

        // A stale outage here would end the review as provider unavailable.
        jdbc.update(
                "UPDATE review_job SET (submitted_at, admitted_at) = (SELECT t, t FROM (SELECT clock_timestamp()"
                        + " - make_interval(secs => ?) AS t) since) WHERE workspace_id=? AND id=?",
                beans.getBean(AgentCapacityProperties.class)
                        .modelOutageWindow()
                        .plusMinutes(1)
                        .toSeconds(),
                fence.workspaceId(),
                job.getId());
        SandboxReviewClaims.endWithoutResult(beans, job.getId(), fence, SandboxLayout.EXIT_PROVIDER_UNREACHABLE);
        var waiting = jobRepository.findById(job.getId()).orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.spent(jdbc, waiting)).isOne();
        assertThat(waiting.getOutcome()).isNotEqualTo(RefusalOutcome.PROVIDER_UNAVAILABLE);
    }

    @Test
    void shouldOpenACallWithoutAStepForThePracticeOutsideTheWorkflow() throws Exception {
        var job = reviewJob("http://127.0.0.1:9/v1");
        var ids = practiceIds(job);
        ReviewStepFixtures.agents(job, List.of(new WorkflowInvocation(10, List.of(ids.getFirst()))));
        var route = routingOf(authenticate(tokenFor(job)));
        var ledger = ledger(new ProxyBudgetGate(uncapped()), CallOwnerFixtures.owners(beans));
        var session = ProxyCallLedger.namedSession(practiceHeader(ids.getLast().toString()));
        var call = ledger.open(route, new ProxyCallLedger.Bound(100, 100L), "chat-upstream", session);
        ledger.complete(route, call, LlmUsageRecorder.CallUsage.NONE, null);
        assertThat(jdbc.queryForMap(
                        "SELECT practice_id, review_step_id FROM llm_usage_event WHERE workspace_id=? AND id=?",
                        workspace.getId(),
                        call))
                .containsEntry("practice_id", ids.getLast())
                .containsEntry("review_step_id", null);
    }

    @Test
    void shouldRefuseAPracticeOfAnotherWorkflowInvocation() throws Exception {
        var job = reviewJob("http://127.0.0.1:9/v1");
        var session = new PracticeSession(
                session(job, false).stepId(), practiceIds(job).getLast());
        assertRefusal(proxyService(), job, stepHeaders(session), ProxyRefusal.STEP_REFUSED);
        assertThat(calls(job)).isEmpty();
        assertThat(usageEvents.aggregateByJobType(
                        workspace.getId(),
                        Instant.now().minusSeconds(120),
                        Instant.now().plusSeconds(120)))
                .singleElement()
                .satisfies(report -> {
                    assertThat(report.getEvents()).isZero();
                    assertThat(report.getTotalCalls()).isZero();
                });
    }

    @Test
    void shouldRefuseCallsOutsideTheOpenStepAndItsAssignments() throws Exception {
        var job = reviewJob("http://127.0.0.1:9/v1");
        var session = session(job, true);
        var service = proxyService();
        var headers = stepHeaders(session);
        var another = reviewJob("http://127.0.0.1:9/v1");
        var otherStep = session(another, true);
        assertRefusal(service, another, headers, ProxyRefusal.STEP_REFUSED);
        // The job no longer holds the copy that the step opened on.
        jdbc.update(
                "UPDATE review_job SET evidence_copy_id=NULL WHERE workspace_id=? AND id=?",
                workspace.getId(),
                another.getId());
        assertRefusal(service, another, stepHeaders(otherStep), ProxyRefusal.STEP_REFUSED);
        assertRefusal(service, job, practiceHeader(Long.toString(session.practiceId())), ProxyRefusal.STEP_REFUSED);
        var unknown = stepHeaders(session);
        unknown.set(
                ProxyCallLedger.PRACTICE_HEADER, Long.toString(practiceIds(job).getLast() + 1));
        assertRefusal(service, job, unknown, ProxyRefusal.STEP_REFUSED);
        ReviewStepFixtures.changeEpoch(job, 1);
        assertRefusal(service, job, headers, ProxyRefusal.STEP_REFUSED);
        ReviewStepFixtures.changeEpoch(job, -1);
        // The invocation serves both practices, but the job has only the other one to check.
        var input = job.getInput();
        job.setInput(new ReviewJobInput(
                input.itemId(),
                input.assignments().stream()
                        .filter(id -> id.practiceId() != session.practiceId())
                        .toList()));
        jobRepository.saveAndFlush(job);
        assertRefusal(service, job, headers, ProxyRefusal.STEP_REFUSED);
        job.setInput(input);
        jobRepository.saveAndFlush(job);
        ReviewStepFixtures.closeAgent(job);
        assertRefusal(service, job, headers, ProxyRefusal.STEP_REFUSED);
        assertThat(calls(job)).isEmpty();
        assertThat(calls(another)).isEmpty();
    }

    @Test
    void shouldRankACallsPracticeByItsPlaceInItsJobsStartOrder() {
        ReviewJob job = reviewJob("http://127.0.0.1:9/v1");
        UUID review = job.getReviewId();
        job.setInput(new ReviewJobInput(
                1, List.of(new ReviewAssignmentId(review, 7, 1), new ReviewAssignmentId(review, 3, 1))));
        jobRepository.saveAndFlush(job);
        var ledger = ledger(new ProxyBudgetGate(uncapped()), CallOwnerFixtures.owners(beans));
        var routing = new ProxyRouting(
                "job",
                "openai-completions",
                "http://127.0.0.1:9/v1",
                null,
                null,
                null,
                job.getWorkspaceId(),
                new ProxyRouting.BilledAttempt(
                        UsageSourceType.REVIEW_JOB, job.getId(), job.getAttempt(), null, job.getWorkspaceId()),
                Instant.now().plusSeconds(60),
                null);

        assertThat(ledger.sessionRank(routing, 7L)).isZero();
        assertThat(ledger.sessionRank(routing, 3L)).isEqualTo(1);
        assertThat(ledger.sessionRank(routing, 5L)).isNull();
        assertThat(ledger.sessionRank(routing, null)).isNull();
    }

    private static HttpHeaders practiceHeader(String practiceId) {
        var headers = new HttpHeaders();
        headers.add("X-Agent-Practice", practiceId);
        return headers;
    }

    private static final Pattern CAPTURE_COLUMN = Pattern.compile("\\bcapture\\b");

    /** A client's default of 16,384 output tokens on a model whose limit is lower: the composer's case. */
    @Test
    void shouldClampAChatCallThatAsksForMoreOutputThanItsModelsLimitAndBoundItAtTheLimit() throws Exception {
        try (MockWebServer upstream = new MockWebServer()) {
            upstream.start();
            upstream.enqueue(json("{\"choices\":[]}"));
            ReviewJob job = reviewJob(upstream.url("/v1").toString());
            String request = "{\"max_tokens\":16384,\"stream\":true,\"messages\":[]}";

            assertThat(callChat(proxyService(), job, request)).isEqualTo(200);

            var sent = Objects.requireNonNull(upstream.takeRequest(5, TimeUnit.SECONDS));
            var forwarded =
                    objectMapper.readTree(Objects.requireNonNull(sent.getBody()).utf8());
            assertThat(forwarded.path("max_tokens").asLong()).isEqualTo(CHAT_OUTPUT_LIMIT);
            // The request's bytes and the clamped limit at the frozen $1 per 1M tokens.
            long bound = (long) request.getBytes(StandardCharsets.UTF_8).length + CHAT_OUTPUT_LIMIT;
            assertThat(jdbc.queryForObject(
                            "SELECT cost_bound_usd FROM llm_usage_event WHERE source_id = ?",
                            BigDecimal.class,
                            job.getId()))
                    .isEqualByComparingTo(BigDecimal.valueOf(bound, 6));
        }
    }

    /**
     * The cap holds each call's upper bound: a call starts only while the month's spend plus its own bound fits under
     * the cap. The call's bound is the request's 78 bytes and the output limit at $1 per 1M tokens: $0.004174.
     */
    @Test
    void shouldRefuseAChatCallWhoseUpperBoundDoesNotFitUnderTheCapAndServeOneThatFits() throws Exception {
        try (MockWebServer upstream = new MockWebServer()) {
            upstream.start();
            upstream.enqueue(json("{\"choices\":[]}"));
            ReviewJob job = reviewJob(upstream.url("/v1").toString());

            assertThat(callChat(
                            proxyService(guardedClient(), capOf("0.004173"), LlmCallPermitsTestFixtures.admitting()),
                            job))
                    .isEqualTo(429);
            assertThat(upstream.getRequestCount()).isZero();
            assertThat(calls(job)).isEmpty();

            assertThat(callChat(
                            proxyService(guardedClient(), capOf("0.004174"), LlmCallPermitsTestFixtures.admitting()),
                            job))
                    .isEqualTo(200);
            assertThat(upstream.getRequestCount()).isEqualTo(1);
        }
    }

    /**
     * The breaker is open, so no call leaves. The end of the attempt reads the pause from the ledger, also when paused
     * calls alone reached the attempt's call limit and the limit refused the last call.
     */
    @Test
    void shouldSpendNoRetryWhenPausedCallsAloneReachTheCallLimitOfAReview() throws Exception {
        try (MockWebServer upstream = new MockWebServer()) {
            upstream.start();
            ReviewJob job = reviewJob(upstream.url("/v1").toString());
            var health = new LlmConnectionHealth(CircuitBreakerRegistry.ofDefaults());
            var model = ConfigSnapshot.fromJson(job.getConfigSnapshot(), objectMapper)
                    .model();
            for (int failure = 0; failure < 3; failure++)
                Objects.requireNonNull(health.acquire(UsageFundingSource.INSTANCE, model.connectionId()))
                        .failed(new IllegalStateException("The provider is down"));
            ProxyRequestPolicy policy = mock(ProxyRequestPolicy.class);
            when(policy.refusal(any())).thenReturn(null);
            var limits = ReviewCallFixtures.limits(
                    jobRepository,
                    agentRuns,
                    reviewSnapshots,
                    mock(ScanBudget.class),
                    new GatewayLimits(10_000, 120, 1000),
                    new PracticeReviewProperties(5, null, 1, 48_000, 342_000, Duration.ofMinutes(10)),
                    beans.getBean(RunModelUsage.class),
                    new AtomicReference<>());
            var service = proxyService(
                    guardedClient(),
                    liveBudgetService,
                    new ProxyParts(
                            LlmCallPermitsTestFixtures.admitting(),
                            new ConversationCallProperties(Duration.ofMinutes(5), Duration.ofMinutes(2)),
                            policy,
                            health,
                            new AttemptCallGuard(CallOwnerFixtures.owners(beans, limits), objectMapper)),
                    mock(MentorCallSources.class),
                    mock(MentorDispatchFence.class));
            var fence = RuntimeJobTestData.fence(jdbc, job);

            int paused = 0;
            ResponseStatusException refused = null;
            while (refused == null && paused < 100) {
                try {
                    assertThat(callChat(service, job)).isEqualTo(503);
                    paused++;
                } catch (ResponseStatusException limit) {
                    refused = limit;
                }
            }

            assertThat(refused).isNotNull();
            assertThat(refused.getReason()).isEqualTo(AttemptCallGuard.ATTEMPT_WORK_SPENT);
            assertThat(upstream.getRequestCount()).isZero();
            assertThat(calls(job)).hasSize(paused).isNotEmpty().allSatisfy(call -> {
                assertThat(call.state()).isEqualTo("ENDED");
                assertThat(call.unreported()).isZero();
            });

            SandboxReviewClaims.endWithoutResult(beans, job.getId(), fence, SandboxLayout.EXIT_PROVIDER_UNREACHABLE);

            var waiting = jobRepository.findById(job.getId()).orElseThrow();
            assertThat(waiting.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
            assertThat(RuntimeJobTestData.spent(jdbc, waiting)).isZero();
        }
    }

    /** The row of a paused call asks the budget for no room, so no state of the budget or of the price can refuse it. */
    @ParameterizedTest
    @CsvSource({
        "monthly_usd = 10, true",
        "monthly_usd = NULL, true",
        "'monthly_usd = 1, confirmed_usd = 2', true",
        "monthly_usd = 10, false"
    })
    void shouldRecordAPausedCallAtNoCostInEveryStateOfTheBudget(String budget, boolean priced) throws Exception {
        ReviewJob job = priced ? reviewJob("http://127.0.0.1:9/v1") : runningJob(true);
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspace.getId(),
                bound -> assertThat(bound.update(
                                "UPDATE llm_budget SET origin = NULL, " + budget
                                        + " WHERE workspace_id = ? AND purse = 'INSTANCE'",
                                workspace.getId()))
                        .isOne());
        var before = instanceBalance();

        ledger(new ProxyBudgetGate(liveBudgetService), CallOwnerFixtures.owners(beans))
                .recordPaused(routingOf(authenticate(tokenFor(job))), "catalog-model", null);

        assertThat(jdbc.queryForMap(
                        "SELECT call_state, cost_usd, unreported_calls, call_failure ->> 'kind' AS failure"
                                + " FROM llm_usage_event WHERE source_id = ?",
                        job.getId()))
                .containsEntry("call_state", "ENDED")
                .containsEntry("failure", "upstream_paused")
                .containsEntry("unreported_calls", 0)
                .hasEntrySatisfying(
                        "cost_usd", cost -> assertThat((BigDecimal) cost).isZero());
        assertThat(instanceBalance()).isEqualTo(before);
        assertThat(meterRegistry
                        .counter(AgentMetrics.LLM_PROXY_USAGE_ACCUMULATE_FAILURE)
                        .count())
                .isZero();
    }

    /** The call holds its run and then writes a row below the review. The other holds the review and then changes the run. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldOpenACallWhileItsReviewGoesBackToTheQueue(boolean lockedByRun) {
        var reviewRuns = beans.getBean(ReviewRunKind.class);
        var ledger = ledger(new ProxyBudgetGate(uncapped()), CallOwnerFixtures.owners(beans));
        var current = new AtomicReference<ReviewJob>();
        var routing = new AtomicReference<ProxyRouting>();
        meetings.meetInBothOrders(
                () -> {
                    current.set(reviewJob("http://127.0.0.1:9/v1"));
                    routing.set(routingOf(current.get()));
                },
                Tx.stopping(
                        () -> ledger.open(routing.get(), new ProxyCallLedger.Bound(10, 10L), "chat-upstream", null),
                        "SELECT 1 FROM agent_run"),
                Tx.stopping(
                        () -> transactionTemplate.execute(status -> {
                            var job = current.get();
                            var fence = RuntimeJobTestData.fence(jdbc, job);
                            if (lockedByRun) reviewRuns.lock(fence.run());
                            return reviewRuns.requeue(job.getId(), fence, AgentRuns.Charge.FREE, Duration.ZERO, null);
                        }),
                        "UPDATE OF r"));

        var job = current.get();
        assertThat(jobRepository.findById(job.getId()).orElseThrow().getStatus())
                .isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(calls(job))
                .singleElement()
                .satisfies(call -> assertThat(call.state()).isEqualTo("SETTLED"));
    }

    private Map<String, @Nullable Object> instanceBalance() {
        return jdbc.queryForMap(
                "SELECT monthly_usd, confirmed_usd, upper_bound_usd, open_usd, unmeasured_calls, unknown_calls"
                        + " FROM public.llm_workspace_budgets(?, NULL) WHERE purse = 'INSTANCE'",
                workspace.getId());
    }

    // The worker role is off here; supply the ledger's production transaction boundary explicitly.

    private LlmProxyService proxyService(WebClient client) {
        return proxyService(client, uncapped(), LlmCallPermitsTestFixtures.admitting());
    }

    // One dollar, at the one dollar per million input tokens that reviewJob freezes.
    private static final String ONE_DOLLAR_ANSWER = "{\"choices\":[{\"message\":{\"role\":\"assistant\","
            + "\"content\":\"ok\"}}],\"usage\":{\"prompt_tokens\":1000000,\"completion_tokens\":0}}";

    private static final String REVIEW_CHAT =
            "{\"model\":\"any\",\"stream\":true,\"messages\":[{\"role\":\"user\",\"content\":\"Review.\"}]}";

    private int callChat(LlmProxyService service, ReviewJob job) throws Exception {
        return callChat(service, job, REVIEW_CHAT);
    }

    private int callChat(LlmProxyService service, ReviewJob job, HttpHeaders headers) throws Exception {
        return callChat(service, job, REVIEW_CHAT, headers);
    }

    private int callChat(LlmProxyService service, ReviewJob job, String json) throws Exception {
        return callChat(service, job, json, new HttpHeaders());
    }

    private void assertRefusal(LlmProxyService service, ReviewJob job, HttpHeaders headers, ProxyRefusal expected)
            throws Exception {
        var answer = chatResponse(service, job, REVIEW_CHAT, headers);
        assertThat(answer.getStatusCode().value()).isEqualTo(403);
        assertThat(answer.getHeaders().getFirst(LlmProxyService.REFUSAL_HEADER)).isEqualTo(expected.name());
    }

    private int callChat(LlmProxyService service, ReviewJob job, String json, HttpHeaders headers) throws Exception {
        return chatResponse(service, job, json, headers).getStatusCode().value();
    }

    private ResponseEntity<?> chatResponse(LlmProxyService service, ReviewJob job, String json, HttpHeaders headers)
            throws Exception {
        var request = new MockHttpServletRequest("POST", "/internal/llm/chat/completions");
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("Authorization", "Bearer " + tokenFor(job));
        var response = new MockHttpServletResponse();
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        AtomicReference<@Nullable ResponseEntity<?>> served = new AtomicReference<>();
        filter.doFilter(
                request, response, (filtered, ignored) -> served.set(service.proxy(request, response, headers, body)));
        var answer = served.get();
        return answer == null
                ? ResponseEntity.status(response.getStatus()).body(response.getContentAsString())
                : answer;
    }

    private static Dispatcher alwaysOneDollar() {
        return new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                return json(ONE_DOLLAR_ANSWER);
            }
        };
    }

    /** A shared-model cap of {@code usd}, against what the workspace's ended calls cost when it is read. */
    private LlmBudgetService capOf(String usd) {
        var budget = mock(LlmBudgetService.class);
        BigDecimal cap = new BigDecimal(usd);
        long workspaceId = workspace.getId();
        when(budget.headroom(workspaceId))
                .thenAnswer(read -> new LlmBudgetHeadroom(
                        Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT COALESCE(SUM(cost_usd), 0) FROM llm_usage_event WHERE workspace_id = ?"
                                        + " AND pricing_state = 'PRICED' AND funding_source = 'INSTANCE'",
                                BigDecimal.class,
                                workspaceId)),
                        cap,
                        false,
                        null,
                        null,
                        false));
        // The hold of the real ledger path: the call's bound must fit under the cap beside what ended calls cost.
        when(budget.hold(eq(workspaceId), any(), any(), any(), any())).thenAnswer(hold -> {
            BigDecimal bound = hold.getArgument(4);
            if (bound == null) return LlmBudgetHold.UNBOUNDED;
            BigDecimal spent = Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT COALESCE(SUM(cost_usd), 0) FROM llm_usage_event WHERE workspace_id = ?"
                            + " AND pricing_state = 'PRICED' AND funding_source = 'INSTANCE'",
                    BigDecimal.class,
                    workspaceId));
            return spent.add(bound).compareTo(cap) <= 0 ? LlmBudgetHold.FITS : LlmBudgetHold.EXHAUSTED;
        });
        return budget;
    }

    /** A budget service for a workspace without caps: every hold fits, as {@code hold} answers without a cap. */
    private static LlmBudgetService uncapped() {
        var budget = mock(LlmBudgetService.class);
        when(budget.hold(anyLong(), any(), any(), any(), any())).thenReturn(LlmBudgetHold.FITS);
        return budget;
    }

    // The bound: each attempt can have one call out when the cap is crossed, and no attempt spends on its own count.
    @Test
    void shouldHoldTheWorkspaceWithinItsBoundWhenItsAttemptsSpendAtOnce() throws Exception {
        int attempts = 6;
        int capUsd = 3;
        try (MockWebServer upstream = new MockWebServer()) {
            upstream.setDispatcher(alwaysOneDollar());
            upstream.start();
            var service = proxyService(
                    guardedClient(), capOf(Integer.toString(capUsd)), LlmCallPermitsTestFixtures.admitting());
            List<ReviewJob> jobs = new ArrayList<>();
            for (int attempt = 0; attempt < attempts; attempt++) {
                jobs.add(reviewJob(upstream.url("/v1").toString()));
            }
            try (var requests = Executors.newVirtualThreadPerTaskExecutor()) {
                List<Future<Integer>> spenders = new ArrayList<>();
                for (ReviewJob job : jobs) {
                    spenders.add(requests.submit(() -> {
                        int status = callChat(service, job);
                        for (int calls = 1; status == 200 && calls < 4 * capUsd; calls++) {
                            status = callChat(service, job);
                        }
                        return status;
                    }));
                }
                for (Future<Integer> spender : spenders) {
                    assertThat(spender.get(60, TimeUnit.SECONDS)).isEqualTo(429);
                }
            }
            assertThat(upstream.getRequestCount()).isBetween(capUsd, capUsd + attempts);
        }
    }

    @Test
    void shouldQueueACallAtThePlaceOfThePracticeItsSessionNames() throws Exception {
        try (MockWebServer upstream = new MockWebServer()) {
            upstream.start();
            upstream.enqueue(json("{\"choices\":[]}"));
            ReviewJob job = reviewJob(upstream.url("/v1").toString());
            long second = job.getInput().assignments().getLast().practiceId();
            var capacity = LlmCallPermitsTestFixtures.admitting();
            var queued = new AtomicReference<LlmCallPermits.@Nullable Caller>();
            doAnswer(wait -> {
                        queued.set(wait.getArgument(2));
                        return LlmCallPermitsTestFixtures.permit();
                    })
                    .when(capacity)
                    .acquire(anyLong(), any(), any(), any(), any());

            assertThat(callChat(
                            proxyService(guardedClient(), capOf("100"), capacity),
                            job,
                            practiceHeader(Long.toString(second))))
                    .isEqualTo(200);

            assertThat(Objects.requireNonNull(queued.get()).sessionRank()).isEqualTo(1);
        }
    }

    @Test
    void shouldRefuseACallThatTheCapOvertookWhileItWaitedForCapacity() throws Exception {
        try (MockWebServer upstream = new MockWebServer()) {
            upstream.setDispatcher(alwaysOneDollar());
            upstream.start();
            ReviewJob waiting = reviewJob(upstream.url("/v1").toString());
            ReviewJob spender = reviewJob(upstream.url("/v1").toString());
            var capacity = LlmCallPermitsTestFixtures.admitting();
            var service = proxyService(guardedClient(), capOf("1"), capacity);
            doAnswer(wait -> {
                        LlmCallPermits.Caller caller = wait.getArgument(2);
                        if (caller.sourceId().equals(waiting.getId())) {
                            try (var other = Executors.newVirtualThreadPerTaskExecutor()) {
                                assertThat(other.submit(() -> callChat(service, spender))
                                                .get())
                                        .isEqualTo(200);
                            }
                        }
                        return LlmCallPermitsTestFixtures.permit();
                    })
                    .when(capacity)
                    .acquire(anyLong(), any(), any(), any(), any());

            assertThat(callChat(service, waiting)).isEqualTo(429);

            assertThat(upstream.getRequestCount()).isEqualTo(1);
        }
    }

    private LlmProxyService proxyService(WebClient client, LlmBudgetService budgetService, LlmCallPermits capacity) {
        return proxyService(
                client,
                budgetService,
                capacity,
                new ConversationCallProperties(Duration.ofMinutes(5), Duration.ofMinutes(2)));
    }

    private LlmProxyService proxyService(
            WebClient client,
            LlmBudgetService budgetService,
            LlmCallPermits capacity,
            ConversationCallProperties silence) {
        ProxyRequestPolicy policy = mock(ProxyRequestPolicy.class);
        when(policy.refusal(any())).thenReturn(null);
        return proxyService(client, budgetService, capacity, silence, policy);
    }

    private LlmProxyService proxyService(
            WebClient client,
            LlmBudgetService budgetService,
            LlmCallPermits capacity,
            ConversationCallProperties silence,
            ProxyRequestPolicy policy) {
        return proxyService(
                client,
                budgetService,
                capacity,
                silence,
                policy,
                new LlmConnectionHealth(CircuitBreakerRegistry.ofDefaults()));
    }

    private LlmProxyService proxyService(
            WebClient client,
            LlmBudgetService budgetService,
            LlmCallPermits capacity,
            ConversationCallProperties silence,
            ProxyRequestPolicy policy,
            LlmConnectionHealth health) {
        return proxyService(
                client,
                budgetService,
                new ProxyParts(capacity, silence, policy, health, mock(AttemptCallGuard.class)),
                mock(MentorCallSources.class),
                mock(MentorDispatchFence.class));
    }

    /** What a proxy needs beside its client and budget, grouped so that the mentor ports fit in one constructor call. */
    private record ProxyParts(
            LlmCallPermits capacity,
            ConversationCallProperties silence,
            ProxyRequestPolicy policy,
            LlmConnectionHealth health,
            AttemptCallGuard guard) {}

    private LlmProxyService proxyService(
            WebClient client,
            LlmBudgetService budgetService,
            ProxyParts parts,
            MentorCallSources mentorCalls,
            MentorDispatchFence mentorFence) {
        var capacity = parts.capacity();
        var silence = parts.silence();
        var policy = parts.policy();
        var health = parts.health();
        var gate = new ProxyBudgetGate(budgetService);
        var owners = CallOwnerFixtures.owners(
                beans,
                MentorCallFixtures.calls(
                        mentorCalls,
                        mentorFence,
                        mock(RunModelRoutes.class),
                        mock(RunModelAdmission.class),
                        mock(TeamAiReviewCheck.class),
                        reviewSnapshots,
                        mock(RunModelUsage.class)));
        var ledger = ledger(gate, owners);
        return new LlmProxyService(
                Tracer.NOOP,
                client,
                modelResolver,
                objectMapper,
                new ProxyAccounting(gate, ledger, meterRegistry, objectMapper),
                policy,
                parts.guard(),
                new ProxyRoutingService(
                        owners,
                        objectMapper,
                        agentRuns,
                        draftCalls,
                        modelResolver,
                        runAuthority,
                        mock(PersonalCallChecks.class)),
                new ProxyCallsInFlight(12),
                health,
                capacity,
                silence);
    }

    private ProxyCallLedger ledger(ProxyBudgetGate gate, AttemptCallOwners owners) {
        return new ProxyCallLedger(
                modelAdmission,
                draftCalls,
                usageRecorder,
                agentRuns,
                owners,
                gate,
                objectMapper,
                meterRegistry,
                mock(PersonalCallChecks.class),
                transactionManager);
    }

    /** Calls of the job's first attempt, excluding the failures that opened no call. */
    private List<CallRow> calls(ReviewJob job) {
        return jdbc.query(
                "SELECT call_state, measurement_verification, pricing_state, input_tokens, unreported_calls"
                        + " FROM llm_usage_event WHERE source_id = ? AND source_attempt = 0 AND total_calls > 0",
                (row, index) -> new CallRow(
                        Objects.requireNonNull(row.getString("call_state")),
                        Objects.requireNonNull(row.getString("measurement_verification")),
                        Objects.requireNonNull(row.getString("pricing_state")),
                        row.getLong("input_tokens"),
                        row.getInt("unreported_calls")),
                job.getId());
    }

    private record CallRow(String state, String verification, String pricing, long inputTokens, int unreported) {}

    private static MockResponse json(String body) {
        return new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build();
    }

    private AuthenticationResult authenticate(String token) throws Exception {
        return authenticate("POST", "/internal/llm/chat/completions", token);
    }

    private AuthenticationResult authenticate(String method, String path, String token) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<@Nullable Authentication> authentication = new AtomicReference<>();
        filter.doFilter(
                request,
                response,
                (filteredRequest, filteredResponse) -> authentication.set(Objects.requireNonNull(
                        SecurityContextHolder.getContext().getAuthentication())));
        return new AuthenticationResult(response.getStatus(), authentication.get());
    }

    private record AuthenticationResult(
            int status, @Nullable Authentication authentication) {}

    private String tokenFor(ReviewJob job) {
        return tokenFor(job, Duration.ofMinutes(5));
    }

    private String tokenFor(ReviewJob job, Duration workLeft) {
        Instant work = Instant.now().plus(workLeft);
        return jwtIssuer.issueForReview(
                job.getId(),
                workspace.getId(),
                ReviewRunKind.epoch(job.getAttempt()),
                Objects.requireNonNull(job.getRunId()),
                work,
                work.plus(Duration.ofMinutes(10)));
    }

    private ProxyRouting routingOf(ReviewJob job) {
        try {
            return routingOf(authenticate(tokenFor(job)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private ProxyRouting routingOf(AuthenticationResult result) {
        Authentication authentication = Objects.requireNonNull(result.authentication(), "token did not authenticate");
        return new ProxyRoutingService(
                        CallOwnerFixtures.owners(beans),
                        objectMapper,
                        agentRuns,
                        draftCalls,
                        modelResolver,
                        runAuthority,
                        mock(PersonalCallChecks.class))
                .resolve((ProxyIdentity) Objects.requireNonNull(authentication.getPrincipal()));
    }

    private ReviewJob runningJob(boolean modelEnabled) {
        LlmConnection connection = LlmCatalogTestFixtures.connection("connection-" + System.nanoTime());
        connection.setBaseUrl("https://api.example.com/v1");
        connection.setApiProtocol(LlmApiProtocol.OPENAI_COMPLETIONS);
        connection.setAuthMode(LlmAuthMode.BEARER);
        connection.replaceApiKey("upstream-secret", systemSecrets);
        connection = connectionRepository.save(connection);

        LlmModel model = modelRepository.save(LlmCatalogTestFixtures.model(
                connection, "model-" + System.nanoTime(), "catalog-model", ModelVisibility.PUBLIC, modelEnabled));
        // A workspace binds one model per purpose, so a second job re-points the binding it already has.
        WorkspaceModelAssignment binding = modelAssignmentRepository
                .findByWorkspaceIdAndPurposeAndDataHandlingTier(
                        workspace.getId(), ModelPurpose.PRACTICE_REVIEW, DataHandlingTier.UNDECLARED)
                .orElseGet(WorkspaceModelAssignment::new);
        binding.setWorkspaceId(workspace.getId());
        binding.setPurpose(ModelPurpose.PRACTICE_REVIEW);
        binding.setInstanceModel(model);
        binding.setEnabled(true);
        binding.setTimeoutSeconds(600);
        modelAssignmentRepository.save(binding);

        var snapshot = new ConfigSnapshot(
                        ConfigSnapshot.SCHEMA_VERSION,
                        new FrozenModel(
                                LlmApiProtocol.OPENAI_COMPLETIONS,
                                connection.getBaseUrl(),
                                model.getUpstreamModelId(),
                                UsageFundingSource.INSTANCE,
                                connection.getId(),
                                model.getId(),
                                workspace.getId(),
                                DataHandlingTier.UNDECLARED,
                                null,
                                null,
                                false),
                        128_000,
                        CHAT_OUTPUT_LIMIT,
                        600)
                .toJson(objectMapper);

        ReviewJob job = new ReviewJob();
        RuntimeJobTestData.initialize(job, workspace.getId());

        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job.setConfigSnapshot(snapshot);
        return jobRepository.save(RuntimeJobTestData.persistParent(jdbc, job));
    }

    private ReviewJob reviewJob(String baseUrl) {
        return reviewJob(baseUrl, LlmApiProtocol.OPENAI_COMPLETIONS);
    }

    private ReviewJob reviewJob(String baseUrl, LlmApiProtocol protocol) {
        LlmConnection connection = LlmCatalogTestFixtures.connection("chat-" + System.nanoTime());
        connection.setBaseUrl(baseUrl);
        connection.setApiProtocol(protocol);
        connection.setAuthMode(LlmAuthMode.BEARER);
        connection.replaceApiKey("upstream-secret", systemSecrets);
        connection = connectionRepository.save(connection);
        LlmModel model = modelRepository.save(
                LlmCatalogTestFixtures.model(connection, "chat-" + System.nanoTime(), "chat-upstream"));
        LlmPriceSnapshot price = new LlmPriceSnapshot(
                UsageFundingSource.INSTANCE,
                UsagePricingState.PRICED,
                null,
                null,
                BigDecimal.ONE,
                BigDecimal.ONE,
                null,
                null);
        ConfigSnapshot snapshot = new ConfigSnapshot(
                ConfigSnapshot.SCHEMA_VERSION,
                new FrozenModel(
                        protocol,
                        baseUrl,
                        "chat-upstream",
                        UsageFundingSource.INSTANCE,
                        connection.getId(),
                        model.getId(),
                        workspace.getId(),
                        DataHandlingTier.UNDECLARED,
                        null,
                        price,
                        false),
                128_000,
                CHAT_OUTPUT_LIMIT,
                600);
        ReviewJob job = new ReviewJob();
        RuntimeJobTestData.initialize(job, workspace.getId());
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job.setConfigSnapshot(snapshot.toJson(objectMapper));
        return jobRepository.saveAndFlush(RuntimeJobTestData.persistParent(jdbc, job, practices));
    }

    /** Makes the job's review one of the work of a new member. */
    private long reviewedPerson(ReviewJob job) {
        User member = persistUser("reviewed-" + UUID.randomUUID());
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        long person = accountId(member);
        jdbc.update(
                "UPDATE review_item SET detail = jsonb_build_object('developerId', ?::bigint) WHERE review_id = ?",
                person,
                job.getReviewId());
        return person;
    }

    private LlmProxyService proxyService() {
        return proxyService(guardedClient());
    }

    /** A client as the application builds it, with the model egress guard, so each test also proves the proxy's mark. */
    private static WebClient guardedClient() {
        return WebClient.builder().filter(ModelEgressConfig.webClientGuard()).build();
    }
}
