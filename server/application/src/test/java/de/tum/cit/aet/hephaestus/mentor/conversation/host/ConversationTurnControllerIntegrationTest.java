package de.tum.cit.aet.hephaestus.mentor.conversation.host;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.delivery.spi.ConversationCopyWriteFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.BasisSourceEdge;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationControllerAdvice;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnProgress;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnAttempt;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnEvidence;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnStarts;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.TurnRunsAdapter;
import de.tum.cit.aet.hephaestus.mentor.feedback.ConversationFeedbackRows;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationClaims;
import de.tum.cit.aet.hephaestus.platform.errors.GlobalControllerAdvice;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workflows.attempt.AttemptKeyFixtures;
import de.tum.cit.aet.hephaestus.workflows.attempt.AttemptSigningKey;
import de.tum.cit.aet.hephaestus.workflows.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.workflows.attempt.AttemptTokenVerifier;
import de.tum.cit.aet.hephaestus.workflows.gateway.AgentConcurrentWriteAdvice;
import de.tum.cit.aet.hephaestus.workflows.gateway.AgentGatewayErrorFixtures;
import de.tum.cit.aet.hephaestus.workflows.gateway.AgentRunController;
import de.tum.cit.aet.hephaestus.workflows.gateway.SandboxGatewayConnector;
import de.tum.cit.aet.hephaestus.workflows.gateway.SandboxRunArgumentResolver;
import de.tum.cit.aet.hephaestus.workflows.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.workflows.proxy.SandboxGatewayFixtures;
import de.tum.cit.aet.hephaestus.workflows.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.workflows.run.AgentRuns;
import de.tum.cit.aet.hephaestus.workflows.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.workflows.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.workflows.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.workflows.sandbox.claim.SandboxOwnerFixtures;
import de.tum.cit.aet.hephaestus.workflows.sandbox.claim.SourceCarrierSandboxes;
import de.tum.cit.aet.hephaestus.workflows.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.workflows.spi.ModelKind;
import de.tum.cit.aet.hephaestus.workflows.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.workflows.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.workflows.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.workflows.usage.ModelCallFailure;
import de.tum.cit.aet.hephaestus.workflows.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.workflows.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceControllerAdvice;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import jakarta.persistence.EntityManager;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.AdditionalAnswers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.web.servletapi.SecurityContextHolderAwareRequestFilter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The routes of one conversation turn run through the production sandbox credential filter, run resolver and
 * controller advice. The test profile disables the sandbox runtime, so these controllers use the context's beans.
 * Requests send the contract files in {@code conversation-turn-contract/} with the sandbox credential and run fence.
 */
class ConversationTurnControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private EntityManager entityManager;

    private static final String QUESTION = "How should I pin the deployment image?";

    private static final String RUN_PATH = "/internal/agent/runs/{runId}/";
    private static final String TURN_PATH = RUN_PATH + "turn/";

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnRepository turnRepository;

    @Autowired
    private ConversationTurnAccess turnAccess;

    @Autowired
    private ConversationTurnCompletion completion;

    @Autowired
    private ConversationTurnProgress progress;

    @Autowired
    private MeterRegistry metrics;

    @Autowired
    private AgentRuns agentRuns;

    /** This fixture's signing key; the test profile disables the sandbox runtime. */
    private static final AttemptSigningKey KEY = AttemptSigningKey.generate();

    private final AttemptTokenIssuer issuer = new AttemptTokenIssuer(AttemptKeyFixtures.keyring(KEY));

    private final AttemptTokenVerifier verifier =
            new AttemptTokenVerifier(AttemptKeyFixtures.keyring(KEY), new SimpleMeterRegistry());

    @Autowired
    private JsonMapper mapper;

    @Autowired
    private LlmUsageRecorder usage;

    @Autowired
    private RunModelUsage runUsage;

    private ConversationTurns conversationTurns;
    private ConversationTurnController controller;
    private MockMvc gateway;
    private MockMvc direct;
    private User developer;
    private long developerAccount;
    private Workspace workspace;
    private Conversation conversation;
    private ConversationTurn turn;
    private AgentSandboxes sandboxes;
    private AgentSandboxes.LiveSandbox sandbox;
    private TurnAttempt attempt;

    @BeforeEach
    void claimATurn() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        developer = persistUser("ask-turn-" + suffix);
        workspace =
                createWorkspace("ask-turn-" + suffix, "Hephaestus Turn", "ask-turn-org", AccountType.ORG, developer);
        developerAccount = accountId(developer);
        conversation = conversations.findOrCreateMain(workspace.getId(), developerAccount);
        turn = ConversationTurnStarts.askAndStart(beans, metrics, workspace.getId(), conversation.getId(), QUESTION);
        attempt = new TurnAttempt(
                turn.getId(),
                workspace.getId(),
                developerAccount,
                conversation.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()));
        sandboxes = SandboxOwnerFixtures.owner(beans, issuer);
        sandbox = sandboxes.ensure(
                workspace.getId(), "conversation:" + conversation.getId(), AgentSandboxKind.CONVERSATION);
        conversationTurns = ConversationTurnFixtures.turns(beans, sandboxes);
        controller = controller(ConversationTurnFixtures.contexts(beans));
        gateway = gateway(controller);
        direct = gateway;
    }

    private ConversationTurnController controller(ConversationTurnContexts contexts) {
        return new ConversationTurnController(contexts, completion, conversationTurns, runUsage);
    }

    /** The controller behind the gateway's own credential filter. */
    private MockMvc gateway(ConversationTurnController served) throws Exception {
        // The gateway chain hands the controller its Authentication through the servlet API, as Spring Security does.
        var servletApi = new SecurityContextHolderAwareRequestFilter();
        servletApi.afterPropertiesSet();
        var kind = new TurnSandboxRunKind(
                ConversationTurnStarts.admitting(beans, metrics),
                beans.getBean(TurnRunsAdapter.class),
                agentRuns,
                conversationTurns,
                ConversationTurnFixtures.contexts(beans),
                turnAccess,
                turns,
                completion,
                mapper,
                metrics);
        var runController = new AgentRunController(
                agentRuns,
                sandboxes,
                beans.getBean(TransactionTemplate.class),
                List.of(kind),
                mock(SourceCarrierSandboxes.class));
        return MockMvcBuilders.standaloneSetup(served, runController)
                .setCustomArgumentResolvers(new SandboxRunArgumentResolver(
                        agentRuns, beans.getBean(AgentRunAuthority.class), beans.getBean(Tracer.class)))
                .defaultRequest(get("/").requestAttr(SandboxGatewayConnector.PEER_ATTRIBUTE, "127.0.0.1")
                        .header(SandboxRunArgumentResolver.RUN_HEADER, turn.getRunId())
                        .header(SandboxRunArgumentResolver.EPOCH_HEADER, turn.getAttempt()))
                .setControllerAdvice(
                        AgentGatewayErrorFixtures.errors(),
                        new AgentConcurrentWriteAdvice(),
                        new ConversationControllerAdvice(),
                        new WorkspaceControllerAdvice(),
                        problemDetails(),
                        new GlobalControllerAdvice())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper))
                .addFilters(SandboxGatewayFixtures.sandboxCredentialFilter(verifier, sandboxes), servletApi)
                .build();
    }

    /** What {@code spring.mvc.problemdetails.enabled} registers: a status exception answers with its status. */
    private static ResponseEntityExceptionHandler problemDetails() {
        return new ProblemDetails();
    }

    @ControllerAdvice
    @Order(0)
    private static final class ProblemDetails extends ResponseEntityExceptionHandler {}

    private static String piId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    /** The signed token of this conversation sandbox, valid for five more minutes. */
    private String credential() {
        return issuer.issueForSandbox(
                sandbox.id(),
                sandbox.workspaceId(),
                sandbox.subjectKey(),
                Instant.now().plusSeconds(300));
    }

    private ResultActions call(String method, String endpoint, int attempt, String body) throws Exception {
        var request = switch (method) {
            case "POST" -> post((endpoint.equals("lease") ? RUN_PATH : TURN_PATH) + endpoint, turn.getRunId());
            case "PUT" -> put(TURN_PATH + endpoint, turn.getRunId());
            default -> throw new IllegalArgumentException(method);
        };
        return gateway.perform(request.header(SandboxRunArgumentResolver.EPOCH_HEADER, attempt)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + credential())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    /**
     * A request body exactly as the Hephaestus host sends it, or the context it reads. {@code conversation-turn-api.spec.ts} checks
     * that the host's own HTTP client sends and reads these same files.
     */
    private static String contract(String name) throws IOException {
        return new ClassPathResource("agent/conversation-turn-contract/" + name)
                .getContentAsString(StandardCharsets.UTF_8);
    }

    /** The names of every object field, nested ones as {@code parent.child}. */
    private static Set<String> fieldNames(JsonNode node, String prefix) {
        Set<String> names = new TreeSet<>();
        for (String name : node.propertyNames()) {
            names.add(prefix + name);
            if (node.path(name).isObject()) {
                names.addAll(fieldNames(node.path(name), prefix + name + "."));
            }
        }
        return names;
    }

    /** A Pi message entry as the host's session manager writes it. */
    private static String piMessage(String id, String parentId, String message) {
        return """
                {"type":"message","id":"%s","parentId":"%s","timestamp":"2026-10-08T07:00:01.000Z","message":%s}""".formatted(id, parentId, message);
    }

    private static String assistantText(String text) {
        return """
                {"role":"assistant","content":[{"type":"text","text":"%s"}],"api":"openai-responses",\
                "provider":"hephaestus","model":"test-model","usage":{"input":120,"output":40,"cacheRead":0,\
                "cacheWrite":0,"totalTokens":160},"stopReason":"stop","timestamp":1791529201000}""".formatted(text);
    }

    /** The entry this turn stored for the Pi entry {@code piId}. */
    private ConversationEntry stored(String piId) {
        return storedFor(piId).orElseThrow(() -> new AssertionError("No entry stored for Pi entry " + piId));
    }

    private Optional<ConversationEntry> storedFor(String piId) {
        return ConversationLedgerFixtures.turnEntries(entityManager, workspace.getId(), turn.getId()).stream()
                .filter(entry -> {
                    JsonNode payload = entry.getPayload();
                    return payload != null && piId.equals(payload.path("id").asString(""));
                })
                .findFirst();
    }

    /** When the lease of the turn's run ends. */
    private Instant runLeasedUntil() {
        return Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT leased_until FROM agent_run WHERE id = ?", Timestamp.class, turn.getRunId()))
                .toInstant();
    }

    private ConversationTurn reloaded() {
        return turnRepository.findById(turn.getId()).orElseThrow();
    }

    /** Takes the lease back from this attempt as the lease reaper does once it expires; the turn is queued again. */
    private void loseTheLease() {
        claims.takeBack(turn);
    }

    @Test
    void shouldServeTheContextInTheShapeTheHostReadsWhenItAsksWithTheTurnCredential() throws Exception {
        String served = gateway.perform(get(RUN_PATH + "context", turn.getRunId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + credential()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionId").value(conversation.getId().toString()))
                .andExpect(jsonPath("$.prompt").value(containsString(QUESTION)))
                .andExpect(jsonPath("$.model.apiProtocol").value("openai-responses"))
                .andExpect(jsonPath("$.model.modelId").value("test-model"))
                .andExpect(jsonPath("$.situation").value(containsString(ConversationTurnEvidence.START)))
                .andExpect(jsonPath("$.loadContext").value(false))
                .andExpect(jsonPath("$.linkFeedback").value(true))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        // A null field is left out of the response; the host reads a missing one as null.
        assertThat(fieldNames(mapper.readTree(served), ""))
                .isSubsetOf(fieldNames(mapper.readTree(contract("context.response.json")), ""))
                .contains(
                        "sessionId",
                        "entries",
                        "prompt",
                        "situation",
                        "model.apiProtocol",
                        "model.modelId",
                        "systemPrompt");
    }

    /**
     * A goal without a workspace is one from before answers used goals, or one saved outside a workspace. It and a goal
     * for another workspace stay out of the situation, and so do the words that an edit replaced or a Forget removed.
     */
    @Test
    void shouldGiveTheTurnOnlyTheGoalThatThePersonKeepsForThisWorkspace() {
        var contexts = ConversationTurnFixtures.contexts(beans);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        UUID goal = UUID.randomUUID();
        assertNoGoal(contexts);
        owner.update(
                "INSERT INTO personal_goal(account_id, goal_id, words, revision) VALUES (?, ?, 'Ask earlier', 1)",
                developerAccount,
                goal);
        assertNoGoal(contexts);
        Workspace other = createWorkspace(
                "ask-other-" + goal.toString().substring(0, 8), "Other", "ask-other-org", AccountType.ORG, developer);
        saveGoalFor(other, "Ask earlier");
        assertNoGoal(contexts);

        saveGoalFor(workspace, "Ask earlier");
        var asked = contexts.context(attempt);
        assertThat(asked.context().situation())
                .contains("Their saved goal, in their own words: \"Ask earlier\".")
                .doesNotContain("No saved goal");
        assertThat(asked.sources()).contains(ConversationBasis.Source.goal(goal));

        saveGoalFor(workspace, "Explain my reasons");
        assertThat(contexts.context(attempt).context().situation())
                .contains("\"Explain my reasons\"")
                .doesNotContain("Ask earlier");

        owner.update(
                "UPDATE personal_goal SET words = NULL, workspace_id = NULL WHERE account_id = ?", developerAccount);
        assertNoGoal(contexts);
    }

    /** The person forgets or edits the goal while the build runs: the handoff releases no context with the old words. */
    @Test
    void shouldReleaseNoContextWithAGoalThatChangedDuringTheBuild() {
        var contexts = ConversationTurnFixtures.contexts(beans);
        var transactions = beans.getBean(TransactionTemplate.class);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO personal_goal(account_id, goal_id, words, revision, workspace_id, workspace_revision)"
                                + " VALUES (?, ?, 'Ask earlier', 1, ?, 1)",
                        developerAccount,
                        UUID.randomUUID(),
                        workspace.getId());
        var prepared = contexts.context(attempt);

        saveGoalFor(workspace, "Explain my reasons");

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> contexts.bindSources(attempt, prepared)))
                .isInstanceOfSatisfying(
                        ErrorResponseException.class,
                        failure -> assertThat(failure.getStatusCode().value()).isEqualTo(503));
        var rebuilt = contexts.context(attempt);
        transactions.executeWithoutResult(status -> contexts.bindSources(attempt, rebuilt));
        assertThat(rebuilt.context().situation()).contains("Explain my reasons");
    }

    /** A person can forget a goal and write another one before the loop asks for its context again. */
    @Test
    void shouldNameTheGoalOfTheLastContextWhenTheAttemptReadsAgain() throws Exception {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update(
                "INSERT INTO personal_goal(account_id, goal_id, words, revision) VALUES (?, ?, 'Ask earlier', 1)",
                developerAccount,
                UUID.randomUUID());
        saveGoalFor(workspace, "Ask earlier");
        assertThat(servedSituation()).contains("Ask earlier");
        UUID later = UUID.randomUUID();
        owner.update("UPDATE personal_goal SET goal_id = ? WHERE account_id = ?", later, developerAccount);
        saveGoalFor(workspace, "Explain my reasons");

        assertThat(servedSituation()).contains("Explain my reasons");

        assertThat(owner.queryForList(
                        "SELECT source_revision FROM basis_source_edge WHERE turn_id = ? AND source_kind = 'GOAL'",
                        String.class,
                        turn.getId()))
                .containsExactly(later.toString());
    }

    private String servedSituation() throws Exception {
        String served = gateway.perform(get(RUN_PATH + "context", turn.getRunId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + credential()))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(served).path("situation").asString();
    }

    private void assertNoGoal(ConversationTurnContexts contexts) {
        var prepared = contexts.context(attempt);
        assertThat(prepared.context().situation())
                .contains("No saved goal is in use here now.")
                .doesNotContain("Ask earlier", "Explain my reasons");
        assertThat(prepared.sources())
                .extracting(ConversationBasis.Source::kind)
                .doesNotContain(BasisSourceEdge.SourceKind.GOAL);
    }

    private void saveGoalFor(Workspace target, String words) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE personal_goal SET words = ?, workspace_id = ?, revision = revision + 1,"
                                + " workspace_revision = revision + 1"
                                + " WHERE account_id = ?",
                        words,
                        target.getId(),
                        developerAccount);
    }

    /** The build's guard against a caller's transaction ({@link ConversationTurnContexts#context}). */
    @Test
    void shouldRefuseToBuildATurnContextOrDocumentInsideATransaction() {
        var contexts = ConversationTurnFixtures.contexts(beans);
        var transactions = beans.getBean(TransactionTemplate.class);
        assertThatThrownBy(() -> transactions.execute(tx -> contexts.context(attempt)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("outside any transaction");
        assertThatThrownBy(() -> transactions.execute(tx -> contexts.document(attempt, "inputs/context/user.json")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("outside any transaction");
    }

    /**
     * Every model call of a turn sends the system prompt again. Detail that only some answers need belongs in the
     * context folder's {@code FIELDS.md}, which Hephaestus reads on demand. The tool descriptions are sent with every call
     * too, and this budget does not count them.
     */
    @Test
    void shouldKeepTheSystemPromptWithinItsBudgetWhenItServesTheContext() {
        assertThat(ConversationTurnContexts.SYSTEM_PROMPT.getBytes(StandardCharsets.UTF_8).length)
                .as("system prompt bytes")
                .isLessThanOrEqualTo(24 * 1024);
        assertThat(ConversationTurnFixtures.contexts(beans)
                        .context(attempt)
                        .context()
                        .systemPrompt())
                .isEqualTo(ConversationTurnContexts.SYSTEM_PROMPT);
    }

    @Test
    void shouldRenewTheLeaseOfTheTurnsRunWhenTheLoopRenewsIt() throws Exception {
        Instant claimedUntil = runLeasedUntil();

        call("POST", "lease", turn.getAttempt(), "{}").andExpect(status().isOk());

        assertThat(runLeasedUntil()).isAfter(claimedUntil);
        assertThat(reloaded().getStatus()).isEqualTo(ConversationTurn.Status.RUNNING);
    }

    @Test
    void shouldAnswerThatTheTurnStoppedAndStillTakeItsEndWhenTheDeveloperStopsIt() throws Exception {
        turns.stop(workspace.getId(), turn.getId());

        call("POST", "partial", turn.getAttempt(), """
                        {"sequence":1,"baseSequence":0,"prefix":0,"suffix":0,"text":"{}"}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type")
                        .value(ProblemType.CONVERSATION_TURN_STOPPED.uri().toString()))
                .andExpect(jsonPath("$.stop").value("developer"));
        call("POST", "lease", turn.getAttempt(), "{}").andExpect(status().isOk());
        call("POST", "end", turn.getAttempt(), """
                        {"outcome":"STOPPED","entries":[%s],"reason":null}""".formatted(
                                piMessage("s0a1b2c3", "question", assistantText("First, tag the"))))
                .andExpect(status().isNoContent());

        ConversationTurn stopped = reloaded();
        assertThat(stopped.getStatus()).isEqualTo(ConversationTurn.Status.STOPPED);
        assertThat(turns.isHeld(stopped)).isFalse();
        assertThat(stored("s0a1b2c3").getText()).isEqualTo("First, tag the");
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 1})
    void shouldAnswerThatTheDeadlinePassedAndStillTakeTheEndWhenTheAttemptRunsPastIt(long millisPastDeadline)
            throws Exception {
        jdbc.update("""
                UPDATE agent_run SET deadline = clock_timestamp() + make_interval(secs => ?) - (? * interval '1 millisecond')
                WHERE id = ? AND workspace_id = ?
                """, TurnRunsAdapter.GRACE.toSeconds(), millisPastDeadline, turn.getRunId(), workspace.getId());

        direct.perform(post(TURN_PATH + "partial", turn.getRunId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + credential())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sequence":1,"baseSequence":0,"prefix":0,"suffix":0,"text":"{}"}"""))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.stop").value("deadline"));
        direct.perform(post(TURN_PATH + "end", turn.getRunId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + credential())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(contract("end-deadline.request.json")))
                .andExpect(status().isNoContent());

        assertThat(reloaded().getStatus()).isEqualTo(ConversationTurn.Status.FAILED);
    }

    @Test
    void shouldRefuseAPartialWhenTheStartedRunHasNoDeadline() throws Exception {
        // The database permits clearing a deadline only on requeue.
        claims.takeBackUnbilled(turn);
        turn = claims.claim(turn);

        call("POST", "partial", turn.getAttempt(), """
                        {"sequence":1,"baseSequence":0,"prefix":0,"suffix":0,"text":"{}"}""")
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.title").value("Workspace operation failed"));

        assertThat(reloaded().getStatus()).isEqualTo(ConversationTurn.Status.RUNNING);
    }

    /** One readable observation with its problems. */
    private static AssessmentPort.Observation result(UUID resultId, UUID... problems) {
        return new AssessmentPort.Observation(
                resultId,
                UUID.randomUUID(),
                "clear-names",
                null,
                1,
                1,
                "scm.pull_request",
                "v1",
                ResultOutcome.NOT_MET,
                null,
                Instant.EPOCH,
                null,
                null,
                null,
                AssessmentPort.StoredWorkVersion.UNKNOWN,
                List.of(),
                Stream.of(problems)
                        .map(id -> new AssessmentPort.Problem(id, Severity.MAJOR, "Problem summary", null, null))
                        .toList(),
                List.of(),
                null,
                null,
                null,
                null,
                null,
                null,
                new HistoryCustody(true, false, List.of(), List.of(), List.of()));
    }

    /** The gateway in front of a controller whose turn contexts read these results and claim through this store. */
    private MockMvc gatewayWith(AssessmentPort results, ConversationClaims feedback) throws Exception {
        gateway = gateway(controller(ConversationTurnFixtures.contexts(beans, results, feedback)));
        return gateway;
    }

    @Test
    void shouldLinkTheDevelopersOwnResultAndRefuseAnyOtherWhenTheTurnLinksAResult() throws Exception {
        UUID theirs = UUID.randomUUID();
        UUID colleaguesResult = UUID.randomUUID();
        AssessmentPort.Observation own = result(theirs);
        AssessmentPort results = mock(AssessmentPort.class);
        when(results.observation(workspace.getId(), developerAccount, theirs)).thenReturn(Optional.of(own));
        gatewayWith(results, mock(ConversationClaims.class));

        call(
                        "POST",
                        "link-result",
                        turn.getAttempt(),
                        contract("link-result.request.json").replaceAll("[0-9a-f-]{36}", theirs.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resultId").value(theirs.toString()));
        call("POST", "link-result", turn.getAttempt(), """
                        {"resultId":"%s"}""".formatted(colleaguesResult))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").isString());
        call("POST", "link-result", turn.getAttempt(), """
                        {"resultId":"%s"}""".formatted(UUID.randomUUID()))
                .andExpect(status().isUnprocessableContent());
    }

    /** The exact read decides alone: not how old the result is, how many are newer, or whether a list still names it. */
    @Test
    void shouldLinkAProblemOnlyWhileTheDeveloperMayReadTheResultThatCarriesIt() throws Exception {
        UUID olderThanTheHistory = UUID.randomUUID();
        UUID revoked = UUID.randomUUID();
        AssessmentPort results = mock(AssessmentPort.class);
        AssessmentPort.Observation older = result(UUID.randomUUID(), olderThanTheHistory);
        AssessmentPort.Observation listed = result(UUID.randomUUID(), revoked);
        when(results.observations(eq(workspace.getId()), eq(developerAccount), any(), anyInt()))
                .thenReturn(new AssessmentPort.ObservationHistory(List.of(listed), 0, true));
        when(results.observation(workspace.getId(), developerAccount, listed.resultId()))
                .thenReturn(Optional.of(listed));
        when(results.observationOfProblem(workspace.getId(), developerAccount, olderThanTheHistory))
                .thenReturn(Optional.of(older));
        when(results.observationOfProblem(workspace.getId(), developerAccount, revoked))
                .thenReturn(Optional.empty());
        gatewayWith(results, mock(ConversationClaims.class));

        call("POST", "link-problem", turn.getAttempt(), """
                        {"problemId":"%s"}""".formatted(olderThanTheHistory))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.problemId").value(olderThanTheHistory.toString()));
        call("POST", "link-problem", turn.getAttempt(), """
                        {"problemId":"%s"}""".formatted(revoked))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void shouldShowFeedbackOnlyWhileTheAttemptHoldsItsClaimWhenTheTurnShowsFeedback() throws Exception {
        UUID ready = UUID.randomUUID();
        UUID taken = UUID.randomUUID();
        ConversationClaims store = mock(ConversationClaims.class);
        when(store.claimConversationCopy(workspace.getId(), developerAccount, ready, turn.getId(), turn.getAttempt()))
                .thenReturn(Optional.of(
                        new ConversationCopyWriteFence(ready, UUID.randomUUID(), turn.getId(), Instant.now())));
        when(store.claimConversationCopy(workspace.getId(), developerAccount, taken, turn.getId(), turn.getAttempt()))
                .thenReturn(Optional.empty());
        gatewayWith(mock(AssessmentPort.class), store);

        call("POST", "show-feedback", turn.getAttempt(), """
                        {"feedbackId":"%s"}""".formatted(ready))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.feedbackId").value(ready.toString()));
        call("POST", "show-feedback", turn.getAttempt(), """
                        {"feedbackId":"%s"}""".formatted(taken))
                .andExpect(status().isUnprocessableContent());
        verify(store)
                .claimConversationCopy(workspace.getId(), developerAccount, ready, turn.getId(), turn.getAttempt());
    }

    /**
     * {@code show_feedback} claims through the real store in the transaction that holds the turn. A claim that took its
     * own transaction would wait for the turn row that its caller holds, which PostgreSQL does not see as a deadlock.
     */
    @Test
    void shouldShowTheAttemptsClaimedFeedbackWithoutWaitingForItsOwnTurnWhenTheTurnShowsFeedback() throws Exception {
        UUID own = ConversationFeedbackRows.claimedBy(
                jdbc, workspace.getId(), developerAccount, turn.getId(), "Pin the deployment image.");
        User colleague =
                persistUser("ask-turn-colleague-" + UUID.randomUUID().toString().substring(0, 8));
        ensureMembership(workspace, colleague, Membership.WorkspaceRole.MEMBER);
        UUID colleagues = ConversationFeedbackRows.claimedBy(
                jdbc, workspace.getId(), accountId(colleague), turn.getId(), "Pin the deployment image.");

        assertThat(showFeedback(own)).isEqualTo(200);
        assertThat(showFeedback(colleagues))
                .as("feedback of another developer than the turn's")
                .isEqualTo(422);
        assertThat(ConversationFeedbackRows.settled(jdbc, colleagues)).isEqualTo("UNCONFIRMED/WRITE_STARTED/-");
    }

    /**
     * The status of {@code show_feedback} for the feedback. A request that is still waiting after ten seconds fails the
     * test, and its waiting statement is cancelled, as a lock timeout would end it.
     */
    private int showFeedback(UUID feedbackId) {
        var shown = CompletableFuture.supplyAsync(() -> {
            try {
                return call("POST", "show-feedback", turn.getAttempt(), """
                                {"feedbackId":"%s"}""".formatted(feedbackId))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        });
        try {
            return assertThat(shown).succeedsWithin(Duration.ofSeconds(10)).actual();
        } finally {
            var administrator = PostgreSQLTestContainer.administrator();
            new JdbcTemplate(new DriverManagerDataSource(
                            administrator.jdbcUrl(), administrator.username(), administrator.password()))
                    .queryForList("""
                            SELECT pg_cancel_backend(pid) FROM pg_stat_activity
                            WHERE datname = current_database() AND wait_event_type = 'Lock'
                              AND query LIKE '%FROM conversation_turn t%FOR SHARE OF t%'
                            """);
        }
    }

    @Test
    void shouldFindTheEarlierMessagesWithEveryFilterTheHostSendsWhenTheTurnSearches() throws Exception {
        String query = contract("search.request.json");
        call("POST", "end", turn.getAttempt(), contract("end.request.json")).andExpect(status().isNoContent());
        String asked = "What did we say about the deployment?";
        turn = ConversationTurnStarts.askAndStart(beans, metrics, workspace.getId(), conversation.getId(), asked);
        gateway = gateway(controller); // Each request names the run of the new turn.

        call("POST", "search", turn.getAttempt(), query)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hits[0].branch").value("this"))
                .andExpect(jsonPath("$.hits[0].from").value("developer"))
                .andExpect(jsonPath("$.hits[0].excerpt").value(containsString("deployment")))
                .andExpect(jsonPath("$.hits[*].from", hasItem("you")))
                // The turn has its own question in front of it.
                .andExpect(jsonPath("$.hits[*].excerpt", not(hasItem(asked))))
                // In the developer's zone with its weekday, as every time a turn reads.
                .andExpect(jsonPath("$.hits[0].createdAt")
                        .value(matchesPattern("[A-Z][a-z]{2} \\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2} [+-]\\d{2}:\\d{2}")));
        // A field the worker does not bind would be dropped without an error, and the search would ignore it.
        assertThat(mapper.readValue(query, ConversationTurnController.SearchRequest.class))
                .hasNoNullFieldsOrProperties();
    }

    @Test
    void shouldRetryTheEndAfterAnErasureFenceWithoutLosingTheLeaseOrAnswer() throws Exception {
        var erasure = beans.getBean(PersonDataCopyFence.class).erase();
        try (erasure) {
            call("POST", "end", turn.getAttempt(), contract("end.request.json"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().string("Retry-After", "1"));
            assertThat(reloaded().getStatus()).isEqualTo(ConversationTurn.Status.RUNNING);
            assertThat(ConversationLedgerFixtures.turnEntries(entityManager, workspace.getId(), turn.getId()))
                    .hasSize(1);
        }
        call("POST", "end", turn.getAttempt(), contract("end.request.json")).andExpect(status().isNoContent());
        assertThat(reloaded().getStatus()).isEqualTo(ConversationTurn.Status.DONE);
        assertThat(stored("a0a1b2c3").getText()).isEqualTo("Pin it by digest.");
    }

    @Test
    void shouldStoreTheEntriesWhenTheHostEndsTheTurn() throws Exception {
        String done = contract("end.request.json");

        call("POST", "end", turn.getAttempt(), done).andExpect(status().isNoContent());

        assertThat(reloaded().getStatus()).isEqualTo(ConversationTurn.Status.DONE);
        assertThat(ConversationLedgerFixtures.turnEntries(entityManager, workspace.getId(), turn.getId()))
                .extracting(ConversationEntry::getKind)
                .containsExactly(
                        ConversationEntry.Kind.USER,
                        ConversationEntry.Kind.ANSWER,
                        ConversationEntry.Kind.TOOL_RESULT,
                        ConversationEntry.Kind.TOOL_RESULT,
                        ConversationEntry.Kind.ANSWER);
        assertThat(stored("q0a1b2c3").getText()).isEqualTo(QUESTION);
        ConversationEntry fetched = stored("f0a1b2c3");
        assertThat(Objects.requireNonNull(fetched.getPayload()).path("parentId").asString(""))
                .isEqualTo("c0a1b2c3");
        assertThat(stored("a0a1b2c3").getText()).isEqualTo("Pin it by digest.");

        call("POST", "end", turn.getAttempt(), done).andExpect(status().isConflict());
        assertThat(ConversationLedgerFixtures.turnEntries(entityManager, workspace.getId(), turn.getId()))
                .as("a repeated end stores nothing twice")
                .hasSize(5);
    }

    @Test
    void shouldRefuseATokenOfAnotherWorkspaceAndReadOrWriteNothingOfTheTurn() throws Exception {
        String foreign = issuer.issueForSandbox(
                sandbox.id(),
                workspace.getId() + 1,
                sandbox.subjectKey(),
                Instant.now().plusSeconds(300));
        int entries = ConversationLedgerFixtures.turnEntries(entityManager, workspace.getId(), turn.getId())
                .size();

        // The turn's row holds no lease for that workspace, as for an attempt that ended.
        gateway.perform(get(RUN_PATH + "context", turn.getRunId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + foreign))
                .andExpect(status().isUnauthorized());
        gateway.perform(post(TURN_PATH + "end", turn.getRunId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + foreign)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(contract("end.request.json")))
                .andExpect(status().isUnauthorized());

        assertThat(reloaded().getStatus()).isEqualTo(ConversationTurn.Status.RUNNING);
        assertThat(ConversationLedgerFixtures.turnEntries(entityManager, workspace.getId(), turn.getId()))
                .as("the foreign end stored nothing")
                .hasSize(entries);
    }

    @Test
    void shouldRefuseTheEndAndStoreNothingWhenAnEntryHasNoTypeOrId() throws Exception {
        String withoutType = piId();
        String withoutId = piId();

        call("POST", "end", turn.getAttempt(), """
                        {"outcome":"DONE","reason":null,"entries":[{"id":"%s","parentId":"question",\
                        "timestamp":"2026-10-08T07:00:01.000Z","message":%s}]}""".formatted(withoutType, assistantText("No type")))
                .andExpect(status().isBadRequest());
        call("POST", "end", turn.getAttempt(), """
                        {"outcome":"DONE","reason":null,"entries":[{"type":"message","parentId":"%s",\
                        "timestamp":"2026-10-08T07:00:01.000Z","message":%s}]}""".formatted(withoutId, assistantText("No id")))
                .andExpect(status().isBadRequest());

        assertThat(reloaded().getStatus()).isEqualTo(ConversationTurn.Status.RUNNING);
        assertThat(storedFor(withoutType)).isEmpty();
        assertThat(ConversationLedgerFixtures.turnEntries(entityManager, workspace.getId(), turn.getId()))
                .noneMatch(entry -> "No id".equals(entry.getText()));
    }

    @Test
    void shouldWordTheFailureForTheDeveloperWhenTheHostEndsATurnPastItsDeadline() throws Exception {
        call("POST", "end", turn.getAttempt(), contract("end-deadline.request.json"))
                .andExpect(status().isNoContent());

        ConversationTurn ended = reloaded();
        assertThat(ended.getStatus()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(ended.getError()).isEqualTo(ConversationTurnCompletion.TOOK_TOO_LONG);
        assertThat(ended.getFailureCause()).isEqualTo("its conversation sandbox reported DEADLINE: deadline");
        assertThat(ended.getFailedCall())
                .as("no model call of the attempt failed")
                .isNull();
        assertThat(ended.getFailedCallStatus()).isNull();
    }

    @Test
    void shouldRecordTheLastFailedModelCallOnTheTurnWhenTheHostEndsItFailed() throws Exception {
        UUID firstCall = failedCall(new ModelCallFailure("WebClientRequestException", null));
        UUID lastCall = failedCall(new ModelCallFailure("upstream_status", 503));

        call("POST", "end", turn.getAttempt(), """
                        {"outcome":"FAILED","entries":[],"reason":"ERROR","detail":"provider_unavailable"}""").andExpect(status().isNoContent());

        ConversationTurn ended = reloaded();
        assertThat(ended.getStatus()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(ended.getFailureCause()).isEqualTo("its conversation sandbox reported ERROR: provider_unavailable");
        assertThat(ended.getFailedCall()).isEqualTo("upstream_status");
        assertThat(ended.getFailedCallStatus()).isEqualTo(503);
        assertThat(usage.latestFailure(workspace.getId(), Objects.requireNonNull(turn.getRunId()), turn.getAttempt()))
                .as("the committed end retains the durable failure")
                .isEqualTo(new ModelCallFailure("upstream_status", 503));
        assertThat(jdbc.queryForObject(
                        "SELECT call_failure ->> 'kind' FROM llm_usage_event WHERE id = ?", String.class, firstCall))
                .isEqualTo("WebClientRequestException");
        assertThat(jdbc.queryForObject(
                        "SELECT (call_failure ->> 'status')::integer FROM llm_usage_event WHERE id = ?",
                        Integer.class,
                        lastCall))
                .isEqualTo(503);
    }

    @Test
    void shouldStillRecordTheFailedModelCallWhenTheEndRollsBackAndTheHostRepeatsIt() throws Exception {
        UUID failedCall = failedCall(new ModelCallFailure("upstream_status", 503));
        ConversationTurnCompletion failingOnce = mock(ConversationTurnCompletion.class);
        doThrow(new DataAccessResourceFailureException("the database went away"))
                .doAnswer(AdditionalAnswers.delegatesTo(completion))
                .when(failingOnce)
                .end(anyLong(), any(), anyInt(), any(), any());
        gateway = gateway(new ConversationTurnController(
                ConversationTurnFixtures.contexts(beans), failingOnce, conversationTurns, runUsage));
        String end = """
                {"outcome":"FAILED","entries":[],"reason":"ERROR","detail":"provider_unavailable"}""";

        call("POST", "end", turn.getAttempt(), end).andExpect(status().is5xxServerError());
        assertThat(reloaded().getStatus()).isEqualTo(ConversationTurn.Status.RUNNING);
        assertThat(jdbc.queryForObject(
                        "SELECT (call_failure ->> 'status')::integer FROM llm_usage_event WHERE id = ?",
                        Integer.class,
                        failedCall))
                .isEqualTo(503);
        call("POST", "end", turn.getAttempt(), end).andExpect(status().isNoContent());

        ConversationTurn ended = reloaded();
        assertThat(ended.getStatus()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(ended.getFailedCall()).isEqualTo("upstream_status");
        assertThat(ended.getFailedCallStatus()).isEqualTo(503);
    }

    private UUID failedCall(ModelCallFailure failure) {
        return Objects.requireNonNull(beans.getBean(TransactionTemplate.class).execute(tx -> {
            UUID id = usage.open(new LlmUsageRecorder.OpenCall(
                    workspace.getId(),
                    Objects.requireNonNull(turn.getRunId()),
                    turn.getAttempt(),
                    "CONVERSATION_TURN",
                    UsageSourceType.CONVERSATION_TURN,
                    turn.getId(),
                    turn.getAttempt(),
                    null,
                    ModelKind.CHAT,
                    null,
                    "test-model",
                    new LlmPriceSnapshot(
                            UsageFundingSource.INSTANCE,
                            UsagePricingState.NO_CHARGE,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null),
                    null));
            usage.complete(id, workspace.getId(), null, failure);
            return id;
        }));
    }

    @Test
    void shouldRecordAHostDetailOutsideTheClosedSetAsUnrecognized() throws Exception {
        call("POST", "end", turn.getAttempt(), """
                        {"outcome":"FAILED","entries":[],"reason":"ERROR","detail":"provider said: rate limited for alice@example.com"}""").andExpect(status().isNoContent());

        assertThat(reloaded().getFailureCause()).isEqualTo("its conversation sandbox reported ERROR: unrecognized");
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldTellTheDeveloperThatTheModelStoppedRespondingWhenTheHostEndsAStalledTurn(CapturedOutput output)
            throws Exception {
        call("POST", "end", turn.getAttempt(), """
                        {"outcome":"FAILED","entries":[],"reason":"STALLED","detail":"upstream_stalled"}""").andExpect(status().isNoContent());

        ConversationTurn ended = reloaded();
        assertThat(ended.getStatus()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(ended.getError()).isEqualTo(ConversationTurns.MODEL_STOPPED_ANSWERING);
        assertThat(output.getAll()).contains("failed: its conversation sandbox reported STALLED: upstream_stalled");
    }

    /**
     * An end in the shape a host of the previous release sends, whose detail is the provider's error text. The worker
     * log names the reason and that the detail is unrecognized; neither the key nor the question it quotes reach it.
     */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldLogNoneOfTheHostsWordsWhenAFailedEndCarriesFreeText(CapturedOutput output) throws Exception {
        String key = "sk-canary-7Qx9";
        String quoted = "my private question about the outage";

        call("POST", "end", turn.getAttempt(), """
                        {"outcome":"FAILED","entries":[],"reason":"ERROR",\
                        "detail":"Incorrect API key provided: %s for \\"%s\\""}""".formatted(key, quoted)).andExpect(status().isNoContent());

        ConversationTurn ended = reloaded();
        assertThat(ended.getStatus()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(ended.getError()).isEqualTo(ConversationTurns.COULD_NOT_FINISH);
        assertThat(output.getAll())
                .contains("conversation turn " + turn.getId() + " attempt " + turn.getAttempt()
                        + " failed: its conversation sandbox reported ERROR: unrecognized")
                .doesNotContain(key)
                .doesNotContain(quoted);
    }

    /**
     * The loop makes each change of its partial answer, so any server forwards it: here a whole snapshot, then a change
     * made from it, rebuild the answer for every reader.
     */
    @Test
    void shouldForwardTheLoopsChangesSoReadersRebuildTheWholeAnswer() throws Exception {
        String first = "{\"activity\":\"writing\",\"messages\":[{\"content\":[{\"type\":\"text\",\"text\":\"Pin\"}]}]}";
        String next = first.replace("\"Pin\"", "\"Pin the image\"");
        int prefix = first.indexOf("Pin") + 3;
        int suffix = first.length() - prefix;

        call("POST", "partial", turn.getAttempt(), update(10, 0, 0, 0, first)).andExpect(status().isNoContent());
        call("POST", "partial", turn.getAttempt(), update(11, 10, prefix, suffix, " the image"))
                .andExpect(status().isNoContent());

        Awaitility.await()
                .atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(progress.snapshot(reloaded()))
                        .isEqualTo(JsonMapper.shared().readTree(next)));
    }

    @Test
    void shouldRefuseAPartialAnswerThatCouldBeNoChangeOfItsAttempt() throws Exception {
        call("POST", "partial", turn.getAttempt(), update(0, 0, 0, 0, "{}")).andExpect(status().isBadRequest());
        call("POST", "partial", turn.getAttempt(), update(5, 5, 0, 0, "x")).andExpect(status().isBadRequest());
    }

    /** The loop stops sending an answer that readers would drop; both sides hold the one limit. */
    @Test
    void shouldStopThePartialAnswerAtTheLengthReadersKeep() throws Exception {
        String protocol =
                new ClassPathResource("agent/conversation-host-protocol.js").getContentAsString(StandardCharsets.UTF_8);
        Matcher limit = Pattern.compile("MAX_PARTIAL_CHARS = ([0-9 *]+);").matcher(protocol);
        assertThat(limit.find())
                .as("conversation-host-protocol.js declares MAX_PARTIAL_CHARS")
                .isTrue();
        long chars = 1;
        Matcher factor = Pattern.compile("[0-9]+").matcher(limit.group(1));
        while (factor.find()) {
            chars *= Long.parseLong(factor.group());
        }

        assertThat(chars).isEqualTo(ConversationTurnProgress.MAX_SNAPSHOT_CHARS);
    }

    private static String update(long sequence, long base, int prefix, int suffix, String text) {
        return JsonMapper.shared()
                .createObjectNode()
                .put("sequence", sequence)
                .put("baseSequence", base)
                .put("prefix", prefix)
                .put("suffix", suffix)
                .put("text", text)
                .toString();
    }

    /** The worker logs exactly the kinds of failure the host names; a kind only one side knows is lost. */
    @Test
    void shouldKnowEveryKindOfFailureWhenTheHostNamesIt() throws Exception {
        String protocol =
                new ClassPathResource("agent/conversation-host-protocol.js").getContentAsString(StandardCharsets.UTF_8);
        int start = protocol.indexOf("FAILURE_DETAILS = [");
        assertThat(start)
                .as("conversation-host-protocol.js declares FAILURE_DETAILS")
                .isNotNegative();
        String list = protocol.substring(start, protocol.indexOf("];", start));
        Set<String> named = new TreeSet<>();
        Matcher kind = Pattern.compile("\"([a-z_]+)\"").matcher(list);
        while (kind.find()) {
            named.add(kind.group(1));
        }

        assertThat(named).isEqualTo(new TreeSet<>(ConversationTurnController.FAILURE_DETAILS));
    }

    @Test
    void shouldRefuseTheEndWhenItNamesNoOutcome() throws Exception {
        call("POST", "end", turn.getAttempt(), """
                        {"entries":[]}""").andExpect(status().isBadRequest());

        assertThat(reloaded().getStatus()).isEqualTo(ConversationTurn.Status.RUNNING);
    }

    @Test
    void shouldAnswerConflictAndStoreNothingWhenTheAttemptLostItsLease() throws Exception {
        loseTheLease();
        String late = piId();

        call("POST", "end", turn.getAttempt(), lateEnd(late)).andExpect(status().isConflict());

        assertThat(storedFor(late)).isEmpty();
        assertThat(reloaded().getStatus()).isEqualTo(ConversationTurn.Status.QUEUED);
    }

    @Test
    void shouldAnswerAConflictProblemWhenTheLeaseIsLostAfterTheGatewayAdmittedTheCall() throws Exception {
        loseTheLease();
        String late = piId();

        direct.perform(post(TURN_PATH + "end", turn.getRunId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + credential())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(lateEnd(late)))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Lease lost"))
                .andExpect(jsonPath("$.detail").value(ProxyAttempt.ATTEMPT_ENDED))
                .andExpect(result -> {
                    var problem = mapper.readValue(result.getResponse().getContentAsString(), ProblemDetail.class);
                    assertThat(Optional.ofNullable(problem.getType()).orElse(URI.create("about:blank")))
                            .hasToString("about:blank");
                });

        assertThat(storedFor(late)).isEmpty();
    }

    @Test
    void shouldAnswerNotFoundWhenTheCredentialIsForAnotherTurn() throws Exception {
        direct.perform(post(TURN_PATH + "end", UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + credential())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"outcome":"DONE","entries":[],"reason":null}"""))
                .andExpect(status().isNotFound());

        assertThat(reloaded().getStatus()).isEqualTo(ConversationTurn.Status.RUNNING);
    }

    /** An end that carries one answer. */
    private static String lateEnd(String piId) {
        return """
                {"outcome":"DONE","reason":null,"entries":[%s]}""".formatted(piMessage(piId, "question", assistantText("Too late.")));
    }
}
