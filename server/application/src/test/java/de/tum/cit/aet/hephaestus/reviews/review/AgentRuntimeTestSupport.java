package de.tum.cit.aet.hephaestus.reviews.review;

import static org.awaitility.Awaitility.await;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.gateway.RunAdmission;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxDispatcher;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.spi.EndedRunInputs;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.CreateWorkspaceLlmConnectionRequestDTO;
import de.tum.cit.aet.hephaestus.aimodels.catalog.CreateWorkspaceLlmModelRequestDTO;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmAuthMode;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmDataOperator;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmConnectionService;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmModelService;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelAssignmentRequestDTO;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelAssignmentService;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.mentor.composer.CompositionClosing;
import de.tum.cit.aet.hephaestus.mentor.composer.ReviewComposeSandboxKind;
import de.tum.cit.aet.hephaestus.reviews.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.awaitility.core.ConditionTimeoutException;
import org.eclipse.jgit.util.FileUtils;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * The agent runtime of a review test, short of the sandbox container: a stub model provider behind the real proxy, a
 * priced review model bound in a workspace, and a composer that decides nothing. Import it with {@link Sandbox}, which
 * registers {@link ReviewSandboxStub} as the sandbox claims. The provider lives as long as the context.
 */
@TestComponent
@RequiredArgsConstructor
public class AgentRuntimeTestSupport implements InitializingBean, DisposableBean {

    /** The review model's context window and output bound, which a scan's budget reserves per call. */
    static final int CONTEXT_WINDOW = 128_000;

    static final int MAX_OUTPUT_TOKENS = 4_096;

    /** The prompt tokens that each stub answer reports unless a test sets more. */
    static final int PROMPT_TOKENS = 12;

    /** The review model's price per million tokens: input, output, cache read and cache write. */
    static final LlmPriceSnapshot PRICE = new LlmPriceSnapshot(
            UsageFundingSource.WORKSPACE,
            UsagePricingState.PRICED,
            null,
            null,
            new BigDecimal("0.10"),
            new BigDecimal("0.40"),
            new BigDecimal("0.05"),
            new BigDecimal("0.10"));

    @TestConfiguration(proxyBeanMethods = false)
    public static class Sandbox {
        @Bean
        @Primary
        ReviewSandboxStub reviewSandboxStub(ObjectMapper mapper) {
            return new ReviewSandboxStub(mapper);
        }
    }

