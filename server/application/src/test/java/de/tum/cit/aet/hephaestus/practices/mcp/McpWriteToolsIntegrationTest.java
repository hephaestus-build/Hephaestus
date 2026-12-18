package de.tum.cit.aet.hephaestus.practices.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.core.auth.spi.McpClientGrants;
import de.tum.cit.aet.hephaestus.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.GroupAttributes;
import de.tum.cit.aet.hephaestus.practices.PracticeDraftService;
import de.tum.cit.aet.hephaestus.practices.PracticeFiles;
import de.tum.cit.aet.hephaestus.practices.PracticeGroupService;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogService;
import de.tum.cit.aet.hephaestus.practices.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.practices.review.PracticeTrialService;
import de.tum.cit.aet.hephaestus.practices.review.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.practices.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.practices.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.practices.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.practices.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.practices.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.practices.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.practices.spi.Severity;
import de.tum.cit.aet.hephaestus.practices.spi.StateBasis;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.AccountType;
import de.tum.cit.aet.hephaestus.workspace.Membership;
import de.tum.cit.aet.hephaestus.workspace.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspace.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContext;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.Advised;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The write tools of the workspace MCP endpoint (ADR 0110 § Tools): each changes the workspace through the service of
 * the HTTP handler it stands for, refuses what that handler refuses with the same reason, records the client on the
 * config audit row, and has a reverse. A grant without {@code practices:write} cannot call them.
 */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
class McpWriteToolsIntegrationTest extends RealAuthIntegrationTest {

    private static final String TRY = "try_practice";
    private static final String GET = "get_practice_trial";
    private static final String CLAIM = "trial-claim-marker";
    private static final String QUOTE = "trial-quote-marker";
    private static final String PATH = "trial-path-marker";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    private PracticeTrialService trials;

    @Autowired
    private McpClientGrants grants;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private MembershipRepository membershipRepository;

    @Autowired
    private PracticeGroupService groups;

    @Autowired
    private CatalogService catalog;

    @Autowired
    private PracticeFiles files;

    @Autowired
    private PracticeDraftService drafts;

    @Autowired
    private PracticeVersionRepository versions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MonitoredPullRequestData monitored;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MeterRegistry meterRegistry;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private McpAuthorizationFlow flow;
    private Workspace workspace;
    private long accountId;
    private String cookie;
    private String writeToken;

    @BeforeEach
    void connectAnAdminsClientThatMayWrite() {
        flow = new McpAuthorizationFlow(webTestClient, cookieName);
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        cookie = flow.signIn("mcp-write-" + suffix);
        accountId = McpAuthorizationFlow.accountId(cookie);
        workspace = new Workspace();
        workspace.setWorkspaceSlug("mcp-write-" + suffix);
        workspace.setDisplayName("MCP writes");
        workspace.setAccountLogin("mcp-write-org-" + suffix);
        workspace.setAccountType(AccountType.ORG);
        workspace.setRepositorySelection(RepositorySelection.ALL);
        workspace = workspaceRepository.save(workspace);
        Membership membership = new Membership();
        membership.setWorkspace(workspace);
        membership.setId(new Membership.Id(workspace.getId(), accountId));
        membership.setRole(Membership.WorkspaceRole.ADMIN);
        membershipRepository.save(membership);
        writeToken = flow.connect(cookie, workspace.getWorkspaceSlug(), "practices:read practices:write")
                .accessToken();
    }

    @Test
    void shouldAskForTheWriteScopeBeforeAWriteToolRunsWhenTheGrantOnlyReads() {
        String readToken = flow.connect(cookie, workspace.getWorkspaceSlug()).accessToken();
        double refusedBefore = counter("mcp.auth.refusals", "reason", "insufficient_scope");
        double readsBefore = counter("mcp.tool.calls", "tool", "get_review_settings");

        String challenge = flow.callTool(
                        readToken,
                        workspace.getWorkspaceSlug(),
                        request("set_feedback_delivery", Map.of("etag", "\"any\"", "deliveryStatus", "PAUSED")))
                .expectStatus()
                .isForbidden()
                .returnResult(Void.class)
                .getResponseHeaders()
                .getFirst(HttpHeaders.WWW_AUTHENTICATE);

        assertThat(challenge)
                .contains("error=\"insufficient_scope\"")
                .contains("scope=\"practices:write\"")
                .contains("resource_metadata=");
        assertThat(setting("practice_delivery_status")).isNotEqualTo("PAUSED");
        assertThat(call(readToken, "get_review_settings", Map.of())
                        .path("isError")
                        .asBoolean())
                .isFalse();
        assertThat(counter("mcp.auth.refusals", "reason", "insufficient_scope")).isEqualTo(refusedBefore + 1);
        assertThat(counter("mcp.tool.calls", "tool", "get_review_settings")).isEqualTo(readsBefore + 1);
    }

    /** The SDK reads a malformed byte as a replacement character, so the scope check must read the body the same way. */
    @Test
    void shouldAskForTheWriteScopeWhenTheBodyIsNotValidUtf8() {
        String readToken = flow.connect(cookie, workspace.getWorkspaceSlug()).accessToken();
        byte[] text = request("set_feedback_delivery", Map.of("etag", "\"MALFORMED\"", "deliveryStatus", "PAUSED"))
                .getBytes(StandardCharsets.UTF_8);
        String marker = "MALFORMED";
        int at = new String(text, StandardCharsets.UTF_8).indexOf(marker);
        byte[] body = new byte[text.length - marker.length() + 1];
        System.arraycopy(text, 0, body, 0, at);
        body[at] = (byte) 0xFF;
        System.arraycopy(text, at + marker.length(), body, at + 1, text.length - at - marker.length());

        flow.callTool(readToken, workspace.getWorkspaceSlug(), body)
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        assertThat(setting("practice_delivery_status")).isNotEqualTo("PAUSED");
    }

    private JsonNode createAndActivate(Map<String, Object> input) {
        var draft = structured(call(writeToken, "create_practice", input));
        assertThat(draft.path("state").asString()).isEqualTo("DRAFT");
        String slug = draft.path("slug").asString();
        assertThat(practiceState(workspace, slug)).isEqualTo("DRAFT");
        drafts.activate(context(), slug, draft.path("versionId").asString());
        return structured(call(writeToken, "get_practice", Map.of("slug", slug)));
    }

    private UUID finishTrial(String versionId) {
        return insertTrial(versionId, false, accountId);
    }

