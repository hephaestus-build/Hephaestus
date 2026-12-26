package de.tum.cit.aet.hephaestus.work.project;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamProjectRows;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.HostSessionDTO;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * The host routes of a team project spend a budget of the session's account (ADR 0175): previews and submissions their
 * own, review requests the one that the account's review requests from the app spend too, and the reads of a review
 * their own. The test profile turns the limits off; this context turns them on with a budget of two.
 */
@TestPropertySource(
        properties = {
            "hephaestus.auth.dev-login-enabled=true",
            "hephaestus.auth.rate-limit.enabled=true",
            "hephaestus.auth.rate-limit.host-submission.capacity=2",
            "hephaestus.auth.rate-limit.review-request.capacity=2",
            "hephaestus.auth.rate-limit.host-review-read.capacity=2"
        })
class HostSubmissionRateLimitIntegrationTest extends RealAuthIntegrationTest {

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipService memberships;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    @Test
    void shouldLimitPreviewsAndSubmissionsOfOneAccountAndLetThePluginReadWhenToRetry() {
        var host = new HostSessionClient(http, cookieName);
        var rows = new TeamProjectRows(jdbc);
        var course = WorkspaceTestFixtures.saveWithSettings(
                workspaces,
                jdbc,
                WorkspaceTestFixtures.activeWorkspace(
                        "limit-" + UUID.randomUUID().toString().substring(0, 8)));
        long workspaceId = Objects.requireNonNull(course.getId());
        rows.teamMentoring(workspaceId, true);
        String cookie = host.signIn("host-limited");
        long member = McpAuthorizationFlow.accountId(cookie);
        memberships.createMembership(course, member, WorkspaceRole.MEMBER);
        UUID team = rows.team(workspaceId, "Cup return", member);
        String other = host.signIn("host-unlimited");
        memberships.createMembership(course, McpAuthorizationFlow.accountId(other), WorkspaceRole.MEMBER);
        UUID otherTeam = rows.team(workspaceId, "Other", McpAuthorizationFlow.accountId(other));
        HostSessionDTO session = host.pair(cookie);

        // A body that the controller refuses still spends the budget: the limit runs before it.
        for (int i = 0; i < 2; i++) {
            preview(course, team, session).expectStatus().isBadRequest().expectBody(Void.class);
        }
        var limited = preview(course, team, session)
                .expectStatus()
                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                .expectHeader()
                .exists(HttpHeaders.RETRY_AFTER)
                .expectHeader()
                .valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
                .expectHeader()
                .value(
                        HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS,
                        exposed -> assertThat(exposed).contains(HttpHeaders.RETRY_AFTER))
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult();
        assertRetryAfterAgrees(limited);
        assertRetryAfterAgrees(submit(course, team, session)
                .expectStatus()
                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                .expectHeader()
                .exists(HttpHeaders.RETRY_AFTER)
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult());

        // Another account keeps its own budget.
        preview(course, otherTeam, host.pair(other))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM team_item WHERE workspace_id = ?", Long.class, workspaceId))
                .isZero();
    }

    @Test
    void shouldLimitTheReviewRequestsOfOneAccountTogetherWithThoseFromTheApp() {
        var host = new HostSessionClient(http, cookieName);
        var rows = new TeamProjectRows(jdbc);
        var course = WorkspaceTestFixtures.saveWithSettings(
                workspaces,
                jdbc,
                WorkspaceTestFixtures.activeWorkspace(
                        "limit-" + UUID.randomUUID().toString().substring(0, 8)));
        long workspaceId = Objects.requireNonNull(course.getId());
        rows.teamMentoring(workspaceId, true);
        String cookie = host.signIn("host-reviews-limited");
        long member = McpAuthorizationFlow.accountId(cookie);
        memberships.createMembership(course, member, WorkspaceRole.MEMBER);
        UUID team = rows.team(workspaceId, "Cup return", member);
        HostSessionDTO session = host.pair(cookie);

        // The app's review request route spends the account's budget first.
        http.post()
                .uri("/workspaces/{slug}/practices/review-requests", course.getWorkspaceSlug())
                .headers(h -> h.setBearerAuth(cookie))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of())
                .exchange()
                .expectStatus()
                .is4xxClientError()
                .expectBody(Void.class);
        post(course, team, session, "reviews").expectStatus().isBadRequest().expectBody(Void.class);

