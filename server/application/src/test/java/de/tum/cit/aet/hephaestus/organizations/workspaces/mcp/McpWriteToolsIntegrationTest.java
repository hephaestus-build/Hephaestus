package de.tum.cit.aet.hephaestus.organizations.workspaces.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.accounts.clients.spi.McpClientGrants;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.evaluation.runs.ItemTests;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.ItemTestResultDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSwitchFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.About;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidence;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.StateBasis;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewPeopleFixtures;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.RunCallFixtures;
import de.tum.cit.aet.hephaestus.reviews.runs.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.aopalliance.intercept.MethodInterceptor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.aop.framework.Advised;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The write tools of the workspace MCP endpoint (ADR 0110 § Tools): each changes the workspace through the service of
 * the HTTP handler it stands for, refuses what that handler refuses with the same reason, records the client on the
 * config audit row, and has a reverse. A grant without {@code practices:write} cannot call them.
 */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
class McpWriteToolsIntegrationTest extends RealAuthIntegrationTest {

    private static final String GET = "get_workflow_test";
    private static final String CLAIM = "trial-claim-marker";
    private static final String QUOTE = "trial-quote-marker";
    private static final String PATH = "trial-path-marker";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    private ItemTests trials;

    @Autowired
    private McpClientGrants grants;

    @Autowired
    private ReviewSummaryQueryService reviews;

    @Autowired
    private ReviewIntegrationData reviewData;

    @Autowired
    private MonitoredPullRequestData pulls;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private MembershipRepository membershipRepository;

