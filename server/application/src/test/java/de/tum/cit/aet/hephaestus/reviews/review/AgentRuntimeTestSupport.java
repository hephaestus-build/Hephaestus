package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxDispatcher;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunReaper;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.CreateWorkspaceLlmConnectionRequestDTO;
import de.tum.cit.aet.hephaestus.aimodels.catalog.CreateWorkspaceLlmModelRequestDTO;
import de.tum.cit.aet.hephaestus.aimodels.catalog.InstanceLlmSettings;
import de.tum.cit.aet.hephaestus.aimodels.catalog.InstanceLlmSettingsRepository;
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
import de.tum.cit.aet.hephaestus.mentor.composer.CompositionSessions;
import de.tum.cit.aet.hephaestus.mentor.composer.ReviewComposeSandboxKind;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowPin;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowVersionService;
import de.tum.cit.aet.hephaestus.reviews.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCompletionService;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.awaitility.core.ConditionTimeoutException;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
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

    private final MockWebServer provider = new MockWebServer();
    private volatile int promptTokens = PROMPT_TOKENS;
    private final AtomicReference<@Nullable Runnable> duringModelCall = new AtomicReference<>();
    private volatile @Nullable ToolAnswer toolAnswer;
    private final InstanceLlmSettingsRepository instanceLlmSettings;
    private final WorkspaceLlmConnectionService connections;
    private final WorkspaceLlmModelService models;
    private final ModelAssignmentService bindings;
    private final AgentRuns agentRuns;
    private final ObjectMapper mapper;
    private final PracticeRepository practices;
    private final PracticeVersionService practiceVersions;
    private final WorkflowVersionService packages;
    private final ReviewComposeSandboxKind composeKind;
    private final CompositionClosing compositionClosing;
    private final CompositionSessions sessions;
    private final AgentRunReaper reaper;
    private final TransactionTemplate transactions;
    private final JdbcTemplate jdbc;
    private final ReviewSandboxStub sandbox;
    private final SandboxDispatcher dispatcher;
    private final ReviewJobCompletionService completion;
    private final Map<UUID, Writer> writers = new ConcurrentHashMap<>();

    @Override
    public void afterPropertiesSet() throws IOException {
        provider.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                var during = duringModelCall.getAndSet(null);
                if (during != null) during.run();
                var tool = toolAnswer;
                if (tool != null && offers(request, tool.name())) return json(toolCall(tool));
                return json("""
                            {"id":"stub","object":"chat.completion","created":1,"model":"review",
                             "choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"MET"}}],
                             "usage":{"prompt_tokens":%d,"completion_tokens":3,"total_tokens":%d}}
                            """.formatted(promptTokens, promptTokens + 3));
            }
        });
        provider.start();
    }

    @Override
    public void destroy() {
        provider.close();
    }

    /** Each later stub answer reports {@code tokens} prompt tokens, so each model call costs what they are worth. */
    void reportPromptTokens(int tokens) {
        promptTokens = tokens;
    }

    /** Each later request that offers the tool {@code name} is answered with a call of it with {@code arguments}. */
    public void answerTool(String name, String arguments) {
        toolAnswer = new ToolAnswer(name, arguments);
    }

    private record ToolAnswer(String name, String arguments) {}

    private boolean offers(RecordedRequest request, String tool) {
        var body = request.getBody();
        if (body == null) return false;
        for (var offered : mapper.readTree(body.utf8()).path("tools"))
            if (tool.equals(offered.path("function").path("name").asString(""))) return true;
        return false;
    }

    private String toolCall(ToolAnswer tool) {
        return """
                {"id":"stub","object":"chat.completion","created":1,"model":"review",
                 "choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant","tool_calls":[
                  {"id":"call","type":"function","function":{"name":%s,"arguments":%s}}]}}],
                 "usage":{"prompt_tokens":%d,"completion_tokens":3,"total_tokens":%d}}
                """.formatted(
                        mapper.writeValueAsString(tool.name()),
                        mapper.writeValueAsString(tool.arguments()),
                        promptTokens,
                        promptTokens + 3);
    }

    private static MockResponse json(String body) {
        return new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build();
    }

    PracticeDefinition currentDefinition(long workspace, Practice practice) {
        return practiceVersions.definitionOf(practices
                .findWithDraftsByIdAndWorkspaceId(practice.getId(), workspace)
                .orElseThrow()
                .getCurrentVersion());
    }

    void useProgram(long workspace, Practice practice) {
        useProgram(workspace, practice, "export {};\n", List.of(), List.of(step("title", "CODE")));
    }

    /** A package that reads, asks the review model and decides in code. Another {@code program} is another version. */
    PracticeVersion useModelProgram(long workspace, Practice practice, String program) {
        return useProgram(
                workspace,
                practice,
                program,
                List.of("review-agent"),
                List.of(step("work", "READ"), step("judge", "AGENT"), step("title", "CODE")));
    }

    private static Map<String, String> step(String name, String kind) {
        return Map.of("name", name, "label", "Check " + name, "kind", kind);
    }

    private PracticeVersion useProgram(
            long workspace,
            Practice practice,
            String program,
            List<String> modelPurposes,
            List<Map<String, String>> steps) {
        var definition = currentDefinition(workspace, practice);
        var check = mapper.createObjectNode().put("itemKind", practice.getKind().value());
        modelPurposes.forEach(check.putArray("modelPurposes")::add);
        var manifest = mapper.writeValueAsString(Map.of(
                "format",
                "hephaestus.workflow/1",
                "name",
                "Check title",
                "runsTogether",
                true,
                "steps",
                steps,
                "practices",
                Map.of("title", check)));
        long workflow = packages.save(
                workspace, "check-title", Map.of("workflow.json", manifest, "workflow.ts", program), null);
        return practiceVersions.appendWithWorkflow(practice, definition, new WorkflowPin(workflow, "title"), null);
    }

    void spendTheBudget(long workspace) {
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspace,
                bound -> assertThat(bound.update(
                                "UPDATE llm_budget SET monthly_usd = 0, origin = NULL WHERE workspace_id = ?",
                                workspace))
                        .isEqualTo(2));
    }

    /** The requests that reached the stub model provider so far. */
    int modelRequests() {
        return provider.getRequestCount();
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
        InstanceLlmSettings settings = instanceLlmSettings.findById((short) 1).orElseGet(() -> {
            InstanceLlmSettings created = new InstanceLlmSettings();
            created.setId((short) 1);
            return created;
        });
        settings.setAllowWorkspaceConnections(true);
        instanceLlmSettings.save(settings);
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
     * Runs each queued composition of the review as its review sandbox's loop would. The model decides nothing, unless
     * {@link #settleWithComment} gave it a comment: the run withholds what is open and ends, so the review can end.
     */
    void composeQueued(UUID reviewId) {
        var queued = jdbc.queryForList(
                "SELECT workspace_id, concurrency_key FROM agent_run WHERE concurrency_key = ?"
                        + " AND kind = 'REVIEW_COMPOSE' AND state = 'QUEUED'",
                "review:" + reviewId);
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
            if (!prepared.decision().withheld()) {
                var writer = writers.get(reviewId);
                if (writer != null && writer.write(composing)) {
                    loseLease(run.fence().runId());
                    continue;
                }
                compositionClosing.withholdOpen(composing.job(), composing.identity(), CompositionStop.NO_DECISION);
            }
            transactions.executeWithoutResult(status -> composeKind.end(run, SandboxRunKind.Outcome.COMPLETED));
        }
    }

    /** The server that writes stops: its lease expires, and the reaper lets the writing start again, due at once. */
    private void loseLease(UUID runId) {
        jdbc.update("UPDATE agent_run SET leased_until = clock_timestamp() - interval '1 second' WHERE id = ?", runId);
        reaper.reap();
        jdbc.update(
                "UPDATE agent_run SET available_at = clock_timestamp() - interval '1 second'"
                        + " WHERE state = 'QUEUED' AND concurrency_key ="
                        + " (SELECT concurrency_key FROM agent_run WHERE id = ?)",
                runId);
    }

    /** A model that writes one comment on the work, for the first result that its check tool offers. */
    @RequiredArgsConstructor
    private final class Writer {
        private final String comment;
        private final boolean lostOnce;
        private boolean accepted;

        /** @return whether the server that ran this attempt is lost now */
        boolean write(ResultAdmissionService.Composing composing) {
            var next = sessions.next(composing.job(), composing.identity(), Set.of())
                    .orElse(null);
            if (!(next instanceof CompositionSessions.Session session
                    && session.destination() == FeedbackDestination.ON_WORK)) {
                if (!accepted)
                    throw new AssertionError("The writer got no session for the work: " + next + ", practices: "
                            + jdbc.queryForList(
                                    "SELECT status, reason FROM review_practice WHERE review_id = ?",
                                    composing.job().getReviewId()));
                return false;
            }
            boolean first = !accepted;
            publish(composing, session);
            accepted = true;
            return first && lostOnce;
        }

        private void publish(ResultAdmissionService.Composing composing, CompositionSessions.Session session) {
            var result = session.tools().stream()
                    .filter(tool -> tool.name().equals("check_package"))
                    .findFirst()
                    .orElseThrow()
                    .parameters()
                    .at("/properties/decisions/items/properties/resultId/enum/0")
                    .asString();
            var draft = mapper.createObjectNode();
            draft.putArray("decisions").addObject().put("resultId", result).put("disposition", "RAISE");
            draft.putArray("inline");
            // A model does not repeat itself word for word, and the same words would count as the same draft.
            String body = accepted ? "In other words: " + comment : comment;
            draft.putObject("summary").put("body", body).putArray("basedOn").add(result);
            var checked = call(composing, session, "check_package", draft);
            var receipt = mapper.readTree(checked.text());
            if (!receipt.hasNonNull("draftId")) throw new AssertionError(checked.text());
            var published = call(
                    composing,
                    session,
                    "publish_package",
                    mapper.createObjectNode()
                            .put("draftId", receipt.path("draftId").asString()));
            if (!published.published()) throw new AssertionError(published.text());
        }

        private CompositionSessions.ToolResult call(
                ResultAdmissionService.Composing composing,
                CompositionSessions.Session session,
                String tool,
                JsonNode arguments) {
            return sessions.tool(
                    composing.job(),
                    composing.identity(),
                    new CompositionSessions.ToolCall(
                            session.destination(),
                            tool,
                            tool,
                            arguments,
                            session.publicationContext(),
                            // Nothing is sent while the writer runs, so there is no answer of the provider to wait for.
                            Instant.now()));
        }
    }

    /**
     * Settles the review with a model that writes {@code comment} on the work.
     *
     * @param writerLost whether the server that writes is lost once, right after its comment was accepted
     */
    void settleWithComment(UUID reviewId, String comment, boolean writerLost) {
        writers.put(reviewId, new Writer(comment, writerLost));
        try {
            settle(reviewId);
        } finally {
            writers.remove(reviewId);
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
        try {
            await().atMost(Duration.ofMinutes(2))
                    .pollInterval(Duration.ofMillis(250))
                    .until(() -> {
                        dispatcher.dispatch();
                        sandbox.drive();
                        composeQueued(reviewId);
                        ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
                        completion.tick();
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
