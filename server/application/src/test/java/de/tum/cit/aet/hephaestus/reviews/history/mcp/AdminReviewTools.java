package de.tum.cit.aet.hephaestus.reviews.history.mcp;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Outcome;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

/** The read-only MCP client of a workspace admin who reads the reviews of the workspace. */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
public abstract class AdminReviewTools extends RealAuthIntegrationTest {
    protected static final String LIST = "list_reviews";
    protected static final String ANSWERS = "get_review_answers";
    protected static final String COMPARISON = "get_review_comparison";
    protected static final String FEEDBACK = "get_review_feedback";
    protected static final String CALL = "get_review_call";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    protected MembershipRepository memberships;

    @Autowired
    protected ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData pulls;

    @MockitoSpyBean
    private PinnedEvidence evidence;

    @Autowired
    @FixtureSql.Rows
    protected JdbcClient jdbc;

    @Autowired
    private Clock clock;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private McpAuthorizationFlow flow;
    private String accessToken;
    protected Scenario local;
    protected String signedInCookie;
    protected Instant now;

    @BeforeEach
    protected void connectAReadOnlyClient() {
        local = data.scenario();
        now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        flow = new McpAuthorizationFlow(webTestClient, cookieName);
        String cookie =
                flow.signIn("mcp-insights-" + UUID.randomUUID().toString().substring(0, 8));
        signedInCookie = cookie;
        var membership = new Membership();
        membership.setWorkspace(local.workspace());
        membership.setId(new Membership.Id(local.workspace().getId(), McpAuthorizationFlow.accountId(cookie)));
        membership.setRole(Membership.WorkspaceRole.ADMIN);
        memberships.save(membership);
        accessToken = flow.connect(cookie, local.workspace().getWorkspaceSlug()).accessToken();
    }

    /** A pull request in a repository that the admin may read. */
    protected Scenario readableWork() {
        var scenario = pulls.of(local);
        jdbc.sql(
                        "UPDATE github.connected_repository SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                                + WITH_CURRENT_ACCESS + " WHERE workspace_id=:ws")
                .param("ws", scenario.workspace().getId())
                .update();
        return scenario;
    }

    /** A completed review that staff may read, with one answer about the developer that is linked to their practice. */
    protected Review reviewed(Scenario work, Outcome outcome) {
        var review = data.answered(work, now, now, ReviewAudience.OPERATIONAL, outcome, List.of(work.practice()));
        long ws = review.getWorkspaceId();
        var id = review.getId();
        var run = UUID.randomUUID();
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                INSERT INTO artifact(organization_id,workspace_id,id,review_id,request_key,state,created_at,expires_at,
                    object_version,object_key,metadata)
                SELECT organization_id,id,?,?,?,'ready',now(),now()+interval '1 day','1',decode(repeat('00',65),'hex'),'{}'
                FROM workspace WHERE id=?
                """, id, id, id + ":pin", ws);
        owner.update("""
                UPDATE review SET runtime_manifest_id=id,runtime_pin=jsonb_build_object(
                    'manifest',jsonb_build_object('id',id),'work',cast(item_id AS text),'revision',item_version)
                WHERE id=?
                """, id);
        int runs = owner.update("""
                INSERT INTO review_assignment(workspace_id,review_id,run_id,workflow_version,dependencies,queued_at,
                    start_ack_at,ended_at,last_position,result_digest)
                SELECT h.workspace_id,h.review_id,?,jsonb_build_object('id',cast(h.workflow_version_id AS text),
                    'workflow',k.workflow_key),'[]',now(),now(),now(),0,repeat('a',64)
                FROM reviews.review_coverage h
                JOIN reviews.criterion k ON k.id=h.criterion_id AND k.workspace_id=h.workspace_id
                WHERE h.workspace_id=? AND h.review_id=?
                """, run, ws, id);
        assertThat(runs).isOne();
        // The capture of this run is not stored. Its people are known, and the admin may open it.
        doReturn("available").when(evidence).availability(any(), eq(id), eq(run), any(), anyLong());
        doReturn(Optional.of(List.of(Objects.requireNonNull(work.account().getId()))))
                .when(evidence)
                .resultAccounts(any(), eq(id), eq(run), any());
        return review;
    }

    protected void assertRefused(String name, String arguments) {
        assertThat(response(call(name, arguments))
                        .path("result")
                        .path("isError")
                        .asBoolean())
                .as(name)
                .isTrue();
    }

    protected JsonNode check(String name, String arguments) {
        JsonNode check = response(call(name, arguments)).path("result");
        assertThat(check.path("isError").asBoolean(true)).as(name).isFalse();
        return check.path("structuredContent");
    }

    protected static String call(String name, String arguments) {
        return """
            {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "%s", "arguments": %s}}
            """.formatted(name, arguments);
    }

    protected JsonNode response(String body) {
        return Objects.requireNonNull(
                flow.callTool(accessToken, local.workspace().getWorkspaceSlug(), body)
                        .expectStatus()
                        .isOk()
                        .expectBody(JsonNode.class)
                        .returnResult()
                        .getResponseBody());
    }
}
