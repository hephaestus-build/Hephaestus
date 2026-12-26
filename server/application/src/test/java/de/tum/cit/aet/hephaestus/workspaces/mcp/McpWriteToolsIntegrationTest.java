package de.tum.cit.aet.hephaestus.workspaces.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.McpClientGrants;
import de.tum.cit.aet.hephaestus.calibration.review.PracticeTrialService;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.mentor.settings.FeedbackSettingsFixtures;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogService;
import de.tum.cit.aet.hephaestus.practices.catalog.mcp.AdoptCatalogGroupTool;
import de.tum.cit.aet.hephaestus.practices.practice.GroupAttributes;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeDraftService;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroupService;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeFiles;
import de.tum.cit.aet.hephaestus.reviews.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.spi.StateBasis;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.aopalliance.intercept.MethodInterceptor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.Advised;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
    private JdbcTemplate jdbc;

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
        workspace = WorkspaceTestFixtures.saveWithSettings(workspaceRepository, jdbc, workspace);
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
        assertThat(FeedbackSettingsFixtures.deliveryStatus(workspace.getId())).isNotEqualTo("PAUSED");
        assertThat(call(readToken, "get_review_settings", Map.of())
                        .path("isError")
                        .asBoolean())
                .isFalse();
        assertThat(counter("mcp.auth.refusals", "reason", "insufficient_scope")).isEqualTo(refusedBefore + 1);
        assertThat(counter("mcp.tool.calls", "tool", "get_review_settings")).isEqualTo(readsBefore + 1);
    }

    /** The exact column values that the release before the plan scopes wrote. */
    @ParameterizedTest
    @CsvSource({
        "practices:read, false",
        "practices:write, true",
        "practices:read practices:write, true",
        "practices:write practices:read, true",
    })
    void shouldLetAnEarlierApprovalDoExactlyWhatItAllowed(String stored, boolean changes) {
        UUID grant = grantOf(writeToken);
        storeScopes(grant, stored);

        assertThat(toolNames(writeToken))
                .as("a client that only reads still finds the tools that it can ask for")
                .contains("get_review_settings", "set_feedback_delivery", GET);
        structured(call(writeToken, "get_review_settings", Map.of()));
        String change = request("set_feedback_delivery", Map.of("etag", "\"stale\"", "deliveryStatus", "PAUSED"));
        flow.callTool(writeToken, workspace.getWorkspaceSlug(), change)
                .expectStatus()
                .isEqualTo(changes ? HttpStatus.OK : HttpStatus.FORBIDDEN)
                .expectBody(Void.class);
        assertThat(grants.activeGrants(workspace.getId()))
                .filteredOn(row -> row.id().equals(grant))
                .singleElement()
                .satisfies(row -> assertThat(String.join(" ", row.scopes())).isEqualTo(stored));
    }

    /** The other way round is in McpToolScopesTest, because no plan tool exists yet. */
    @Test
    void shouldReachNoPracticeToolWhenTheGrantIsOnlyForPlans() {
        List<String> every = toolNames(writeToken);
        assertThat(every).hasSizeGreaterThan(30);
        storeScopes(grantOf(writeToken), "plans:read plans:draft");

        assertThat(toolNames(writeToken)).isEmpty();
        for (String tool : every) {
            assertThat(flow.callTool(writeToken, workspace.getWorkspaceSlug(), request(tool, Map.of()))
                            .expectStatus()
                            .isForbidden()
                            .returnResult(Void.class)
                            .getResponseHeaders()
                            .getFirst(HttpHeaders.WWW_AUTHENTICATE))
                    .as(tool)
                    .contains("error=\"insufficient_scope\"")
                    .containsPattern("scope=\"practices:(read|write)\"");
        }
    }

    private void storeScopes(UUID grant, String scopes) {
        assertThat(jdbc.update(
                        "UPDATE mcp_client_grant SET scopes = ? WHERE workspace_id = ? AND id = ?",
                        scopes,
                        workspace.getId(),
                        grant))
                .isOne();
    }

    private List<String> toolNames(String token) {
        String body = flow.callTool(token, workspace.getWorkspaceSlug(), """
                        {"jsonrpc": "2.0", "id": 1, "method": "tools/list", "params": {}}
                        """)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        return JSON.readTree(Objects.requireNonNull(body))
                .at("/result/tools")
                .valueStream()
                .map(tool -> tool.path("name").asString())
                .toList();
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
        assertThat(FeedbackSettingsFixtures.deliveryStatus(workspace.getId())).isNotEqualTo("PAUSED");
    }

    private JsonNode createAndActivate(Map<String, Object> input) {
        var draft = structured(call(writeToken, "create_practice", input));
        assertThat(draft.path("state").asString()).isEqualTo("DRAFT");
        String slug = draft.path("slug").asString();
        assertThat(practiceState(workspace, slug)).isEqualTo("DRAFT");
        putInUseInTheApp(slug, draft.path("versionId").asString());
        return structured(call(writeToken, "get_practice", Map.of("slug", slug)));
    }

    private UUID finishTrial(String versionId) {
        return insertTrial(versionId, false, accountId);
    }

    private UUID insertTrial(String versionId, boolean running) {
        return insertTrial(versionId, running, accountId);
    }

    private UUID insertTrial(String versionId, boolean running, long requester) {
        var item = jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id) VALUES (?,'scm.pull_request',43) RETURNING id",
                Long.class,
                workspace.getId());
        var id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,requested_by_id,status,ordered_at,
                    completed_at,version_kind,audience)
                VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'TRIAL','v1','TRIAL',?,?,now(),CASE WHEN ? THEN NULL ELSE now() END,'ITEM_REVISION','OPERATIONAL')
                """,
                id,
                workspace.getId(),
                item,
                item,
                workspace.getId(),
                requester,
                running ? "RUNNING" : "COMPLETE",
                running);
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
        assertThat(result.at("/summary").asString()).isEqualTo("Summary");
        assertThat(result.at("/explanation").asString()).isEqualTo("Explanation");
        assertThat(result.at("/problems/0/claim").asString()).isEqualTo(CLAIM);
        assertThat(result.at("/problems/0/explanation").asString()).isEqualTo("Explanation");
        assertThat(result.at("/citations/0/path").asString()).isEqualTo(PATH);
        assertThat(result.at("/citations/0/untrustedWorkText").asString()).isEqualTo(QUOTE);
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
                        ? Map.of(
                                "practiceSlug",
                                "explain",
                                "itemId",
                                "7",
                                "requestKey",
                                UUID.randomUUID().toString(),
                                "waitSeconds",
                                10)
                        : Map.of("trialId", trial.toString()));
    }

    /** Substitute a local trial for the provider call. Both tools still read its report. */
    private WebTestClient.ResponseSpec trialCall(String tool, Runnable change) {
        var draft =
                structured(call(writeToken, "save_practice_draft", Map.of("slug", "explain", "files", draftFolder())));
        boolean running = TRY.equals(tool);
        UUID trial = insertTrial(draft.path("versionId").asString(), running);
        if (!running) storeFinding(trial);
        MethodInterceptor duringRead = invocation -> {
            if (invocation.getMethod().getName().equals("start")
                    && Objects.equals(invocation.getArguments()[0], workspace.getId())) {
                return trial;
            }
            var result = invocation.proceed();
            if (result instanceof TrialDTO read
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
        jdbc.update(
                """
                INSERT INTO review_item(workspace_id,review_id,practice_id,item_id,item_kind,item_path,item_version,state,detail)
                VALUES (?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),(SELECT path FROM item WHERE id=? AND workspace_id=?),'v1','TRIED',jsonb_build_object('developerId',CAST(? AS bigint)))
                """,
                workspace.getId(),
                trial,
                row.practice(),
                row.item(),
                row.item(),
                workspace.getId(),
                row.item(),
                workspace.getId(),
                accountId);
        jdbc.update(
                "UPDATE review SET status = 'COMPLETE', completed_at = now(), report = CAST(? AS jsonb) WHERE workspace_id = ? AND id = ?",
                JSON.writeValueAsString(TrialReport.empty().with(finding)),
                workspace.getId(),
                trial);
    }

    @Test
    void shouldCountATrialOfAnEarlierVersionWithTheSameQuestionOnly() {
        var folder = draftFolder();
        var input = Map.<String, Object>of("slug", "mcp-edited", "files", folder);
        var first = structured(call(writeToken, "save_practice_draft", input));
        var trial = finishTrial(first.path("versionId").asString());
        var next = structured(call(writeToken, "save_practice_draft", input));
        assertThat(next.path("versionId")).isNotEqualTo(first.path("versionId"));
        var same = proposal(next.path("versionId").asString());
        assertThat(same.path("trialState").asString()).isEqualTo("ANSWERED");
        assertThat(same.path("ownTrialId").asString()).isEqualTo(trial.toString());

        var changed = files.write(new CatalogPracticeDocument(
                new ItemKind("scm.pull_request"),
                null,
                DefinitionTestFixtures.withCriteria(DefinitionTestFixtures.definition(), "Name the rollback.")));
        structured(call(writeToken, "save_practice_draft", Map.of("slug", "mcp-edited", "files", changed)));
        var used = structured(call(writeToken, "put_practice_in_use", Map.of("slug", "mcp-edited")));
        assertThat(used.path("trialState").asString()).isEqualTo("NOT_TRIED");
        assertThat(used.path("warning").asString()).startsWith("Nobody tried this practice as it is now.");
    }

    @Test
    void shouldPutAPracticeInUseWithAWarningWhenItsTrialGaveNoAnswer() {
        var draft = structured(
                call(writeToken, "save_practice_draft", Map.of("slug", "mcp-refused", "files", draftFolder())));
        var trial = insertTrial(draft.path("versionId").asString(), true);
        jdbc.update(
                "UPDATE review SET status='PARTIAL',stop_reason='RESULT_WITHHELD',completed_at=now() WHERE workspace_id=? AND id=?",
                workspace.getId(),
                trial);

        var used = structured(call(writeToken, "put_practice_in_use", Map.of("slug", "mcp-refused")));

        assertThat(used.path("trialState").asString()).isEqualTo("NO_ANSWER");
        assertThat(used.path("warning").asString()).contains("no trial gave an answer");
        assertThat(practiceState(workspace, "mcp-refused")).isEqualTo("ACTIVE");
    }

    /** Both doors to "Put in use" take the same step, refuse the same draft and say the same about its trial. */
    private enum Door {
        APP,
        MCP
    }

    @ParameterizedTest
    @CsvSource({"APP,false", "APP,true", "MCP,false", "MCP,true"})
    void shouldPutADraftInUseThroughEitherDoorAndSayWhetherATrialGaveAnAnswer(Door door, boolean tried) {
        var input = Map.<String, Object>of("slug", "mcp-door", "files", draftFolder());
        String stale = structured(call(writeToken, "save_practice_draft", input))
                .path("versionId")
                .asString();
        String current = structured(call(writeToken, "save_practice_draft", input))
                .path("versionId")
                .asString();
        if (tried) finishTrial(current);
        // The app shows this before the step. A client reads the same from its list.
        String state = tried ? "ANSWERED" : "NOT_TRIED";
        assertThat(appProposal(current).path("trialState").asString()).isEqualTo(state);
        assertThat(proposal(current).path("trialState").asString()).isEqualTo(state);

        assertThat(putInUse(door, stale, tried)).isFalse();
        assertThat(practiceState(workspace, "mcp-door")).isEqualTo("DRAFT");

        assertThat(putInUse(door, current, tried)).isTrue();
        assertThat(practiceState(workspace, "mcp-door")).isEqualTo("ACTIVE");
        assertThat(structured(call(writeToken, "get_practice", Map.of("slug", "mcp-door")))
                        .path("feedbackMode")
                        .path("override")
                        .asString())
                .isEqualTo("OFF");
    }

    /** Whether the door put version {@code expected} of the draft in use. A client also gets the warning in its answer. */
    private boolean putInUse(Door door, String expected, boolean tried) {
        if (door == Door.MCP) {
            var result =
                    call(writeToken, "put_practice_in_use", Map.of("slug", "mcp-door", "expectedVersionId", expected));
            if (result.path("isError").asBoolean()) return false;
            assertThat(structured(result).path("trialState").asString()).isEqualTo(tried ? "ANSWERED" : "NOT_TRIED");
            assertThat(structured(result).path("warning").isNull()).isEqualTo(tried);
            return true;
        }
        return stateChange("mcp-door", expected)
                .returnResult(Void.class)
                .getStatus()
                .is2xxSuccessful();
    }

    private void putInUseInTheApp(String slug, String expected) {
        stateChange(slug, expected).expectStatus().isNoContent().expectBody(Void.class);
    }

    private WebTestClient.ResponseSpec stateChange(String slug, String expected) {
        return app(HttpMethod.PATCH, "/practice-drafts/" + slug + "/state")
                .bodyValue(Map.of("state", "ACTIVE", "expectedVersionId", expected))
                .exchange();
    }

    private JsonNode appProposal(String versionId) {
        var body = app(HttpMethod.GET, "/practice-drafts/proposals")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        return StreamSupport.stream(JSON.readTree(Objects.requireNonNull(body)).spliterator(), false)
                .filter(row -> row.path("versionId").asString().equals(versionId))
                .findFirst()
                .orElseThrow();
    }

    /** A request of the web app, with the admin's session. */
    private WebTestClient.RequestBodySpec app(HttpMethod method, String path) {
        String csrf = TestAuthUtils.fetchCsrfToken(webTestClient);
        return webTestClient
                .method(method)
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + path)
                .header(HttpHeaders.COOKIE, cookieName + "=" + cookie, "__Host-XSRF-TOKEN=" + csrf)
                .header("X-XSRF-TOKEN", csrf)
                .contentType(MediaType.APPLICATION_JSON);
    }

    private JsonNode assertOnlyTagChanged(JsonNode live) {
        var current = structured(call(
                writeToken, "get_practice", Map.of("slug", live.path("slug").asString())));
        var tag = current.path("etag").asString();
        assertThat(tag).isNotBlank().isNotEqualTo(live.path("etag").asString());
        var expected = (ObjectNode) live.deepCopy();
        expected.put("etag", tag);
        assertThat(current).isEqualTo(expected);
        return current;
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
        assertOnlyTagChanged(live);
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
            live = assertOnlyTagChanged(live);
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

        assertThat(text(call(writeToken, "remove_practice", Map.of("slug", "mcp-written"))))
                .contains("etag");
        var old = call(
                writeToken,
                "remove_practice",
                Map.of("slug", "mcp-written", "etag", practice.path("etag").asString()));
        assertProblem(old, 412, URI.create("about:blank"));
        assertThat(text(old)).contains("get_practice");
        var remove = Map.<String, Object>of(
                "slug", "mcp-written", "etag", changed.path("etag").asString());
        JsonNode removed = structured(call(writeToken, "remove_practice", remove));
        assertThat(removed.path("removed").asString()).isEqualTo("mcp-written");
        assertThat(problem(call(writeToken, "remove_practice", remove))
                        .path("status")
                        .asInt())
                .isEqualTo(404);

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
        assertThat(text(hidden)).contains("list_practice_proposals").doesNotContain("Reload the page");

        assertThat(text(call(writeToken, "remove_practice_draft", Map.of("slug", "mcp-draft"))))
                .contains("etag");
        var old = call(writeToken, "remove_practice_draft", Map.of("slug", "mcp-draft", "etag", "old"));
        assertProblem(old, 412, URI.create("about:blank"));
        assertThat(text(old)).contains("list_practice_proposals");
        var listedDraft = proposal(draft.path("versionId").asString());
        assertThat(listedDraft.path("etag")).isEqualTo(draft.path("etag"));
        var remove = Map.<String, Object>of(
                "slug", "mcp-draft", "etag", listedDraft.path("etag").asString());
        JsonNode removed = structured(call(writeToken, "remove_practice_draft", remove));
        assertThat(problem(call(writeToken, "remove_practice_draft", remove))
                        .path("status")
                        .asInt())
                .isEqualTo(404);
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
        groups.createGroup(context(), "mcp-drafts", new GroupAttributes("MCP drafts", null, null, null, null), true);
        Map<String, String> folder = new LinkedHashMap<>(files.write(new CatalogPracticeDocument(
                new ItemKind("scm.pull_request"), "mcp-drafts", DefinitionTestFixtures.definition())));
        structured(call(writeToken, "save_practice_draft", Map.of("slug", "mcp-listed", "files", folder)));
        Workspace other = otherWorkspace();
        drafts.save(WorkspaceContext.fromWorkspace(other, Set.of(), null), "mcp-foreign", folder);

        JsonNode listed = structured(call(writeToken, "list_practice_proposals", Map.of()));
        assertThat(slugs(listed.path("proposals"))).containsExactly("mcp-listed");
        assertThat(listed.path("hasMore").asBoolean()).isFalse();
        JsonNode first = listed.path("proposals").get(0);
        assertThat(first.path("state").asString()).isEqualTo("DRAFT");
        assertThat(first.path("name").asString())
                .isEqualTo(DefinitionTestFixtures.definition().name());
        assertThat(first.path("kind").asString()).isEqualTo("scm.pull_request");
        assertThat(first.path("groupSlug").asString()).isEqualTo("mcp-drafts");
        assertThat(first.path("versionNumber").asInt()).isEqualTo(1);
        assertThat(first.path("versionId").asString()).isNotBlank();

        // A trial is review history, so the practice cannot be deleted below.
        finishTrial(first.path("versionId").asString());
        JsonNode used = structured(call(writeToken, "put_practice_in_use", Map.of("slug", "mcp-listed")));
        assertThat(used.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(used.path("feedbackMode").asString()).isEqualTo("OFF");
        assertThat(practiceState(workspace, "mcp-listed")).isEqualTo("ACTIVE");
        assertThat(practiceState(other, "mcp-foreign")).isEqualTo("DRAFT");
        JsonNode practice = structured(call(writeToken, "get_practice", Map.of("slug", "mcp-listed")));
        assertThat(practice.path("feedbackMode").path("override").asString()).isEqualTo("OFF");
        assertThat(practice.path("feedbackMode").path("effective").asString()).isEqualTo("OFF");
        assertThat(slugs(structured(call(writeToken, "list_practice_proposals", Map.of()))
                        .path("proposals")))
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

        JsonNode kept = call(
                writeToken,
                "remove_practice",
                Map.of("slug", "mcp-listed", "etag", practice.path("etag").asString()));
        assertThat(text(kept)).contains("set_practice_state");
        assertProblem(kept, 409, ProblemType.PRACTICE_HAS_REVIEW_HISTORY.uri());
        assertThat(practiceState(workspace, "mcp-listed")).isEqualTo("ACTIVE");
    }

    @Test
    void shouldNameEachProblemOfAnInvalidFolderAsTheWebApiDoes() {
        JsonNode invalid = call(
                writeToken,
                "save_practice_draft",
                Map.of("slug", "mcp-invalid", "files", Map.of("practice.md", "no front matter")));

        assertProblem(invalid, 422, URI.create("about:blank"));
        JsonNode first = problem(invalid).path("problems").path(0);
        assertThat(first.path("file").asString()).isEqualTo("practice.md");
        assertThat(first.path("code").asString()).isNotBlank();
        assertThat(text(invalid)).contains(first.path("message").asString());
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
                        "etag",
                        "slug",
                        "name",
                        "kind",
                        "groupSlug",
                        "state",
                        "versionNumber",
                        "versionId",
                        "expectedVersionId",
                        "trialState",
                        "ownTrialId");
        assertThat(row.path("slug").asString()).isEqualTo("mcp-proposed");
        assertThat(row.path("kind").asString()).isEqualTo("scm.pull_request");
        assertThat(row.path("groupSlug").isNull()).isTrue();
        assertThat(row.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(row.path("expectedVersionId").asString())
                .isEqualTo(live.path("expectedVersionId").asString());
        assertThat(row.path("trialState").asString()).isEqualTo("ANSWERED");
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
    void shouldRemoveAProposalFromTheListAndBringItBackWithTheSameEdit() {
        var live = createAndActivate(
                Map.of("slug", "mcp-dismissed", "kind", "scm.pull_request", "definition", definition()));
        String current = live.path("expectedVersionId").asString();
        Map<String, Object> edit = Map.of(
                "slug",
                "mcp-dismissed",
                "expectedVersionId",
                current,
                "definition",
                Map.of("criteria", "Name the rollback."));
        String proposed = structured(call(writeToken, "update_practice", edit))
                .path("proposedVersionId")
                .asString();

        JsonNode removed = structured(call(writeToken, "remove_practice_proposal", Map.of("versionId", proposed)));

        assertThat(removed.path("removed").asString()).isEqualTo(proposed);
        assertThat(slugs(structured(call(writeToken, "list_practice_proposals", Map.of()))
                        .path("proposals")))
                .isEmpty();
        assertThat(structured(call(writeToken, "get_practice", Map.of("slug", "mcp-dismissed")))
                        .path("expectedVersionId")
                        .asString())
                .isEqualTo(current);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM config_audit_event WHERE workspace_id = ? AND mcp_client_grant_id = ?"
                                + " AND 'dismissed' = ANY(changed_keys)",
                        Long.class,
                        workspace.getId(),
                        grantOf(writeToken)))
                .isEqualTo(1);

        assertThat(call(writeToken, "remove_practice_proposal", Map.of("versionId", current))
                        .path("isError")
                        .asBoolean())
                .isTrue();
        assertThat(structured(call(writeToken, "update_practice", edit))
                        .path("proposedVersionId")
                        .asString())
                .isEqualTo(proposed);
        assertThat(proposal(proposed).path("slug").asString()).isEqualTo("mcp-dismissed");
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

        assertThat(row.path("trialState").asString()).isEqualTo("ANSWERED");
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

    /** The reverse that ADR 0110 and the tool's description state. The definition stays, and so does its version. */
    @Test
    void shouldStopAndResumeAPracticeWithItsStatedReverse() {
        structured(call(writeToken, "save_practice_draft", Map.of("slug", "mcp-reversed", "files", draftFolder())));
        structured(call(writeToken, "put_practice_in_use", Map.of("slug", "mcp-reversed")));

        JsonNode before = structured(call(writeToken, "get_practice", Map.of("slug", "mcp-reversed")));
        assertThat(before.path("state").asString()).isEqualTo("ACTIVE");

        JsonNode stopped =
                structured(call(writeToken, "set_practice_state", Map.of("slug", "mcp-reversed", "state", "STOPPED")));

        assertThat(stopped.path("state").asString()).isEqualTo("STOPPED");
        assertThat(practiceState(workspace, "mcp-reversed")).isEqualTo("STOPPED");
        assertThat(stopped.path("expectedVersionId")).isEqualTo(before.path("expectedVersionId"));
        assertThat(stopped.path("definition")).isEqualTo(before.path("definition"));
        assertThat(stopped.path("feedbackMode")).isEqualTo(before.path("feedbackMode"));
        JsonNode listed = structured(call(writeToken, "list_practices", Map.of()));
        assertThat(listed.path("practices")
                        .valueStream()
                        .filter(row -> row.path("slug").asString().equals("mcp-reversed"))
                        .map(row -> row.path("stopped").asBoolean()))
                .containsExactly(true);
        JsonNode draft = call(writeToken, "set_practice_state", Map.of("slug", "mcp-reversed", "state", "DRAFT"));
        assertThat(draft.path("isError").asBoolean()).isTrue();
        assertThat(practiceState(workspace, "mcp-reversed")).isEqualTo("STOPPED");

        JsonNode resumed =
                structured(call(writeToken, "set_practice_state", Map.of("slug", "mcp-reversed", "state", "ACTIVE")));

        assertThat(resumed.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(resumed.path("expectedVersionId")).isEqualTo(before.path("expectedVersionId"));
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
        assertProblem(inUse, 409, ProblemType.PRACTICE_NOT_A_DRAFT.uri());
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
        assertThat(slugs(structured(call(readToken, "list_practice_proposals", Map.of()))
                        .path("proposals")))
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
        assertProblem(stale, 409, ProblemType.PRACTICE_VERSION_CHANGED.uri());
        assertThat(problem(stale).path("currentVersionId").asString())
                .isEqualTo(structured(call(writeToken, "get_practice", Map.of("slug", "mcp-stale")))
                        .path("expectedVersionId")
                        .asString());
        assertProblem(call(writeToken, "create_practice", created), 409, ProblemType.PRACTICE_SLUG_CONFLICT.uri());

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
    void shouldRejectCatalogAdoptionWhenOnlyTheModeSourceChanges() {
        String slug =
                catalog.effectiveCatalog().installablePractices().getFirst().slug();
        PracticeSettingsFixtures.workCopyOff(workspace.getId());
        JsonNode preview = structured(call(writeToken, "preview_catalog_practice", Map.of("slug", slug)));
        assertThat(preview.path("inheritedFeedbackMode").asString()).isEqualTo("AUTOMATIC");
        assertThat(preview.path("inheritedFeedbackModeSource").asString()).isEqualTo("INSTANCE");

        PracticeSettingsFixtures.defaultMode(workspace.getId(), "AUTOMATIC");
        JsonNode stale = call(
                writeToken,
                "adopt_catalog_practice",
                Map.of("slug", slug, "previewEtag", preview.path("previewEtag").asString()));
        assertThat(stale.path("isError").asBoolean()).isTrue();
        assertThat(problem(stale).path("status").asInt()).isEqualTo(412);
        assertThat(jdbc.queryForList(
                        "SELECT slug FROM practice WHERE workspace_id=? AND slug=?",
                        String.class,
                        workspace.getId(),
                        slug))
                .isEmpty();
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
                    Map.of(
                            "slug",
                            practice.path("slug").asString(),
                            "etag",
                            practice.path("etag").asString())));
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
    void shouldPauseAndResumeFeedbackAndChangeTheScopeWithTheCurrentEtag() {
        JsonNode settings = structured(call(writeToken, "get_feedback_settings", Map.of()));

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
        assertThat(FeedbackSettingsFixtures.deliveryStatus(workspace.getId())).isEqualTo("PAUSED");
        JsonNode resumed = structured(call(
                writeToken,
                "set_feedback_delivery",
                Map.of("etag", paused.path("etag").asString(), "deliveryStatus", "ACTIVE")));
        assertThat(resumed.path("deliveryStatus").asString()).isEqualTo("ACTIVE");

        JsonNode reviews = structured(call(writeToken, "get_review_settings", Map.of()));
        JsonNode scoped = structured(call(
                writeToken,
                "set_review_scope",
                Map.of(
                        "etag", reviews.path("etag").asString(),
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
                Map.of("etag", scoped.path("etag").asString(), "reviewScope", reviews.path("reviewScope"))));
        assertThat(restored.path("reviewScope")).isEqualTo(reviews.path("reviewScope"));

        assertThat(settingsHistory())
                .containsExactly(
                        "UPDATED deliveryStatus,revision",
                        "UPDATED deliveryStatus",
                        "UPDATED reviewScope.accountIds,reviewScope.personMode",
                        "UPDATED reviewScope.accountIds,reviewScope.personMode");
    }

    @Test
    void shouldChangeTheDefaultModeWithTheCurrentEtagOfThePracticeSettings() {
        JsonNode settings = structured(call(writeToken, "get_practice_settings", Map.of()));

        // Approve first ended at the cutover: the tool no longer takes it.
        JsonNode refused = call(
                writeToken,
                "set_default_feedback_mode",
                Map.of("etag", settings.path("etag").asString(), "defaultFeedbackMode", "APPROVE_FIRST"));
        assertThat(refused.path("isError").asBoolean()).isTrue();
        JsonNode onRequest = structured(call(
                writeToken,
                "set_default_feedback_mode",
                Map.of("etag", settings.path("etag").asString(), "defaultFeedbackMode", "ON_REQUEST")));
        assertThat(onRequest.path("defaultFeedbackMode").asString()).isEqualTo("ON_REQUEST");
        assertThat(onRequest.path("defaultFeedbackModeOverride").asString()).isEqualTo("ON_REQUEST");
        assertThat(onRequest.path("workCopyEnabled").isBoolean()).isTrue();
        JsonNode stale = call(
                writeToken,
                "set_default_feedback_mode",
                Map.of("etag", settings.path("etag").asString(), "defaultFeedbackMode", "OFF"));
        assertThat(stale.path("isError").asBoolean()).isTrue();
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

        assertThat(settingsHistory())
                .containsExactly(
                        "UPDATED defaultFeedbackMode",
                        "UPDATED defaultFeedbackMode",
                        "UPDATED defaultFeedbackMode",
                        "UPDATED workCopyEnabled",
                        "UPDATED defaultFeedbackMode,workCopyEnabled");
    }

    private List<@Nullable String> settingsHistory() {
        return jdbc.queryForList(
                "SELECT e.action || ' ' || array_to_string(e.changed_keys, ',') FROM config_audit_event e"
                        + " WHERE e.workspace_id = ? AND e.entity_type = 'PRACTICE_REVIEW_SETTINGS'"
                        + " AND e.mcp_client_grant_id = ? ORDER BY e.id",
                String.class,
                workspace.getId(),
                grantOf(writeToken));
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
        other = WorkspaceTestFixtures.saveWithSettings(workspaceRepository, jdbc, other);
        return other;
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

    private static void assertProblem(JsonNode refusal, int status, URI type) {
        assertThat(problem(refusal).path("status").asInt()).isEqualTo(status);
        assertThat(problem(refusal).path("type").asString()).isEqualTo(type.toString());
        assertThat(problem(refusal).path("detail").asString()).isEqualTo(text(refusal));
    }

    private static JsonNode problem(JsonNode refusal) {
        return refusal.path("_meta").path("build.hephaestus/problem");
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