        assertRetryAfterAgrees(post(course, team, session, "reviews")
                .expectStatus()
                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                .expectHeader()
                .exists(HttpHeaders.RETRY_AFTER)
                .expectHeader()
                .value(
                        HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS,
                        exposed -> assertThat(exposed).contains(HttpHeaders.RETRY_AFTER))
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult());
    }

    // A plugin polls a running review: each read spends the account's own read budget, an unknown review too.
    @Test
    void shouldLimitTheReviewReadsOfOneAccountAndLetThePluginReadWhenToRetry() {
        var host = new HostSessionClient(http, cookieName);
        var rows = new TeamProjectRows(jdbc);
        var course = WorkspaceTestFixtures.saveWithSettings(
                workspaces,
                jdbc,
                WorkspaceTestFixtures.activeWorkspace(
                        "limit-" + UUID.randomUUID().toString().substring(0, 8)));
        long workspaceId = Objects.requireNonNull(course.getId());
        rows.teamMentoring(workspaceId, true);
        String cookie = host.signIn("host-review-reads-limited");
        long member = McpAuthorizationFlow.accountId(cookie);
        memberships.createMembership(course, member, WorkspaceRole.MEMBER);
        UUID team = rows.team(workspaceId, "Cup return", member);
        HostSessionDTO session = host.pair(cookie);

        for (int i = 0; i < 2; i++) {
            read(course, team, session).expectStatus().isNotFound().expectBody(Void.class);
        }
        assertRetryAfterAgrees(read(course, team, session)
                .expectStatus()
                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                .expectHeader()
                .exists(HttpHeaders.RETRY_AFTER)
                .expectHeader()
                .valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
                .expectHeader()
                .value(
                        HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS,
                        exposed -> assertThat(exposed).contains(HttpHeaders.RETRY_AFTER))
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult());
    }

    // The team read lists the items and their latest reviews, which a plugin polls too: it spends the same budget.
    @Test
    void shouldLimitTheTeamReadsOfOneAccountWithTheBudgetOfHostReads() {
        var host = new HostSessionClient(http, cookieName);
        var rows = new TeamProjectRows(jdbc);
        var course = WorkspaceTestFixtures.saveWithSettings(
                workspaces,
                jdbc,
                WorkspaceTestFixtures.activeWorkspace(
                        "limit-" + UUID.randomUUID().toString().substring(0, 8)));
        long workspaceId = Objects.requireNonNull(course.getId());
        rows.teamMentoring(workspaceId, true);
        String cookie = host.signIn("host-team-reads-limited");
        long member = McpAuthorizationFlow.accountId(cookie);
        memberships.createMembership(course, member, WorkspaceRole.MEMBER);
        UUID team = rows.team(workspaceId, "Cup return", member);
        HostSessionDTO session = host.pair(cookie);

        for (int i = 0; i < 2; i++) {
            teamRead(course, team, session).expectStatus().isOk().expectBody(Void.class);
        }
        assertRetryAfterAgrees(teamRead(course, team, session)
                .expectStatus()
                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                .expectHeader()
                .value(
                        HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS,
                        exposed -> assertThat(exposed).contains(HttpHeaders.RETRY_AFTER))
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult());
    }

    private WebTestClient.ResponseSpec teamRead(Workspace course, UUID team, HostSessionDTO session) {
        return http.get()
                .uri("/workspaces/{slug}/host/teams/{team}", course.getWorkspaceSlug(), team)
                .header(HttpHeaders.ORIGIN, "null")
                .headers(h -> h.setBearerAuth(session.accessToken()))
                .exchange();
    }

    private WebTestClient.ResponseSpec read(Workspace course, UUID team, HostSessionDTO session) {
        return http.get()
                .uri(
                        "/workspaces/{slug}/host/teams/{team}/reviews/{review}",
                        course.getWorkspaceSlug(),
                        team,
                        UUID.randomUUID())
                .header(HttpHeaders.ORIGIN, "null")
                .headers(h -> h.setBearerAuth(session.accessToken()))
                .exchange();
    }

    private WebTestClient.ResponseSpec preview(Workspace course, UUID team, HostSessionDTO session) {
        return post(course, team, session, "previews");
    }

    private WebTestClient.ResponseSpec submit(Workspace course, UUID team, HostSessionDTO session) {
        return post(course, team, session, "submissions");
    }

    private WebTestClient.ResponseSpec post(Workspace course, UUID team, HostSessionDTO session, String route) {
        return http.post()
                .uri("/workspaces/{slug}/host/teams/{team}/{route}", course.getWorkspaceSlug(), team, route)
                .header(HttpHeaders.ORIGIN, "null")
                .headers(h -> h.setBearerAuth(session.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("kind", "team.board"))
                .exchange();
    }

    /** A 429 says when to retry twice, in its Retry-After header and in its body, and both say the same. */
    private static void assertRetryAfterAgrees(EntityExchangeResult<Map<String, Object>> limited) {
        var body = Objects.requireNonNull(limited.getResponseBody());
        assertThat(limited.getResponseHeaders().getFirst(HttpHeaders.RETRY_AFTER))
                .isEqualTo(String.valueOf(body.get("retryAfterSeconds")));
    }
}