    @Autowired
    private PublishedCriteria published;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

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
        workspace = WorkspaceTestFixtures.saveWithSettings(workspaceRepository, fixtureSql, workspace);
        Membership membership = new Membership();
        membership.setWorkspace(workspace);
        membership.setId(new Membership.Id(workspace.getId(), accountId));
        membership.setRole(Membership.WorkspaceRole.ADMIN);
        membershipRepository.save(membership);
        WorkFixtures.active(workspace.getId(), new ItemKind(ItemKind.GITHUB_PULL_REQUEST));
        writeToken = flow.connect(
                        cookie, workspace.getWorkspaceSlug(), "practices:read practices:write practices:publish")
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
                        request("update_mentoring_settings", Map.of("sharedConversations", false)))
                .expectStatus()
                .isForbidden()
                .returnResult(Void.class)
                .getResponseHeaders()
                .getFirst(HttpHeaders.WWW_AUTHENTICATE);

        assertThat(challenge)
                .contains("error=\"insufficient_scope\"")
                .contains("scope=\"practices:write\"")
                .contains("resource_metadata=");
        assertThat(MentoringSwitchFixtures.shared(workspace.getId())).isTrue();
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
                .contains("get_review_settings", "update_mentoring_settings", GET);
        structured(call(writeToken, "get_review_settings", Map.of()));
        String change = request("update_mentoring_settings", Map.of("sharedConversations", false));
        flow.callTool(writeToken, workspace.getWorkspaceSlug(), change)
                .expectStatus()
                .isEqualTo(changes ? HttpStatus.OK : HttpStatus.FORBIDDEN)
                .expectBody(Void.class);
        assertThat(grants.activeGrants(workspace.getId()))
                .filteredOn(row -> row.id().equals(grant))
                .singleElement()
                .satisfies(row -> assertThat(String.join(" ", row.scopes())).isEqualTo(stored));
    }

    @Test
    void shouldReachNoPracticeToolWhenTheGrantHasOnlyUnsupportedScopes() {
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
                    .containsPattern("scope=\"practices:(read|write|publish)\"");
        }
    }

    private void storeScopes(UUID grant, String scopes) {
        assertThat(fixtureRows.update(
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
        byte[] text = request("update_mentoring_settings", Map.of("sharedConversations", false, "note", "MALFORMED"))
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
        assertThat(MentoringSwitchFixtures.shared(workspace.getId())).isTrue();
    }

    private UUID insertTrial(boolean running, long requester) {
        var kind = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
        long connection = WorkFixtures.active(workspace.getId(), kind);
        var item = WorkFixtures.supply(workspace.getId(), connection, kind, "43", null);
        return insertTrial(running, requester, item.itemId());
    }

    private UUID insertTrial(boolean running, long requester, long item) {
        var practice = published.practiceInUse(workspace.getId(), "explain");
        var id = UUID.randomUUID();
        fixtureRows.update(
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
        fixtureRows.update("""
                INSERT INTO review_practice(review_id,practice_id,workspace_id,practice_version_id,status)
                VALUES (?,?,?,?,'DONE')
                """, id, practice.id(), workspace.getId(), practice.versionId());
        return id;
    }

    @Test
    void shouldChallengeWithoutABodyWhenTheGrantEnds() {
        double before = refusals("invalid_token");
        UUID grant = grantOf(writeToken);
        trialCall(
                        GET,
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

    @Test
    void shouldAskForWriteWithoutABodyWhenOnlyReadRemains() {
        double before = refusals("insufficient_scope");
        UUID grant = grantOf(writeToken);
        trialCall(
                        GET,
                        () -> assertThat(fixtureRows.update(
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

    @Test
    void shouldGiveTheSameRoleRefusalAtReturnAndAtEntry() {
        var refused = meterRegistry
                .get("mcp.tool.calls")
                .tags("tool", GET, "outcome", "refused")
                .counter();
        double before = refused.count();
        double challenges = refusals("insufficient_scope");
        var atReturn = answer(trialCall(
                GET,
                () -> assertThat(fixtureRows.update(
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
                        flow.callTool(writeToken, workspace.getWorkspaceSlug(), trialRequest(GET, UUID.randomUUID()))))
                .isEqualTo(atReturn);
        assertThat(refused.count()).isEqualTo(before + 2);
        assertThat(refusals("insufficient_scope")).isEqualTo(challenges);
    }

    @Test
    void shouldReturnTheFindingWhenTheGrantScopeAndRoleStillHold() {
        var check = answer(trialCall(GET, () -> {})).at("/result/structuredContent");
        assertThat(check.at("/summary").asString()).isEqualTo("Summary");
        assertThat(check.at("/explanation").asString()).isEqualTo("Explanation");
        assertThat(check.at("/problems/0/claim").asString()).isEqualTo(CLAIM);
        assertThat(check.at("/problems/0/explanation").asString()).isEqualTo("Explanation");
        assertThat(check.at("/citations/0/path").asString()).isEqualTo(PATH);
        assertThat(check.at("/citations/0/untrustedWorkText").asString()).isEqualTo(QUOTE);
    }

    @Test
    void shouldRefuseAClientWhoseGrantWasRevokedUntilAnAdminConnectsItAgain() throws Exception {
        var request = request("list_learning_entries", Map.of());
        answer(flow.callTool(writeToken, workspace.getWorkspaceSlug(), request));

        fixtureRows.update("UPDATE mcp_client_grant SET status = 'REVOKED', ended_at = now() WHERE status = 'ACTIVE'");

        flow.callTool(writeToken, workspace.getWorkspaceSlug(), request)
                .expectStatus()
                .isUnauthorized()
                .expectBody()
                .isEmpty();
        String again = flow.connect(cookie, workspace.getWorkspaceSlug(), "practices:read")
                .accessToken();
        assertThat(answer(flow.callTool(again, workspace.getWorkspaceSlug(), request))
                        .at("/result/structuredContent/entries")
                        .isArray())
                .isTrue();
    }

    @Test
    void shouldAskForTheScopeAndTheRoleOfATrialBeforeACallOfOneIsRead() {
        UUID trial = insertTrial(false, accountId, monitoredPullRequest());
        UUID step = storeCall(trial);
        String readToken = flow.connect(cookie, workspace.getWorkspaceSlug(), "practices:read")
                .accessToken();

        assertThat(answer(getCall(writeToken, trial, step))
                        .at("/result/structuredContent/phase")
                        .asString())
                .isEqualTo(QUOTE);
        getCall(readToken, trial, step)
                .expectStatus()
                .isForbidden()
                .expectHeader()
                .valueEquals(
                        HttpHeaders.WWW_AUTHENTICATE,
                        "Bearer error=\"insufficient_scope\", scope=\"practices:write\", " + resourceMetadata())
                .expectBody()
                .isEmpty();

        MethodInterceptor endsTheRole = invocation -> {
            var check = invocation.proceed();
            if (invocation.getMethod().getName().equals("requireForTrialReader")) {
                fixtureRows.update(
                        "UPDATE membership SET role = 'MEMBER' WHERE workspace_id = ? AND account_id = ?",
                        workspace.getId(),
                        accountId);
            }
            return check;
        };
        var proxy = (Advised) reviews;
        proxy.addAdvice(0, endsTheRole);
        try {
            var refused = answer(getCall(writeToken, trial, step));
            assertThat(refused.at("/result/content/0/text").asString()).contains("Your role in this workspace");
            assertThat(refused.toString()).doesNotContain(QUOTE);
        } finally {
            proxy.removeAdvice(endsTheRole);
        }
    }

    @Test
    void shouldNotReadACallOfAnotherAdminsTrialWithoutAccessToTheWork() {
        long otherAdmin = McpAuthorizationFlow.accountId(
                flow.signIn("mcp-step-admin-" + UUID.randomUUID().toString().substring(0, 8)));
        UUID trial = insertTrial(false, otherAdmin);

        var refused = answer(getCall(writeToken, trial, storeCall(trial)));

        assertThat(refused.at("/result/isError").asBoolean()).isTrue();
        assertThat(refused.toString()).doesNotContain(QUOTE);
    }

    /** Work whose sources Hephaestus may read, because the contents of a call open only then. */
    private long monitoredPullRequest() {
        var seed = reviewData.scenario();
        var author = reviewData.member(Objects.requireNonNull(workspace.getId()));
        var work = pulls.of(new ReviewIntegrationData.Scenario(workspace, author, seed.practice(), seed.item()));
        fixtureRows.update(
                "UPDATE github.connected_repository SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                        + WorkspaceTestFixtures.WITH_CURRENT_ACCESS + " WHERE workspace_id=?",
                workspace.getId());
        return Objects.requireNonNull(work.item().getId());
    }

    private UUID storeCall(UUID trial) {
        return RunCallFixtures.answered(Objects.requireNonNull(workspace.getId()), trial, QUOTE);
    }

    private WebTestClient.ResponseSpec getCall(String token, UUID review, UUID step) {
        return flow.callTool(
                token,
                workspace.getWorkspaceSlug(),
                request("get_review_call", Map.of("reviewId", review.toString(), "callId", step.toString())));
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
        return request(tool, Map.of("testId", trial.toString()));
    }

    /** Change the caller's access after the first read, before the tool returns the finding. */
    private WebTestClient.ResponseSpec trialCall(String tool, Runnable change) {
        UUID trial = insertTrial(false, accountId, monitoredPullRequest());
        storeFinding(trial);
        MethodInterceptor duringRead = invocation -> {
            var check = invocation.proceed();
            if (check instanceof ItemTestResultDTO read && read.id().equals(trial)) change.run();
            return check;
        };
        var proxy = (Advised) trials;
        proxy.addAdvice(0, duringRead);
        try {
            var response = flow.callTool(writeToken, workspace.getWorkspaceSlug(), trialRequest(tool, trial));
            assertThat(fixtureRows.queryForObject(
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
        var row = Objects.requireNonNull(fixtureRows.queryForObject(
                """
                SELECT p.practice_id, p.practice_version_id, r.item_id
                FROM review_practice p JOIN review r ON r.id = p.review_id AND r.workspace_id = p.workspace_id
                WHERE p.workspace_id = ? AND p.review_id = ?
                """, (rs, i) -> new Assignment(rs.getLong(1), rs.getLong(2), rs.getLong(3)), workspace.getId(), trial));
        var citation = new EvidenceCitation(
                new SourceKind("scm.pull-request.diff"), "inputs/diff", PATH, null, null, 3, 4, QUOTE, null, null);
        var problem = new ProblemCandidate(
                1, null, Severity.MAJOR, CLAIM, "Explanation", List.of(citation), new StateBasis("State"), null);
        var finding = new CheckCandidate(
                row.practice(),
                row.version(),
                row.item(),
                "v1",
                About.account(accountId, "AUTHOR"),
                CheckOutcome.NOT_MET,
                "Summary",
                "Explanation",
                new CheckEvidence(List.of(citation), null, null, List.of()),
                null,
                WorkflowFacts.empty(),
                List.of(problem));
        fixtureRows.update("""
                INSERT INTO review_item(workspace_id,review_id,practice_id,item_id,item_kind,item_version,state,detail)
                VALUES (?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'v1','TRIED',NULL)
                """, workspace.getId(), trial, row.practice(), row.item(), row.item(), workspace.getId());
        ReviewPeopleFixtures.author(jdbc, trial, accountId);
        fixtureRows.update(
                "UPDATE review SET status = 'COMPLETE', completed_at = now(), report = CAST(? AS jsonb) WHERE workspace_id = ? AND id = ?",
                JSON.writeValueAsString(TrialReport.empty().with(finding)),
                workspace.getId(),
                trial);
    }

    /** Trial output needs practices:write, although reading a trial changes nothing (ADR 0110, update of 2026-11-16). */
    @Test
    void shouldAskForTheWriteScopeBeforeATrialIsRead() {
        String readToken = flow.connect(cookie, workspace.getWorkspaceSlug()).accessToken();

        flow.callTool(
                        readToken,
                        workspace.getWorkspaceSlug(),
                        request(
                                "get_workflow_test",
                                Map.of("testId", UUID.randomUUID().toString())))
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    void shouldCountARefusedTokenAsInvalid() {
        double before = counter("mcp.auth.refusals", "reason", "invalid_token");

        flow.callTool("not-a-token", workspace.getWorkspaceSlug(), request("list_learning_entries", Map.of()))
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);

        assertThat(counter("mcp.auth.refusals", "reason", "invalid_token")).isEqualTo(before + 1);
    }

    @Test
    void shouldTurnSharedConversationsOffAndOnAndChangeTheScopeWithTheCurrentEtag() {
        JsonNode off = structured(call(writeToken, "update_mentoring_settings", Map.of("sharedConversations", false)));
        assertThat(off.path("sharedConversations").asBoolean()).isFalse();
        assertThat(off.path("privateConversations").asBoolean())
                .as("a switch that the call leaves out")
                .isTrue();
        assertThat(MentoringSwitchFixtures.shared(workspace.getId())).isFalse();
        assertThat(structured(call(writeToken, "get_mentoring_settings", Map.of())))
                .isEqualTo(off);
        JsonNode on = structured(call(writeToken, "update_mentoring_settings", Map.of("sharedConversations", true)));
        assertThat(on.path("sharedConversations").asBoolean()).isTrue();

        // A scope takes only a member who has an account at a connected server.
        WorkFixtures.registerServer(
                workspace.getId(),
                Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT id FROM connection WHERE workspace_id = ? AND kind = 'GITHUB'",
                        Long.class,
                        workspace.getId())));
        jdbc.update("""
                INSERT INTO identity(account_id, server_id, provider_user_key, linked_via)
                SELECT ?, server_id, ?, 'SIGN_IN' FROM connection WHERE workspace_id = ? AND kind = 'GITHUB'
                """, accountId, "mcp-writer-" + accountId, workspace.getId());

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
                        "UPDATED reviewScope.accountIds,reviewScope.personMode",
                        "UPDATED reviewScope.accountIds,reviewScope.personMode");
    }

    private List<@Nullable String> settingsHistory() {
        return fixtureRows.queryForList(
                "SELECT e.action || ' ' || array_to_string(e.changed_keys, ',') FROM config_audit_event e"
                        + " WHERE e.workspace_id = ? AND e.entity_type = 'PRACTICE_REVIEW_SETTINGS'"
                        + " AND e.mcp_client_grant_id = ? ORDER BY e.id",
                String.class,
                workspace.getId(),
                grantOf(writeToken));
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

    private static JsonNode structured(JsonNode check) {
        assertThat(check.path("isError").asBoolean())
                .as("tool error: %s", text(check))
                .isFalse();
        return check.path("structuredContent");
    }

    private static JsonNode problem(JsonNode refusal) {
        return refusal.path("_meta").path("build.hephaestus/problem");
    }

    private static String text(JsonNode check) {
        return check.path("content").path(0).path("text").asString("");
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
        return Objects.requireNonNull(fixtureRows.queryForObject(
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

    private WorkspaceContext context() {
        return WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
    }
}