    private UUID insertTrial(String versionId, boolean running, long requester) {
        var item = jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id) VALUES (?,'scm.pull_request',43) RETURNING id",
                Long.class,
                workspace.getId());
        return insertTrial(versionId, running, requester, Objects.requireNonNull(item));
    }

    private UUID insertTrial(String versionId, boolean running, long requester, long item) {
        var id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review(id,workspace_id,item_id,kind,item_version,origin,requested_by_id,status,ordered_at,
                    completed_at,version_kind,audience)
                VALUES (?,?,?,'ITEM','v1','TRIAL',?,?,now(),CASE WHEN ? THEN NULL ELSE now() END,'ITEM_REVISION','OPERATIONAL')
                """, id, workspace.getId(), item, requester, running ? "RUNNING" : "COMPLETE", running);
        jdbc.update("""
                INSERT INTO review_practice(review_id,practice_id,workspace_id,practice_version_id,status,level)
                SELECT ?,practice_id,workspace_id,id,'DONE','ITEM' FROM practice_version WHERE workspace_id=? AND id=?
                """, id, workspace.getId(), Long.parseLong(versionId));
        return id;
    }

    @ParameterizedTest
    @ValueSource(strings = {TRY, GET})
    void shouldChallengeWithoutABodyWhenTheGrantEnds(String tool) {
        double before = refusals("invalid_token");
        UUID grant = grantOf(writeToken);
        trialCall(
                        tool,
                        () -> assertThat(grants.revoke(workspace.getId(), grant, accountId))
                                .isTrue())
                .expectStatus()
                .isUnauthorized()
                .expectHeader()
                .valueEquals(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\", " + resourceMetadata())
                .expectBody()
                .isEmpty();
        assertThat(grants.activeGrants(workspace.getId()))
                .extracting(McpClientGrants.Grant::id)
                .doesNotContain(grant);
        assertThat(refusals("invalid_token")).isEqualTo(before + 1);
    }

    @ParameterizedTest
    @ValueSource(strings = {TRY, GET})
    void shouldAskForWriteWithoutABodyWhenOnlyReadRemains(String tool) {
        double before = refusals("insufficient_scope");
        UUID grant = grantOf(writeToken);
        trialCall(
                        tool,
                        () -> assertThat(jdbc.update(
                                        "UPDATE mcp_client_grant SET scopes = 'practices:read' WHERE workspace_id = ? AND id = ?",
                                        workspace.getId(),
                                        grant))
                                .isOne())
                .expectStatus()
                .isForbidden()
                .expectHeader()
                .valueEquals(
                        HttpHeaders.WWW_AUTHENTICATE,
                        "Bearer error=\"insufficient_scope\", scope=\"practices:write\", " + resourceMetadata())
                .expectBody()
                .isEmpty();
        assertThat(refusals("insufficient_scope")).isEqualTo(before + 1);
        assertThat(grants.activeGrants(workspace.getId()))
                .filteredOn(row -> row.id().equals(grant))
                .singleElement()
                .satisfies(row -> assertThat(row.scopes()).containsExactly("practices:read"));
    }

    @ParameterizedTest
    @ValueSource(strings = {TRY, GET})
    void shouldGiveTheSameRoleRefusalAtReturnAndAtEntry(String tool) {
        var refused = meterRegistry
                .get("mcp.tool.calls")
                .tags("tool", tool, "outcome", "refused")
                .counter();
        double before = refused.count();
        double challenges = refusals("insufficient_scope");
        var atReturn = answer(trialCall(
                tool,
                () -> assertThat(jdbc.update(
                                "UPDATE membership SET role = 'MEMBER' WHERE workspace_id = ? AND account_id = ?",
                                workspace.getId(),
                                accountId))
                        .isOne()));
        assertThat(atReturn.toString()).doesNotContain(CLAIM, QUOTE, PATH, "NOT_MET");
        assertThat(atReturn.at("/result/structuredContent").isObject()).isFalse();
        assertThat(atReturn.at("/result/isError").asBoolean()).isTrue();
        assertThat(atReturn.at("/result/content/0/text").asString()).contains("Your role in this workspace");
        assertThat(refused.count()).isEqualTo(before + 1);
        assertThat(answer(
                        flow.callTool(writeToken, workspace.getWorkspaceSlug(), trialRequest(tool, UUID.randomUUID()))))
                .isEqualTo(atReturn);
        assertThat(refused.count()).isEqualTo(before + 2);
        assertThat(refusals("insufficient_scope")).isEqualTo(challenges);
    }

    @ParameterizedTest
    @ValueSource(strings = {TRY, GET})
    void shouldReturnTheFindingWhenTheGrantScopeAndRoleStillHold(String tool) {
        var result = answer(trialCall(tool, () -> {})).at("/result/structuredContent");
        assertThat(result.at("/problems/0/claim").asString()).isEqualTo(CLAIM);
        assertThat(result.at("/citations/0/path").asString()).isEqualTo(PATH);
        assertThat(result.at("/citations/0/untrustedWorkText").asString()).isEqualTo(QUOTE);
    }

    /**
     * What makes the source check of a pull request refuse it, as it refuses a review result of the same work. A No AI
     * choice is the control: the source check must not refuse an admin's read for it.
     */
    private enum Fence {
        NONE,
        AUTHOR_NO_AI,
        CONTRIBUTOR_BLOCKED,
        REPOSITORY_NOT_MONITORED,
        WORK_DELETED
    }

    static Stream<Arguments> toolsAndFences() {
        return Stream.of(TRY, GET).flatMap(tool -> Stream.of(Fence.values()).map(fence -> Arguments.of(tool, fence)));
    }

    /**
     * Both tools and the web route show what a trial found only while the source check permits the work, as for a
     * review result: not once its author is blocked, the workspace stops monitoring its repository, or the work is
     * marked deleted. The fence applies after the trial stored what it found. An author on No AI keeps the outcome,
     * because a withheld outcome would show staff that choice (ADR 0125); only the detail stays out of the MCP result.
     */
    @ParameterizedTest
    @MethodSource("toolsAndFences")
    void shouldShowNothingThatATrialFoundOnceTheSourceCheckRefusesTheWork(String tool, Fence fence) {
        // The trial attributes the work to the requester, so the No AI author is the requester.
        long author = fence == Fence.AUTHOR_NO_AI
                ? accountId
                : McpAuthorizationFlow.accountId(
                        flow.signIn("mcp-author-" + UUID.randomUUID().toString().substring(0, 8)));
        var tried = new AtomicReference<UUID>();

        var result = answer(trialCall(
                        tool,
                        author,
                        trial -> {
                            tried.set(trial);
                            withhold(fence, author, trial);
                        },
                        () -> {}))
                .at("/result/structuredContent");
        var web = trialOnTheWeb(Objects.requireNonNull(tried.get()));

        if (fence == Fence.AUTHOR_NO_AI) {
            assertThat(result.path("outcome").asString()).isEqualTo("NOT_MET");
            assertThat(result.path("outcomeRemoved").asBoolean()).isFalse();
            assertThat(result.path("detailWithheld").asBoolean()).isTrue();
            assertThat(result.toString()).doesNotContain(CLAIM, QUOTE, PATH);
            assertThat(web.path("outcomeRemoved").asBoolean()).isFalse();
            assertThat(web.path("outcome")
                            .path("citations")
                            .path(0)
                            .path("quote")
                            .asString())
                    .isEqualTo(QUOTE);
            return;
        }
        if (fence == Fence.NONE) {
            assertThat(result.path("outcome").asString()).isEqualTo("NOT_MET");
            assertThat(web.path("outcome")
                            .path("citations")
                            .path(0)
                            .path("quote")
                            .asString())
                    .isEqualTo(QUOTE);
            return;
        }
        for (var shown : List.of(result, web)) {
            assertThat(shown.hasNonNull("outcome")).isFalse();
            assertThat(shown.path("outcomeRemoved").asBoolean()).isTrue();
            assertThat(shown.toString()).doesNotContain(CLAIM, QUOTE, PATH, "NOT_MET");
        }
    }

    private void withhold(Fence fence, long author, UUID trial) {
        switch (fence) {
            case NONE -> {}
            case AUTHOR_NO_AI ->
                assertThat(jdbc.update(
                                "UPDATE account SET ai_choice = 'NO_AI', ai_choice_at = now() WHERE id = ?", author))
                        .isOne();
            case CONTRIBUTOR_BLOCKED ->
                assertThat(jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", author))
                        .isOne();
            case REPOSITORY_NOT_MONITORED ->
                assertThat(jdbc.update("DELETE FROM repository_to_monitor WHERE workspace_id = ?", workspace.getId()))
                        .isOne();
            case WORK_DELETED ->
                assertThat(jdbc.update(
                                "UPDATE issue SET deleted_at = now() WHERE id = (SELECT i.source_id FROM item i"
                                        + " JOIN review r ON r.item_id = i.id WHERE r.workspace_id = ? AND r.id = ?)",
                                workspace.getId(),
                                trial))
                        .isOne();
        }
    }

    /**
     * A run that the readiness check refused measured nothing and made no claim about the work. When the source check
     * later refuses the work, the trial keeps its own reason and shows no removed outcome, on the web route and in
     * the MCP tool.
     */
    @Test
    void shouldKeepWhyARunMeasuredNothingOnceTheSourceCheckRefusesTheWork() {
        long author = McpAuthorizationFlow.accountId(
                flow.signIn("mcp-author-" + UUID.randomUUID().toString().substring(0, 8)));
        var draft =
                structured(call(writeToken, "save_practice_draft", Map.of("slug", "explain", "files", draftFolder())));
        long item = monitored.pullRequest(workspace, accounts.findById(author).orElseThrow());
        UUID trial = insertTrial(draft.path("versionId").asString(), false, accountId, item);
        jdbc.update(
                "INSERT INTO review_item(workspace_id,review_id,practice_id,item_id,item_version,state,reason,detail)"
                        + " SELECT workspace_id,review_id,practice_id,?,'v1','WITHHELD',?,"
                        + "jsonb_build_object('developerId',CAST(? AS bigint))"
                        + " FROM review_practice WHERE workspace_id = ? AND review_id = ?",
                item,
                ReviewWithholdings.unmeasured(ReviewStopReason.READINESS_REFUSED)
                        .name(),
                accountId,
                workspace.getId(),
                trial);
        jdbc.update(
                "UPDATE review SET status = 'PARTIAL', stop_reason = 'READINESS_REFUSED' WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                trial);
        var web = trialOnTheWeb(trial);
        var overMcp = structured(call(writeToken, GET, Map.of("trialId", trial.toString())));
        assertThat(web.path("withheldReason").asString()).isEqualTo("READINESS_REFUSED");
        assertThat(web.path("outcomeRemoved").asBoolean(true)).isFalse();
        assertThat(overMcp.path("withheldReason").asString()).isEqualTo("READINESS_REFUSED");

        assertThat(jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", author))
                .isOne();

        assertThat(trialOnTheWeb(trial)).isEqualTo(web);
        assertThat(structured(call(writeToken, GET, Map.of("trialId", trial.toString()))))
                .isEqualTo(overMcp);
    }

    /** The trial as the web route returns it to the admin who started it. */
    private JsonNode trialOnTheWeb(UUID trial) {
        return JSON.readTree(Objects.requireNonNull(webTestClient
                .get()
                .uri("/workspaces/{slug}/practice-trials/{id}", workspace.getWorkspaceSlug(), trial)
                .header(HttpHeaders.COOKIE, cookieName + "=" + cookie)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody()));
    }

    private String resourceMetadata() {
        return "resource_metadata=\"" + McpAuthorizationFlow.ISSUER
                + "/.well-known/oauth-protected-resource/api/workspaces/" + workspace.getWorkspaceSlug() + "/mcp\"";
    }

    private double refusals(String reason) {
        return counter("mcp.auth.refusals", "reason", reason);
    }

    private static JsonNode answer(WebTestClient.ResponseSpec response) {
        return JSON.readTree(Objects.requireNonNull(response.expectStatus()
                .isOk()
                .expectHeader()
                .doesNotExist(HttpHeaders.WWW_AUTHENTICATE)
                .expectBody(String.class)
                .returnResult()
                .getResponseBody()));
    }

    private static String trialRequest(String tool, UUID trial) {
        return request(
                tool,
                TRY.equals(tool)
                        ? Map.of("practiceSlug", "explain", "itemId", "7", "waitSeconds", 10)
                        : Map.of("trialId", trial.toString()));
    }

    private WebTestClient.ResponseSpec trialCall(String tool, Runnable change) {
        return trialCall(tool, accountId, trial -> {}, change);
    }

    /**
     * Substitute a local trial of a monitored pull request that {@code author} wrote for the provider call. Both tools
     * still read its report, check its source and apply the AI choice. {@code before} runs before the call, and
     * {@code change} once the tool read the trial.
     */
    private WebTestClient.ResponseSpec trialCall(String tool, long author, Consumer<UUID> before, Runnable change) {
        var draft =
                structured(call(writeToken, "save_practice_draft", Map.of("slug", "explain", "files", draftFolder())));
        boolean running = TRY.equals(tool);
        long item = monitored.pullRequest(workspace, accounts.findById(author).orElseThrow());
        UUID trial = insertTrial(draft.path("versionId").asString(), running, accountId, item);
        jdbc.update("UPDATE account SET ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?", accountId);
        if (!running) storeFinding(trial);
        before.accept(trial);
        MethodInterceptor duringRead = invocation -> {
            if (invocation.getMethod().getName().equals("start")
                    && Objects.equals(invocation.getArguments()[0], workspace.getId())) {
                return trial;
            }
            var result = invocation.proceed();
            // A poll of try_practice reads the trial; both tools then read it as their client may.
            var read = result instanceof PracticeTrialService.ClientTrial client
                    ? client.trial()
                    : result instanceof TrialDTO trialRead ? trialRead : null;
            if (read != null
                    && read.id().equals(trial)
                    && (!running || !read.status().isTerminal())) {
                // Commit outside the read transaction, before the next poll or the return of a stored trial.
                change.run();
                if (running) storeFinding(trial);
            }
            return result;
        };
        var proxy = (Advised) trials;
        proxy.addAdvice(0, duringRead);
        try {
            var response = flow.callTool(writeToken, workspace.getWorkspaceSlug(), trialRequest(tool, trial));
            assertThat(jdbc.queryForObject(
                            "SELECT report::text FROM review WHERE workspace_id = ? AND id = ?",
                            String.class,
                            workspace.getId(),
                            trial))
                    .contains(CLAIM, QUOTE, PATH);
            return response;
        } finally {
            proxy.removeAdvice(duringRead);
        }
    }

    private void storeFinding(UUID trial) {
        record Assignment(long practice, long version, long item) {}
        var row = Objects.requireNonNull(jdbc.queryForObject(
                """
                SELECT p.practice_id, p.practice_version_id, r.item_id
                FROM review_practice p JOIN review r ON r.id = p.review_id AND r.workspace_id = p.workspace_id
                WHERE p.workspace_id = ? AND p.review_id = ?
                """, (rs, i) -> new Assignment(rs.getLong(1), rs.getLong(2), rs.getLong(3)), workspace.getId(), trial));
        var citation = new EvidenceCitation(
                new SourceKind("scm.pull-request.diff"), "inputs/diff", PATH, null, null, 3, 4, QUOTE, null, null);
        var problem = new ProblemCandidate(
                1, null, Severity.MAJOR, CLAIM, "Explanation", List.of(citation), new StateBasis("State"), null);
        var finding = new ResultCandidate(
                row.practice(),
                row.version(),
                row.item(),
                "v1",
                accountId,
                ResultOutcome.NOT_MET,
                "Summary",
                "Explanation",
                new ResultEvidence(List.of(citation), null, null, List.of()),
                null,
                new HostCoverage(true, null, 1, 0, 0, List.of()),
                List.of(problem));
        jdbc.update("""
                INSERT INTO review_item(workspace_id,review_id,practice_id,item_id,item_version,state,detail)
                VALUES (?,?,?,?,'v1','TRIED',jsonb_build_object('developerId',CAST(? AS bigint)))
                """, workspace.getId(), trial, row.practice(), row.item(), accountId);
        jdbc.update(
                "UPDATE review SET status = 'COMPLETE', completed_at = now(), report = CAST(? AS jsonb) WHERE workspace_id = ? AND id = ?",
                JSON.writeValueAsString(TrialReport.empty().with(finding)),
                workspace.getId(),
                trial);
    }

    @Test
    void shouldRefuseAnEarlierTrialEvenWhenTheReviewDigestMatches() {
        var input = Map.<String, Object>of("slug", "mcp-edited", "files", draftFolder());
        var first = structured(call(writeToken, "save_practice_draft", input));
        finishTrial(first.path("versionId").asString());
        var next = structured(call(writeToken, "save_practice_draft", input));
        assertThat(next.path("versionId")).isNotEqualTo(first.path("versionId"));
        var refused = call(writeToken, "put_practice_in_use", Map.of("slug", "mcp-edited"));
        assertThat(text(refused)).contains("TRIAL_REQUIRED");
        assertThat(practiceState(workspace, "mcp-edited")).isEqualTo("DRAFT");
    }

    @Test
    void shouldSaveTheWholeCriteriaEditBesideTheCurrentVersion() {
        var live =
                createAndActivate(Map.of("slug", "mcp-live", "kind", "scm.pull_request", "definition", definition()));
        var args = Map.<String, Object>of(
                "slug",
                "mcp-live",
                "expectedVersionId",
                live.path("expectedVersionId").asString(),
                "definition",
                Map.of("criteria", "Explain the change.", "name", "Also renamed"));
        var saved = structured(call(writeToken, "update_practice", args));
        assertThat(saved.path("proposedVersionId").asString())
                .isNotBlank()
                .isNotEqualTo(live.path("expectedVersionId").asString());
        assertThat(structured(call(writeToken, "update_practice", args)).path("proposedVersionId"))
                .isEqualTo(saved.path("proposedVersionId"));
        assertThat(structured(call(writeToken, "get_practice", Map.of("slug", "mcp-live"))))
                .isEqualTo(live);
        assertThat(jdbc.queryForObject(
                        "SELECT definition->>'criteria' FROM practice_version WHERE workspace_id=? AND id=? AND tried",
                        String.class,
                        workspace.getId(),
                        Long.parseLong(saved.path("proposedVersionId").asString())))
                .isEqualTo("Explain the change.");
    }

    @Test
    void shouldProposeEachReviewerContextEditAndApplyOtherGuidanceDirectly() {
        var slug = "mcp-context";
        var live = createAndActivate(Map.of("slug", slug, "kind", "scm.pull_request", "definition", definition()));
        var expected = live.path("expectedVersionId").asString();
        var why = (ObjectNode)
                JSON.valueToTree(DefinitionTestFixtures.definition().guidance());
        why.put("whyItMatters", "It helps readers find the relevant change.");
        for (var edit : List.of(Map.of("name", "Describe the purpose"), Map.of("guidance", why))) {
            var saved = structured(call(
                    writeToken,
                    "update_practice",
                    Map.of("slug", slug, "expectedVersionId", expected, "definition", edit)));
            assertThat(saved.path("proposedVersionId").asString()).isNotBlank().isNotEqualTo(expected);
            assertThat(structured(call(writeToken, "get_practice", Map.of("slug", slug))))
                    .isEqualTo(live);
        }
        why.put("whyItMatters", DefinitionTestFixtures.definition().guidance().whyItMatters());
        why.put("whatGoodLooksLike", "The first sentence names the reason.");
        var direct = structured(call(
                writeToken,
                "update_practice",
                Map.of("slug", slug, "expectedVersionId", expected, "definition", Map.of("guidance", why))));
        assertThat(direct.path("versionNumber").asInt()).isEqualTo(4);
        assertThat(direct.path("definition")
                        .path("guidance")
                        .path("whatGoodLooksLike")
                        .asString())
                .isEqualTo("The first sentence names the reason.");
    }

    @Test
    void shouldCreateChangeAndRemoveAPracticeAndRecordTheClientOnEachAuditRow() {
        Map<String, Object> created = new LinkedHashMap<>();
        created.put("slug", "mcp-written");
        created.put("kind", "scm.pull_request");
        created.put("definition", definition());
        JsonNode practice = createAndActivate(created);
        assertThat(practice.path("versionNumber").asInt()).isEqualTo(1);

        JsonNode changed = structured(call(
                writeToken,
                "update_practice",
                Map.of(
                        "slug", "mcp-written",
                        "expectedVersionId", practice.path("expectedVersionId").asString(),
                        "definition", Map.of("lineNotes", false))));
        assertThat(changed.path("versionNumber").asInt()).isEqualTo(2);
        assertThat(changed.path("proposedVersionId").isNull()).isTrue();
        assertThat(changed.path("definition").path("lineNotes").asBoolean()).isFalse();
        assertThat(changed.path("definition").path("criteria"))
                .isEqualTo(practice.path("definition").path("criteria"));

        JsonNode removed = structured(call(writeToken, "remove_practice", Map.of("slug", "mcp-written")));
        assertThat(removed.path("removed").asString()).isEqualTo("mcp-written");

        UUID grant = grantOf(writeToken);
        assertThat(jdbc.queryForList(
                        "SELECT action FROM config_audit_event WHERE workspace_id = ? AND entity_type = 'PRACTICE_DEFINITION'"
                                + " AND mcp_client_grant_id = ? ORDER BY id",
                        String.class,
                        workspace.getId(),
                        grant))
                .containsExactly("CREATED", "UPDATED", "DELETED");
    }

    @Test
    void shouldSaveAndRemoveADraftPracticeAndRecordTheClientOnEachAuditRow() {
        Map<String, Object> folder = new LinkedHashMap<>(files.write(new CatalogPracticeDocument(
                new ItemKind("scm.pull_request"), null, DefinitionTestFixtures.definition())));

        JsonNode draft =
                structured(call(writeToken, "save_practice_draft", Map.of("slug", "mcp-draft", "files", folder)));
        assertThat(draft.path("state").asString()).isEqualTo("DRAFT");
        assertThat(draft.path("current").asBoolean()).isTrue();
        List<String> listed = new ArrayList<>();
        for (JsonNode practice :
                structured(call(writeToken, "list_practices", Map.of())).path("practices"))
            listed.add(practice.path("slug").asString());
        assertThat(listed).doesNotContain("mcp-draft");
        // get_practice hides a draft, so its refusal names the tool that lists drafts, not a page to reload.
        JsonNode hidden = call(writeToken, "get_practice", Map.of("slug", "mcp-draft"));
        assertThat(hidden.path("isError").asBoolean()).isTrue();
        assertThat(text(hidden)).contains("list_practice_drafts").doesNotContain("Reload the page");

        JsonNode removed = structured(call(writeToken, "remove_practice_draft", Map.of("slug", "mcp-draft")));
        assertThat(removed.path("removed").asString()).isEqualTo("mcp-draft");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM practice WHERE workspace_id = ? AND slug = 'mcp-draft'",
                        Long.class,
                        workspace.getId()))
                .isZero();
        assertThat(jdbc.queryForList(
                        "SELECT action FROM config_audit_event WHERE workspace_id = ? AND entity_type = 'PRACTICE_DEFINITION'"
                                + " AND mcp_client_grant_id = ? ORDER BY id",
                        String.class,
                        workspace.getId(),
                        grantOf(writeToken)))
                .hasSize(2);
    }

    @Test
    void shouldListThisWorkspacesDraftsOnlyAndPutOneInUseWithFeedbackOff() {
        Map<String, String> folder = draftFolder();
        structured(call(writeToken, "save_practice_draft", Map.of("slug", "mcp-listed", "files", folder)));
        Workspace other = otherWorkspace();
        drafts.save(WorkspaceContext.fromWorkspace(other, Set.of(), null), "mcp-foreign", folder);

        JsonNode listed = structured(call(writeToken, "list_practice_drafts", Map.of()));
        assertThat(slugs(listed.path("drafts"))).containsExactly("mcp-listed");
        assertThat(listed.path("hasMore").asBoolean()).isFalse();
        JsonNode first = listed.path("drafts").get(0);
        assertThat(first.path("versionNumber").asInt()).isEqualTo(1);
        assertThat(first.path("versionId").asString()).isNotBlank();

        var refused = call(writeToken, "put_practice_in_use", Map.of("slug", "mcp-listed"));
        assertThat(text(refused)).contains("TRIAL_REQUIRED", "try_practice");
        assertThat(practiceState(workspace, "mcp-listed")).isEqualTo("DRAFT");
        var trial = finishTrial(first.path("versionId").asString());
        var own = versions.proposals(workspace.getId(), accountId).getFirst();
        assertThat(own.getTried()).isTrue();
        assertThat(own.getOwnTrialId()).isEqualTo(trial);
        var another = versions.proposals(workspace.getId(), accountId + 1).getFirst();
        assertThat(another.getTried()).isTrue();
        assertThat(another.getOwnTrialId()).isNull();
        JsonNode used = structured(call(writeToken, "put_practice_in_use", Map.of("slug", "mcp-listed")));
        assertThat(used.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(used.path("feedbackMode").asString()).isEqualTo("OFF");
        assertThat(practiceState(workspace, "mcp-listed")).isEqualTo("ACTIVE");
        assertThat(practiceState(other, "mcp-foreign")).isEqualTo("DRAFT");
        JsonNode practice = structured(call(writeToken, "get_practice", Map.of("slug", "mcp-listed")));
        assertThat(practice.path("feedbackMode").path("override").asString()).isEqualTo("OFF");
        assertThat(practice.path("feedbackMode").path("effective").asString()).isEqualTo("OFF");
        assertThat(slugs(structured(call(writeToken, "list_practice_drafts", Map.of()))
                        .path("drafts")))
                .isEmpty();
        assertThat(jdbc.queryForList(
                        "SELECT action FROM config_audit_event WHERE workspace_id = ? AND entity_type = 'PRACTICE_DEFINITION'"
                                + " AND mcp_client_grant_id = ? ORDER BY id",
                        String.class,
                        workspace.getId(),
                        grantOf(writeToken)))
                .hasSize(2)
                .last()
                .isEqualTo("UPDATED");
    }

    @Test
    void shouldListAProposalWithYourTrialAndKeepItAfterThePracticeStops() {
        var live = createAndActivate(
                Map.of("slug", "mcp-proposed", "kind", "scm.pull_request", "definition", definition()));
        String proposed = structured(call(
                        writeToken,
                        "update_practice",
                        Map.of(
                                "slug", "mcp-proposed",
                                "expectedVersionId",
                                        live.path("expectedVersionId").asString(),
                                "definition", Map.of("criteria", "Name the risk."))))
                .path("proposedVersionId")
                .asString();
        UUID trial = finishTrial(proposed);

        JsonNode row = proposal(proposed);
        assertThat(row.propertyNames())
                .containsExactlyInAnyOrder(
                        "slug", "state", "versionNumber", "versionId", "expectedVersionId", "tried", "ownTrialId");
        assertThat(row.path("slug").asString()).isEqualTo("mcp-proposed");
        assertThat(row.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(row.path("expectedVersionId").asString())
                .isEqualTo(live.path("expectedVersionId").asString());
        assertThat(row.path("tried").asBoolean()).isTrue();
        assertThat(row.path("ownTrialId").asString()).isEqualTo(trial.toString());

        Map<String, Object> reviewedBy = JSON.convertValue(
                live.path("definition").path("reviewedBy"), new TypeReference<Map<String, Object>>() {});
        reviewedBy.put("by", "NOBODY");
        reviewedBy.put("humanReason", null);
        JsonNode stopped = structured(call(
                writeToken,
                "update_practice",
                Map.of(
                        "slug", "mcp-proposed",
                        "expectedVersionId", live.path("expectedVersionId").asString(),
                        "definition", Map.of("reviewedBy", reviewedBy))));
        assertThat(stopped.path("proposedVersionId").isNull()).isTrue();

        JsonNode after = proposal(proposed);
        assertThat(after.path("expectedVersionId").asString())
                .isEqualTo(stopped.path("expectedVersionId").asString())
                .isNotEqualTo(live.path("expectedVersionId").asString());
        assertThat(after.path("versionNumber").asInt())
                .isLessThan(stopped.path("versionNumber").asInt());
    }

    @Test
    void shouldSayOnlyThatAnotherAdminTriedAProposal() {
        var live = createAndActivate(
                Map.of("slug", "mcp-their-trial", "kind", "scm.pull_request", "definition", definition()));
        String proposed = structured(call(
                        writeToken,
                        "update_practice",
                        Map.of(
                                "slug", "mcp-their-trial",
                                "expectedVersionId",
                                        live.path("expectedVersionId").asString(),
                                "definition", Map.of("criteria", "Name the owner."))))
                .path("proposedVersionId")
                .asString();
        long otherAdmin = McpAuthorizationFlow.accountId(
                flow.signIn("mcp-other-admin-" + UUID.randomUUID().toString().substring(0, 8)));
        insertTrial(proposed, false, otherAdmin);

        JsonNode row = proposal(proposed);

        assertThat(row.path("tried").asBoolean()).isTrue();
        assertThat(row.path("ownTrialId").isNull()).isTrue();
    }

    @Test
    void shouldListNoProposalOfAnotherWorkspace() {
        structured(call(writeToken, "save_practice_draft", Map.of("slug", "mcp-own-draft", "files", draftFolder())));
        Workspace other = otherWorkspace();
        drafts.save(WorkspaceContext.fromWorkspace(other, Set.of(), null), "mcp-foreign", draftFolder());

        JsonNode listed = structured(call(writeToken, "list_practice_proposals", Map.of()));

        assertThat(slugs(listed.path("proposals"))).containsExactly("mcp-own-draft");
        assertThat(listed.path("proposals").path(0).path("state").asString()).isEqualTo("DRAFT");
        assertThat(listed.path("hasMore").asBoolean()).isFalse();
    }

    /** The row of list_practice_proposals for one version, which must be listed. */
    private JsonNode proposal(String versionId) {
        JsonNode listed = structured(call(writeToken, "list_practice_proposals", Map.of()));
        return listed.path("proposals")
                .valueStream()
                .filter(row -> row.path("versionId").asString().equals(versionId))
                .findFirst()
                .orElseThrow(() -> new AssertionError("not listed: " + versionId + " in " + listed));
    }

    @Test
    void shouldRefuseToPutAnotherWorkspacesDraftInUseAndLeaveItADraft() {
        Workspace other = otherWorkspace();
        drafts.save(WorkspaceContext.fromWorkspace(other, Set.of(), null), "mcp-foreign", draftFolder());

        JsonNode refused = call(writeToken, "put_practice_in_use", Map.of("slug", "mcp-foreign"));

        assertThat(refused.path("isError").asBoolean()).isTrue();
        assertThat(text(refused)).doesNotContain("The tool failed");
        assertThat(practiceState(other, "mcp-foreign")).isEqualTo("DRAFT");
    }

    /** The reverse that ADR 0110 and the tool's description state: feedback mode Off, then reviewed by nobody. */
    @Test
    void shouldTakeAPracticeOutOfUseWithItsStatedReverse() {
        structured(call(writeToken, "save_practice_draft", Map.of("slug", "mcp-reversed", "files", draftFolder())));
        drafts.activate(context(), "mcp-reversed", null);

        JsonNode off = structured(
                call(writeToken, "set_practice_feedback_mode", Map.of("slug", "mcp-reversed", "feedbackMode", "OFF")));
        assertThat(off.path("feedbackMode").path("override").asString()).isEqualTo("OFF");

        Map<String, Object> reviewedBy = JSON.convertValue(
                off.path("definition").path("reviewedBy"), new TypeReference<Map<String, Object>>() {});
        reviewedBy.put("by", "NOBODY");
        reviewedBy.put("humanReason", null);
        JsonNode retired = structured(call(
                writeToken,
                "update_practice",
                Map.of(
                        "slug", "mcp-reversed",
                        "expectedVersionId", off.path("expectedVersionId").asString(),
                        "definition", Map.of("reviewedBy", reviewedBy))));

        assertThat(retired.path("definition").path("reviewedBy").path("by").asString())
                .isEqualTo("NOBODY");
        JsonNode practice = structured(call(writeToken, "get_practice", Map.of("slug", "mcp-reversed")));
        assertThat(practice.path("definition").path("reviewedBy").path("by").asString())
                .isEqualTo("NOBODY");
        assertThat(practice.path("feedbackMode").path("effective").asString()).isEqualTo("OFF");
    }

    @Test
    void shouldRefuseToPutAPracticeInUseThatIsNotADraftWithTheHandlersReason() {
        Map<String, Object> created = new LinkedHashMap<>();
        created.put("slug", "mcp-in-use");
        created.put("kind", "scm.pull_request");
        created.put("definition", definition());
        createAndActivate(created);

        JsonNode inUse = call(writeToken, "put_practice_in_use", Map.of("slug", "mcp-in-use"));
        assertThat(inUse.path("isError").asBoolean()).isTrue();
        assertThat(text(inUse)).contains("This practice is in use, not a draft.");
        JsonNode unknown = call(writeToken, "put_practice_in_use", Map.of("slug", "mcp-no-such-draft"));
        assertThat(unknown.path("isError").asBoolean()).isTrue();
        assertThat(text(unknown)).doesNotContain("The tool failed");
    }

    @Test
    void shouldAskForTheWriteScopeBeforeADraftIsPutInUseWhenTheGrantOnlyReads() {
        structured(call(writeToken, "save_practice_draft", Map.of("slug", "mcp-read-only", "files", draftFolder())));
        String readToken = flow.connect(cookie, workspace.getWorkspaceSlug()).accessToken();

        String challenge = flow.callTool(
                        readToken,
                        workspace.getWorkspaceSlug(),
                        request("put_practice_in_use", Map.of("slug", "mcp-read-only")))
                .expectStatus()
                .isForbidden()
                .returnResult(Void.class)
                .getResponseHeaders()
                .getFirst(HttpHeaders.WWW_AUTHENTICATE);

        assertThat(challenge).contains("error=\"insufficient_scope\"").contains("scope=\"practices:write\"");
        assertThat(practiceState(workspace, "mcp-read-only")).isEqualTo("DRAFT");
        assertThat(slugs(structured(call(readToken, "list_practice_drafts", Map.of()))
                        .path("drafts")))
                .containsExactly("mcp-read-only");
    }

    /** Trial output needs practices:write, although reading a trial changes nothing (ADR 0110, update of 2026-11-16). */
    @Test
    void shouldAskForTheWriteScopeBeforeATrialIsRead() {
        String readToken = flow.connect(cookie, workspace.getWorkspaceSlug()).accessToken();

        flow.callTool(
                        readToken,
                        workspace.getWorkspaceSlug(),
                        request(
                                "get_practice_trial",
                                Map.of("trialId", UUID.randomUUID().toString())))
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    void shouldRefuseWhatThePracticeEditorRefusesWithItsReason() {
        Map<String, Object> definition = new HashMap<>(definition());
        definition.remove("criteria");
        JsonNode refused = call(
                writeToken,
                "create_practice",
                Map.of("slug", "mcp-invalid", "kind", "scm.pull_request", "definition", definition));
        assertThat(refused.path("isError").asBoolean()).isTrue();
        assertThat(text(refused)).doesNotContain("The tool failed");
        assertThat(text(refused)).contains("criteria");

        Map<String, Object> created = new LinkedHashMap<>();
        created.put("slug", "mcp-stale");
        created.put("kind", "scm.pull_request");
        created.put("definition", definition());
        JsonNode practice = createAndActivate(created);
        structured(call(
                writeToken,
                "update_practice",
                Map.of(
                        "slug", "mcp-stale",
                        "expectedVersionId", practice.path("expectedVersionId").asString(),
                        "definition", Map.of("lineNotes", false))));
        JsonNode stale = call(
                writeToken,
                "update_practice",
                Map.of(
                        "slug", "mcp-stale",
                        "expectedVersionId", practice.path("expectedVersionId").asString(),
                        "definition", Map.of("criteria", "Second change from an old read.")));
        assertThat(stale.path("isError").asBoolean()).isTrue();
        assertThat(text(stale)).contains("The practice version changed");

        JsonNode unknown = call(writeToken, "get_practice", Map.of("slug", "mcp-no-such-practice"));
        assertThat(unknown.path("isError").asBoolean()).isTrue();
        assertThat(text(unknown)).doesNotContain("The tool failed");
    }

    @Test
    void shouldSetAndInheritAPracticesFeedbackModeAndMoveItBetweenGroups() {
        Map<String, Object> created = new LinkedHashMap<>();
        created.put("slug", "mcp-moded");
        created.put("kind", "scm.pull_request");
        created.put("definition", definition());
        createAndActivate(created);
        groups.createGroup(context(), "mcp-group", new GroupAttributes("MCP group", null, null, null, null), true);

        JsonNode off = structured(
                call(writeToken, "set_practice_feedback_mode", Map.of("slug", "mcp-moded", "feedbackMode", "OFF")));
        assertThat(off.path("feedbackMode").path("override").asString()).isEqualTo("OFF");
        assertThat(off.path("feedbackMode").path("workCopyEnabled").asBoolean()).isTrue();
        JsonNode copyOff = structured(call(
                writeToken,
                "set_practice_feedback_mode",
                Map.of("slug", "mcp-moded", "feedbackMode", "OFF", "workCopyEnabled", false)));
        assertThat(copyOff.path("feedbackMode").path("workCopyEnabled").asBoolean())
                .isFalse();
        Map<String, Object> inherit = new HashMap<>();
        inherit.put("slug", "mcp-moded");
        inherit.put("feedbackMode", null);
        JsonNode inherited = structured(call(writeToken, "set_practice_feedback_mode", inherit));
        assertThat(inherited.path("feedbackMode").path("override").isNull()).isTrue();

        JsonNode grouped = structured(
                call(writeToken, "move_practice_to_group", Map.of("slug", "mcp-moded", "groupSlug", "mcp-group")));
        assertThat(grouped.path("groupSlug").asString()).isEqualTo("mcp-group");
        Map<String, Object> ungroup = new HashMap<>();
        ungroup.put("slug", "mcp-moded");
        ungroup.put("groupSlug", null);
        JsonNode ungrouped = structured(call(writeToken, "move_practice_to_group", ungroup));
        assertThat(ungrouped.path("groupSlug").isNull()).isTrue();
    }

    @Test
    void shouldAdoptACatalogPracticeAsPreviewedAndResetItAfterAChange() {
        String slug =
                catalog.effectiveCatalog().installablePractices().getFirst().slug();
        JsonNode preview = structured(call(writeToken, "preview_catalog_practice", Map.of("slug", slug)));

        JsonNode adopted = structured(call(
                writeToken,
                "adopt_catalog_practice",
                Map.of("slug", slug, "previewEtag", preview.path("previewEtag").asString())));
        assertThat(adopted.path("slug").asString()).isEqualTo(slug);
        // An adopted practice sets no mode of its own: it follows its group or the workspace.
        assertThat(adopted.path("feedbackMode").path("override").isNull()).isTrue();
        assertThat(preview.path("inheritedFeedbackMode").asString())
                .isEqualTo(adopted.path("feedbackMode").path("effective").asString());
        assertThat(preview.path("inheritedWorkCopyEnabled").asBoolean())
                .isEqualTo(adopted.path("feedbackMode").path("workCopyInEffect").asBoolean());
        JsonNode again = call(
                writeToken,
                "adopt_catalog_practice",
                Map.of("slug", slug, "previewEtag", preview.path("previewEtag").asString()));
        assertThat(again.path("isError").asBoolean()).isTrue();

        JsonNode customized = structured(call(
                writeToken,
                "update_practice",
                Map.of(
                        "slug", slug,
                        "expectedVersionId", adopted.path("expectedVersionId").asString(),
                        "definition",
                                Map.of(
                                        "lineNotes",
                                        !adopted.path("definition")
                                                .path("lineNotes")
                                                .asBoolean()))));
        assertThat(customized.path("localEdits").size()).isPositive();
        JsonNode resetPreview = structured(call(writeToken, "preview_practice_reset", Map.of("slug", slug)));
        JsonNode reset = structured(call(
                writeToken,
                "reset_practice",
                Map.of("slug", slug, "resetEtag", resetPreview.path("resetEtag").asString())));
        assertThat(reset.path("localEdits").size()).isZero();
        assertThat(reset.path("definition").path("criteria").asString())
                .isEqualTo(adopted.path("definition").path("criteria").asString());
    }

    /** A reset also restores the catalog group, so a move after the preview must make the preview stale. */
    @Test
    void shouldRefuseAResetWithAStalePreviewWhenThePracticeMovedSince() {
        String slug =
                catalog.effectiveCatalog().installablePractices().getFirst().slug();
        JsonNode preview = structured(call(writeToken, "preview_catalog_practice", Map.of("slug", slug)));
        structured(call(
                writeToken,
                "adopt_catalog_practice",
                Map.of("slug", slug, "previewEtag", preview.path("previewEtag").asString())));
        groups.createGroup(context(), "mcp-elsewhere", new GroupAttributes("Elsewhere", null, null, null, null), true);
        JsonNode resetPreview = structured(call(writeToken, "preview_practice_reset", Map.of("slug", slug)));

        structured(call(writeToken, "move_practice_to_group", Map.of("slug", slug, "groupSlug", "mcp-elsewhere")));
        JsonNode stale = call(
                writeToken,
                "reset_practice",
                Map.of("slug", slug, "resetEtag", resetPreview.path("resetEtag").asString()));

        assertThat(stale.path("isError").asBoolean()).isTrue();
        assertThat(structured(call(writeToken, "get_practice", Map.of("slug", slug)))
                        .path("groupSlug")
                        .asString())
                .isEqualTo("mcp-elsewhere");
        JsonNode fresh = structured(call(writeToken, "preview_practice_reset", Map.of("slug", slug)));
        JsonNode reset = structured(call(
                writeToken,
                "reset_practice",
                Map.of("slug", slug, "resetEtag", fresh.path("resetEtag").asString())));
        assertThat(reset.path("groupSlug").asString()).isNotEqualTo("mcp-elsewhere");
    }

    @Test
    void shouldAdoptACatalogGroupAsPreviewedAndRemoveWhatItAdded() {
        String group = catalog.effectiveCatalog().installableGroups().getFirst().slug();
        JsonNode preview = structured(call(writeToken, "preview_catalog_group", Map.of("slug", group)));
        assertThat(preview.path("slug").asString()).isEqualTo(group);

        JsonNode adopted = structured(call(
                writeToken,
                "adopt_catalog_group",
                Map.of("slug", group, "previewEtag", preview.path("previewEtag").asString())));
        assertThat(adopted.path("added").size()).isPositive();
        for (JsonNode practice : adopted.path("added")) {
            assertThat(practice.path("groupSlug").asString()).isEqualTo(group);
        }
        JsonNode again = call(
                writeToken,
                "adopt_catalog_group",
                Map.of("slug", group, "previewEtag", preview.path("previewEtag").asString()));
        assertThat(again.path("isError").asBoolean()).isTrue();
        // A group adoption writes one definition row for each practice that it adds or moves, as over HTTP.
        long changed =
                (long) adopted.path("added").size() + adopted.path("moved").size();
        List<String> expected = new ArrayList<>();
        adopted.path("added")
                .forEach(practice ->
                        expected.add("CREATED " + practice.path("slug").asString()));
        adopted.path("moved")
                .forEach(practice ->
                        expected.add("UPDATED " + practice.path("slug").asString()));
        assertThat(jdbc.queryForList(
                        "SELECT e.action || ' ' || p.slug FROM config_audit_event e"
                                + " JOIN practice p ON p.id::text = e.entity_id AND p.workspace_id = e.workspace_id"
                                + " WHERE e.workspace_id = ? AND e.entity_type = 'PRACTICE_DEFINITION'"
                                + " AND e.mcp_client_grant_id = ?",
                        String.class,
                        workspace.getId(),
                        grantOf(writeToken)))
                .containsExactlyInAnyOrderElementsOf(expected);
        AuditedRequestCheck.acceptBulk(AdoptCatalogGroupTool.class, "call", changed);

        for (JsonNode practice : adopted.path("added")) {
            structured(call(
                    writeToken,
                    "remove_practice",
                    Map.of("slug", practice.path("slug").asString())));
        }
        JsonNode listed = structured(call(writeToken, "list_practices", Map.of()));
        for (JsonNode practice : adopted.path("added")) {
            assertThat(listed.path("practices")
                            .valueStream()
                            .map(row -> row.path("slug").asString()))
                    .doesNotContain(practice.path("slug").asString());
        }
    }

    @Test
    void shouldCountARefusedTokenAsInvalid() {
        double before = counter("mcp.auth.refusals", "reason", "invalid_token");

        flow.callTool("not-a-token", workspace.getWorkspaceSlug(), request("list_practices", Map.of()))
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);

        assertThat(counter("mcp.auth.refusals", "reason", "invalid_token")).isEqualTo(before + 1);
    }

    @Test
    void shouldPauseAndResumeFeedbackAndChangeTheScopeAndDefaultModeWithTheCurrentEtag() {
        JsonNode settings = structured(call(writeToken, "get_review_settings", Map.of()));

        JsonNode paused = structured(call(
                writeToken,
                "set_feedback_delivery",
                Map.of("etag", settings.path("etag").asString(), "deliveryStatus", "PAUSED")));
        assertThat(paused.path("deliveryStatus").asString()).isEqualTo("PAUSED");
        JsonNode stale = call(
                writeToken,
                "set_feedback_delivery",
                Map.of("etag", settings.path("etag").asString(), "deliveryStatus", "ACTIVE"));
        assertThat(stale.path("isError").asBoolean()).isTrue();
        assertThat(setting("practice_delivery_status")).isEqualTo("PAUSED");
        JsonNode resumed = structured(call(
                writeToken,
                "set_feedback_delivery",
                Map.of("etag", paused.path("etag").asString(), "deliveryStatus", "ACTIVE")));
        assertThat(resumed.path("deliveryStatus").asString()).isEqualTo("ACTIVE");

        JsonNode scoped = structured(call(
                writeToken,
                "set_review_scope",
                Map.of(
                        "etag", resumed.path("etag").asString(),
                        "reviewScope",
                                Map.of(
                                        "repositories",
                                        "ALL",
                                        "people",
                                        "SELECTED",
                                        "selectedRepositories",
                                        List.of(),
                                        "accountIds",
                                        List.of(String.valueOf(accountId))))));
        assertThat(scoped.path("reviewScope").path("people").asString()).isEqualTo("SELECTED");
        assertThat(scoped.path("reviewScope").path("accountIds").get(0).asString())
                .isEqualTo(String.valueOf(accountId));
        JsonNode restored = structured(call(
                writeToken,
                "set_review_scope",
                Map.of("etag", scoped.path("etag").asString(), "reviewScope", resumed.path("reviewScope"))));
        assertThat(restored.path("reviewScope")).isEqualTo(resumed.path("reviewScope"));

        // Approve first ended at the cutover: the tool no longer takes it.
        JsonNode refused = call(
                writeToken,
                "set_default_feedback_mode",
                Map.of("etag", restored.path("etag").asString(), "defaultFeedbackMode", "APPROVE_FIRST"));
        assertThat(refused.path("isError").asBoolean()).isTrue();
        JsonNode onRequest = structured(call(
                writeToken,
                "set_default_feedback_mode",
                Map.of("etag", restored.path("etag").asString(), "defaultFeedbackMode", "ON_REQUEST")));
        assertThat(onRequest.path("defaultFeedbackMode").asString()).isEqualTo("ON_REQUEST");
        assertThat(onRequest.path("defaultFeedbackModeOverride").asString()).isEqualTo("ON_REQUEST");
        assertThat(onRequest.path("workCopyEnabled").isBoolean()).isTrue();
        // The undo names the earlier override, so a workspace that inherited inherits again.
        assertThat(settings.path("defaultFeedbackModeOverride").isNull()).isTrue();
        Map<String, Object> undo = new HashMap<>();
        undo.put("etag", onRequest.path("etag").asString());
        undo.put("defaultFeedbackMode", null);
        JsonNode undone = structured(call(writeToken, "set_default_feedback_mode", undo));
        assertThat(undone.path("defaultFeedbackModeOverride").isNull()).isTrue();
        assertThat(undone.path("defaultFeedbackMode").asString())
                .isEqualTo(settings.path("defaultFeedbackMode").asString());
        assertThat(undone.path("workCopyEnabled").asBoolean()).isFalse();

        // A mode alone leaves the work copy off. The switch turns it on, and a null mode turns it off again.
        JsonNode copyOff = structured(call(
                writeToken,
                "set_default_feedback_mode",
                Map.of("etag", undone.path("etag").asString(), "defaultFeedbackMode", "AUTOMATIC")));
        assertThat(copyOff.path("workCopyEnabled").asBoolean()).isFalse();
        JsonNode copyOn = structured(call(
                writeToken,
                "set_default_feedback_mode",
                Map.of(
                        "etag",
                        copyOff.path("etag").asString(),
                        "defaultFeedbackMode",
                        "AUTOMATIC",
                        "workCopyEnabled",
                        true)));
        assertThat(copyOn.path("workCopyEnabled").asBoolean()).isTrue();
        Map<String, Object> noDefault = new HashMap<>();
        noDefault.put("etag", copyOn.path("etag").asString());
        noDefault.put("defaultFeedbackMode", null);
        noDefault.put("workCopyEnabled", true);
        JsonNode cleared = structured(call(writeToken, "set_default_feedback_mode", noDefault));
        assertThat(cleared.path("defaultFeedbackModeOverride").isNull()).isTrue();
        assertThat(cleared.path("workCopyEnabled").asBoolean()).isFalse();

        assertThat(jdbc.queryForList(
                        "SELECT e.action || ' ' || array_to_string(e.changed_keys, ',') FROM config_audit_event e"
                                + " WHERE e.workspace_id = ? AND e.entity_type = 'PRACTICE_REVIEW_SETTINGS'"
                                + " AND e.mcp_client_grant_id = ? ORDER BY e.id",
                        String.class,
                        workspace.getId(),
                        grantOf(writeToken)))
                .containsExactly(
                        "UPDATED deliveryStatus,revision",
                        "UPDATED deliveryStatus,revision",
                        "UPDATED reviewScope.accountIds,reviewScope.personMode,revision",
                        "UPDATED reviewScope.accountIds,reviewScope.personMode,revision",
                        "UPDATED defaultFeedbackMode,revision",
                        "UPDATED defaultFeedbackMode,revision",
                        "UPDATED defaultFeedbackMode,revision",
                        "UPDATED revision,workCopyEnabled",
                        "UPDATED defaultFeedbackMode,revision,workCopyEnabled");
    }

    private Map<String, String> draftFolder() {
        return new LinkedHashMap<>(files.write(new CatalogPracticeDocument(
                new ItemKind("scm.pull_request"), null, DefinitionTestFixtures.definition())));
    }

    private static List<String> slugs(JsonNode practices) {
        List<String> slugs = new ArrayList<>();
        for (JsonNode practice : practices) slugs.add(practice.path("slug").asString());
        return slugs;
    }

    private String practiceState(Workspace of, String slug) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT state FROM practice WHERE workspace_id = ? AND slug = ?", String.class, of.getId(), slug));
    }

    private Workspace otherWorkspace() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Workspace other = new Workspace();
        other.setWorkspaceSlug("mcp-other-" + suffix);
        other.setDisplayName("Another workspace");
        other.setAccountLogin("mcp-other-org-" + suffix);
        other.setAccountType(AccountType.ORG);
        other.setRepositorySelection(RepositorySelection.ALL);
        return workspaceRepository.save(other);
    }

    private JsonNode call(String token, String tool, Map<String, Object> arguments) {
        String body = flow.callTool(token, workspace.getWorkspaceSlug(), request(tool, arguments))
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        return JSON.readTree(Objects.requireNonNull(body)).path("result");
    }

    private static JsonNode structured(JsonNode result) {
        assertThat(result.path("isError").asBoolean())
                .as("tool error: %s", text(result))
                .isFalse();
        return result.path("structuredContent");
    }

    private static String text(JsonNode result) {
        return result.path("content").path(0).path("text").asString("");
    }

    private static String request(String tool, Map<String, Object> arguments) {
        return JSON.writeValueAsString(Map.of(
                "jsonrpc",
                "2.0",
                "id",
                1,
                "method",
                "tools/call",
                "params",
                Map.of("name", tool, "arguments", arguments)));
    }

    private UUID grantOf(String accessToken) {
        String session = McpAuthorizationFlow.payload(accessToken).path("sid").asString();
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM mcp_client_grant WHERE client_session_id = ?", UUID.class, UUID.fromString(session)));
    }

    private String setting(String column) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT " + column + " FROM workspace WHERE id = ?", String.class, workspace.getId()));
    }

    /** The count of one tag value of a meter; for tool calls, only the calls that succeeded. */
    private double counter(String name, String tag, String value) {
        return meterRegistry.find(name).tag(tag, value).counters().stream()
                .filter(counter -> !"mcp.tool.calls".equals(name)
                        || "ok".equals(counter.getId().getTag("outcome")))
                .mapToDouble(Counter::count)
                .sum();
    }

    /** The fixture definition in the shape that a client sends. */
    private static Map<String, Object> definition() {
        return JSON.convertValue(DefinitionTestFixtures.definition(), new TypeReference<Map<String, Object>>() {});
    }

    private WorkspaceContext context() {
        return WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
    }
}