    /** The settings of the one application that every class of the agent runtime shares. */
    public static class Settings implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override
        public void initialize(ConfigurableApplicationContext application) {
            // The Kubernetes sandbox runtime needs a fixed gateway port.
            int port = FixedGatewayPort.pick();
            TestPropertyValues.of(
                            // The shared database is a copy that is already migrated. A migration stops the leases of
                            // the tests beside this start, also when it has nothing to do.
                            "spring.liquibase.enabled=false",
                            "hephaestus.agent.enabled=true",
                            "hephaestus.sandbox.gateway.port=" + port,
                            // A review's sandbox reaches the gateway at this address, as the claim passes it.
                            "hephaestus.agent.sandbox.gateway-url=http://127.0.0.1:" + port,
                            "hephaestus.sandbox.kubernetes.namespace=agent-runtime",
                            // The stub provider listens on this host.
                            "hephaestus.llm.egress.allow-loopback=true",
                            // A scan pins and captures the repository from its mirror.
                            "hephaestus.git.enabled=true",
                            "hephaestus.fabric.root=" + ROOT.resolve("fabric"))
                    .applyTo(application);
        }
    }

    /** The files of the agent runtime: its mirrors, and the local upstreams that a scan fetches from. */
    static final Path ROOT = temporaryRoot();

    private final MockWebServer provider = new MockWebServer();
    private volatile int promptTokens = PROMPT_TOKENS;
    private final AtomicReference<@Nullable Runnable> duringModelCall = new AtomicReference<>();
    /** The dispatch of each workspace that a test asked for. */
    private final Map<Long, SandboxDispatcher> dispatchers = new ConcurrentHashMap<>();

    /** The settlement of each workspace that a test asked for. */
    private final Map<Long, Runnable> completions = new ConcurrentHashMap<>();

    private final WorkspaceLlmConnectionService connections;
    private final WorkspaceLlmModelService models;
    private final ModelAssignmentService bindings;
    private final AgentRuns agentRuns;
    private final ReviewComposeSandboxKind composeKind;
    private final CompositionClosing compositionClosing;
    private final TransactionTemplate transactions;
    private final JdbcTemplate jdbc;
    private final ReviewSandboxStub sandbox;
    private final AgentSandboxes sandboxes;
    private final List<SandboxRunKind> kinds;
    private final EndedRunInputs inputs;
    private final RunAdmission admission;
    private final MeterRegistry meters;
    private final BeanFactory beans;

    @Override
    public void afterPropertiesSet() throws IOException {
        provider.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                var during = duringModelCall.getAndSet(null);
                if (during != null) during.run();
                return new MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "application/json")
                        .body("""
                            {"id":"stub","object":"chat.completion","created":1,"model":"review",
                             "choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"MET"}}],
                             "usage":{"prompt_tokens":%d,"completion_tokens":3,"total_tokens":%d}}
                            """.formatted(promptTokens, promptTokens + 3))
                        .build();
            }
        });
        provider.start();
    }

    @Override
    public void destroy() {
        forgetWorkspaces();
        provider.close();
    }

    private void forgetWorkspaces() {
        dispatchers.values().forEach(SandboxDispatcher::destroy);
        dispatchers.clear();
        completions.clear();
    }

    /** The directory goes when the JVM ends, because the application keeps its mirrors here until then. */
    private static Path temporaryRoot() {
        try {
            Path root = Files.createTempDirectory("agent-runtime");
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    FileUtils.delete(root.toFile(), FileUtils.RECURSIVE | FileUtils.IGNORE_ERRORS);
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            }));
            return root;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /** The stubs are as at the start of the application. Each test calls this first. */
    public void reset() {
        promptTokens = PROMPT_TOKENS;
        sandbox.reset();
        forgetWorkspaces();
        try {
            // The provider keeps each request with its body until it is taken.
            boolean taken;
            do taken = provider.takeRequest(0, TimeUnit.MILLISECONDS) != null;
            while (taken);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    /** Each later stub answer reports {@code tokens} prompt tokens, so each model call costs what they are worth. */
    void reportPromptTokens(int tokens) {
        promptTokens = tokens;
    }

    /** The requests that reached the stub model provider so far. */
    int modelRequests() {
        return provider.getRequestCount();
    }

    /**
     * One pass of the dispatch over the due runs of this workspace. The dispatch of the instance would also start a
     * sandbox for each due run of a test beside this one, whose own stub could then never start it.
     */
    void dispatch(long workspaceId) {
        dispatchers.computeIfAbsent(workspaceId, this::dispatcherOf).dispatch();
    }

    /** One pass of the settlement over the ended jobs of this workspace. */
    void complete(long workspaceId) {
        completions
                .computeIfAbsent(workspaceId, id -> RuntimeJobTestData.completionOf(beans, transactions, id))
                .run();
    }

    private SandboxDispatcher dispatcherOf(long workspaceId) {
        AgentRuns own = mock(AgentRuns.class, delegatesTo(agentRuns));
        doAnswer(call -> {
                    var subjects = jdbc.query(
                            "SELECT concurrency_key FROM agent_run WHERE workspace_id = ? AND state = 'QUEUED'",
                            (row, number) -> Objects.requireNonNull(row.getString(1)),
                            workspaceId);
                    int offset = call.getArgument(1);
                    int limit = call.getArgument(2);
                    return agentRuns.dueOf(call.getArgument(0), List.of(workspaceId), subjects).stream()
                            .skip(offset)
                            .limit(limit)
                            .toList();
                })
                .when(own)
                .due(anySet(), anyInt(), anyInt());
        return new SandboxDispatcher(
                sandboxes, own, kinds, Map.of(AgentSandboxKind.REVIEW, Integer.MAX_VALUE), inputs, admission, meters);
    }

    /**
     * Binds a priced review model on the stub provider to practice reviews in {@code workspace}, as its admin does. The
     * admin's workspace context stays set for the caller; the test clears it after each test.
     */
    public void bindReviewModel(Workspace workspace) {
        bindReviewModel(workspace, null, DataHandlingTier.UNDECLARED);
    }

    /** A model of an outside provider: it also serves the private review of a member who allows cloud AI. */
    public void bindCloudReviewModel(Workspace workspace) {
        bindReviewModel(workspace, LlmDataOperator.PROVIDER, DataHandlingTier.CLOUD);
    }

    /** A model that the organization runs: it also serves the private review of a member who allows only such AI. */
    public void bindInHouseReviewModel(Workspace workspace) {
        bindReviewModel(workspace, LlmDataOperator.OWN_ORGANISATION, DataHandlingTier.IN_HOUSE);
    }

    private void bindReviewModel(Workspace workspace, @Nullable LlmDataOperator operator, DataHandlingTier tier) {
        LlmCatalogTestFixtures.allowWorkspaceConnections(jdbc, true);
        WorkspaceContext context =
                WorkspaceContext.fromWorkspace(workspace, Set.of(Membership.WorkspaceRole.ADMIN), null);
        WorkspaceContextHolder.setContext(context);
        var connection = connections.create(
                context,
                new CreateWorkspaceLlmConnectionRequestDTO(
                        null,
                        "stub-provider",
                        provider.url("/v1").toString(),
                        LlmApiProtocol.OPENAI_COMPLETIONS,
                        LlmAuthMode.BEARER,
                        "stub-key",
                        true,
                        null));
        Long model = models.create(
                        context,
                        connection.getId(),
                        new CreateWorkspaceLlmModelRequestDTO(
                                null,
                                "review",
                                "review",
                                CONTEXT_WINDOW,
                                MAX_OUTPUT_TOKENS,
                                null,
                                operator,
                                null,
                                true,
                                PricingMode.PRICED,
                                PRICE.per1mInputUsd(),
                                PRICE.per1mOutputUsd(),
                                PRICE.per1mCacheReadUsd(),
                                PRICE.per1mCacheWriteUsd(),
                                null,
                                null))
                .getId();
        bindings.upsertBinding(
                context, ModelPurpose.PRACTICE_REVIEW, tier, new ModelAssignmentRequestDTO(null, model, null, true));
    }

    /**
     * Runs each queued composition of the review as its review sandbox's loop would, with a model that decides nothing:
     * the run withholds what is open and ends, so the review can end.
     */
    void composeQueued(UUID reviewId) {
        var queued = jdbc.queryForList(
                "SELECT r.workspace_id, r.concurrency_key FROM agent_run r JOIN review_job j ON j.run_id = r.id"
                        + " WHERE j.review_id = ? AND r.kind = 'REVIEW_COMPOSE' AND r.state = 'QUEUED'",
                reviewId);
        for (var row : queued) {
            long workspaceId = ((Number) Objects.requireNonNull(row.get("workspace_id"))).longValue();
            String subject = (String) Objects.requireNonNull(row.get("concurrency_key"));
            var sandbox =
                    new AgentSandboxes.LiveSandbox(UUID.randomUUID(), workspaceId, subject, AgentSandboxKind.REVIEW);
            // The lease and the claim commit together, as the gateway's next does.
            var run = transactions.execute(status -> agentRuns
                    .claimSubject(workspaceId, subject, Set.of(AgentRunKind.REVIEW_COMPOSE))
                    .filter(lease -> composeKind.claimed(sandbox, lease))
                    .map(lease -> new SandboxRun(sandbox, lease.fence(), lease.kind(), lease.attempt()))
                    .orElse(null));
            if (run == null) continue;
            var prepared = composeKind.prepare(run);
            var composing = prepared.composing();
            if (!prepared.decision().withheld())
                compositionClosing.withholdOpen(composing.job(), composing.identity(), CompositionStop.NO_DECISION);
            transactions.executeWithoutResult(status -> composeKind.end(run, SandboxRunKind.Outcome.COMPLETED));
        }
    }

    /**
     * Runs the review of a team's version to its end, with a model that meets its practice and cites these lines of the
     * version, in this order.
     */
    public void settleCiting(UUID reviewId, List<String> quotes) {
        sandbox.citeTeamLines(quotes);
        settle(reviewId);
    }

    /**
     * Settles the review, and runs {@code during} while the model works on its first practice, before a result exists.
     */
    public void settleWith(UUID reviewId, Runnable during) {
        duringModelCall.set(during);
        settle(reviewId);
        if (duringModelCall.getAndSet(null) != null) throw new AssertionError("The review called no model");
    }

    /** What the sandbox of the review read about how much of the work was sent; null when its folder says nothing. */
    public @Nullable String extentOf(UUID reviewId) {
        return sandbox.extentOf(reviewId);
    }

    /**
     * The dispatch starts the review's sandbox, the sandbox measures and ends its run, and the server's completion
     * settles each practice of the review: each pass here does what a scheduler does outside the test profile.
     */
    public void settle(UUID reviewId) {
        long workspaceId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT workspace_id FROM review WHERE id = ?", Long.class, reviewId));
        try {
            await().atMost(Duration.ofMinutes(2)).until(() -> {
                dispatch(workspaceId);
                sandbox.drive();
                composeQueued(reviewId);
                complete(workspaceId);
                // A practice withheld at its start is final before the review that held it ends.
                return !jdbc.queryForList(
                                "SELECT p.status FROM review_practice p JOIN review r ON r.id = p.review_id"
                                        + " WHERE p.review_id = ? AND p.status IN ('DONE', 'WITHHELD', 'FAILED')"
                                        + " AND r.status NOT IN ('QUEUED', 'RUNNING')",
                                String.class,
                                reviewId)
                        .isEmpty();
            });
        } catch (ConditionTimeoutException timeout) {
            throw new AssertionError("The review did not settle: " + state(reviewId) + " " + sandbox.calls, timeout);
        }
    }

    private String state(UUID reviewId) {
        return jdbc.queryForList("""
                        SELECT j.status, j.processing_status, j.exit_code, j.error_message, r.state, r.stop_reason,
                            v.status AS review_status, v.stop_reason AS review_stop_reason
                        FROM review_job j JOIN agent_run r ON r.id = j.run_id JOIN review v ON v.id = j.review_id
                        WHERE j.review_id = ?
                        """, reviewId).toString();
    }
}
