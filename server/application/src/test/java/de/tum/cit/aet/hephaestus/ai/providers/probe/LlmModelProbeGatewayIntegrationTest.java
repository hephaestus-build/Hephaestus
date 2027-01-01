package de.tum.cit.aet.hephaestus.ai.providers.probe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetService;
import de.tum.cit.aet.hephaestus.ai.models.EgressPolicy;
import de.tum.cit.aet.hephaestus.ai.models.InstanceLlmSettingsRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.ai.models.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPrice;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver.ConnectionRef;
import de.tum.cit.aet.hephaestus.ai.models.ModelVisibility;
import de.tum.cit.aet.hephaestus.ai.models.PricingMode;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmConnection;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmConnectionRepository;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmModel;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.providers.LlmProperties;
import de.tum.cit.aet.hephaestus.ai.usage.BudgetFixtures;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageRepricingSweeper;
import de.tum.cit.aet.hephaestus.ai.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.egress.RestoreHold;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.EmergencyStops;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** The model test of an admin against a provider that answers over HTTP, with the real catalog, budget and ledger. */
class LlmModelProbeGatewayIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private RestoreHold restore;

    @Autowired
    private SystemSecrets systemSecrets;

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
    private LlmConnectionRepository connectionRepository;

    @Autowired
    private LlmModelRepository modelRepository;

    @Autowired
    private LlmModelPriceRepository modelPrices;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private LlmModelResolver modelResolver;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private LlmUsageRecorder usageRecorder;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private LlmCallPoolRepository callPools;

    @Autowired
    private LlmAdmissionService modelAdmission;

    private Workspace workspace;
    private LlmModelProbeGateway gateway;

    @BeforeEach
    void setUp() {
        workspace = createWorkspace(
                "probe-ws", "Probe Workspace", "probe-org", AccountType.ORG, persistUser("probe-owner"));
        gateway = new LlmModelProbeGateway(
                modelResolver,
                // The test provider listens on loopback.
                new EgressPolicy(
                        egressSettings,
                        new LlmProperties(
                                "",
                                new LlmProperties.Egress(true, List.of(), false),
                                new LlmProperties.Fx(LlmProperties.ECB_DAILY_URL))),
                modelAdmission,
                usageRecorder,
                liveBudgetService,
                callPools,
                usageEvents,
                EmergencyStops.off(),
                restore,
                // With the model egress guard, so each test also proves the gateway's mark.
                WebClient.builder().filter(ModelEgressConfig.webClientGuard()),
                objectMapper,
                transactionManager);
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
    void shouldTestADisabledModelInItsRealScopeAndRecordEachCall(LlmApiProtocol protocol, boolean byo)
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
            var rows = fixtureRows.queryForList(
                    "SELECT * FROM llm_usage_event WHERE source_type='PROBE' AND source_id=? ORDER BY id", probe);
            assertThat(rows).hasSize(2);
            for (var row : rows) {
                assertThat(row.get("workspace_id")).isEqualTo(byo ? workspace.getId() : null);
                assertThat(row.get("funding_source")).isEqualTo(byo ? "WORKSPACE" : "INSTANCE");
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
                fixtureRows.update(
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
                assertThat(fixtureRows.queryForObject(
                                "SELECT cost_usd FROM llm_usage_event WHERE id=?",
                                BigDecimal.class,
                                rows.getFirst().get("id")))
                        .isEqualByComparingTo("0.000048");
            }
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
            UUID probe = UUID.randomUUID();
            var blocked = gateway.call(probe, ref, LlmApiProtocol.OPENAI_COMPLETIONS, probeBody());
            assertThat(blocked.refusal()).isEqualTo(LlmModelProbeGateway.Refusal.BUDGET);
            assertThat(blocked.body())
                    .isEqualTo("The installation budget blocked this test. Check AI models → Usage and budget.");
            assertThat(upstream.getRequestCount()).isZero();
            String sql = "SELECT pricing_state FROM llm_usage_event WHERE source_type='PROBE' AND source_id=?";
            assertThat(fixtureRows.queryForList(sql, String.class, probe)).isEmpty();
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
            assertThat(fixtureRows.queryForList(sql, String.class, probe)).containsExactly("NO_CHARGE");
        }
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
            UUID probe = UUID.randomUUID();
            assertThat(gateway.call(probe, ref, LlmApiProtocol.OPENAI_COMPLETIONS, probeBody())
                            .status())
                    .isEqualTo(429);
            assertThat(upstream.getRequestCount()).isZero();
            assertThat(fixtureRows.queryForList(
                            "SELECT id FROM llm_usage_event WHERE source_type='PROBE' AND source_id=?", probe))
                    .isEmpty();
            assertThat(liveBudgetService.decide(workspace.getId()).workspaceFunded())
                    .isEqualTo(cap == 0 ? LlmBudgetBlockReason.EXHAUSTED : LlmBudgetBlockReason.NONE);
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
            fixtureRows.update(
                    "UPDATE workspace_llm_model SET pricing_mode='PRICED',per_1m_input_usd=2,per_1m_output_usd=8 WHERE id=? AND workspace_id=?",
                    ref.modelId(),
                    workspace.getId());
            UUID probe = UUID.randomUUID();
            assertThat(gateway.call(probe, ref, LlmApiProtocol.OPENAI_COMPLETIONS, probeBody())
                            .status())
                    .isEqualTo(200);
            var row = fixtureRows.queryForMap(
                    "SELECT * FROM llm_usage_event WHERE source_type='PROBE' AND source_id=?", probe);
            assertThat(row.get("measurement_verification")).isEqualTo("UNVERIFIABLE");
            assertThat(row.get("pricing_state")).isEqualTo("UNPRICED");
            assertThat((BigDecimal) row.get("cost_bound_usd")).isPositive();
            assertThat(liveBudgetService.decide(workspace.getId()).workspaceFunded())
                    .isEqualTo(LlmBudgetBlockReason.NONE);
        }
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
            Timestamp changedByAnAdmin = connectionTime(ref, "updated_at");

            for (int status : List.of(200, 403, 500)) {
                assertThat(probe(ref)).isEqualTo(status);
                assertThat(connectionTime(ref, "key_refused_at")).isNull();
            }
            assertThat(probe(ref)).isEqualTo(401);
            Timestamp first = connectionTime(ref, "key_refused_at");
            assertThat(first).isNotNull();
            for (int status : List.of(401, 500)) {
                assertThat(probe(ref)).isEqualTo(status);
                assertThat(connectionTime(ref, "key_refused_at")).isEqualTo(first);
            }
            assertThat(probe(ref)).isEqualTo(200);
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

    /** The provider answers the first test only after a second one asked for the pool's only place. */
    @Test
    void shouldCountATestAgainstThePoolOfItsModel() throws Exception {
        BudgetFixtures.installation(jdbc, null);
        try (var upstream = new MockWebServer()) {
            upstream.start();
            var ref = probeModel(upstream, LlmApiProtocol.OPENAI_COMPLETIONS, false);
            fixtureRows.update(
                    "UPDATE llm_call_pool SET max_concurrent_calls=1 WHERE id=(SELECT call_pool_id FROM llm_model WHERE id=?)",
                    ref.modelId());
            var second = new AtomicReference<LlmModelProbeGateway.Answer>();
            // The second test is a request of the same organization, sent from the thread of the provider.
            var ask = OrganizationJobs.captureSupplier(
                    () -> gateway.call(UUID.randomUUID(), ref, LlmApiProtocol.OPENAI_COMPLETIONS, probeBody()));
            upstream.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    if (second.get() == null) second.set(ask.get());
                    return new MockResponse.Builder().code(200).body("{}").build();
                }
            });
            assertThat(probe(ref)).isEqualTo(200);
            assertThat(second.get().refusal()).isEqualTo(LlmModelProbeGateway.Refusal.CAPACITY);
            assertThat(probe(ref)).as("the ended test gave its place back").isEqualTo(200);
            assertThat(upstream.getRequestCount()).isEqualTo(2);
        }
    }

    @Test
    void shouldChargeNothingWhenTheProviderWasNeverReached() throws Exception {
        BudgetFixtures.installation(jdbc, null);
        ConnectionRef ref;
        try (var upstream = new MockWebServer()) {
            upstream.start();
            ref = probeModel(upstream, LlmApiProtocol.OPENAI_COMPLETIONS, false);
        }
        UUID probe = UUID.randomUUID();
        assertThatThrownBy(() -> gateway.call(probe, ref, LlmApiProtocol.OPENAI_COMPLETIONS, probeBody()))
                .isInstanceOf(WebClientRequestException.class);
        assertThat(fixtureRows.queryForMap(
                        "SELECT call_state, pricing_state FROM llm_usage_event WHERE source_type='PROBE' AND source_id=?",
                        probe))
                .containsEntry("call_state", "ENDED")
                .containsEntry("pricing_state", "NO_CHARGE");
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

    private ObjectNode probeBody() {
        var body = objectMapper
                .createObjectNode()
                .put("model", "test-alias")
                .put("max_completion_tokens", LlmModelProbeGateway.MAX_OUTPUT_TOKENS);
        body.putArray("messages").addObject().put("role", "user").put("content", "Call probe.");
        return body;
    }

    private int probe(ConnectionRef ref) {
        return gateway.call(UUID.randomUUID(), ref, LlmApiProtocol.OPENAI_COMPLETIONS, probeBody())
                .status();
    }

    private @Nullable Timestamp connectionTime(ConnectionRef ref, String column) {
        String table = ref.scope() == UsageFundingSource.WORKSPACE ? "workspace_llm_connection" : "llm_connection";
        return fixtureRows.queryForObject(
                "SELECT " + column + " FROM " + table + " WHERE id = ?", Timestamp.class, ref.connectionId());
    }
}
