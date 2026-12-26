package de.tum.cit.aet.hephaestus.workspaces.project;

import static de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient.problem;
import static de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient.stable;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.auth.clientsession.HostScope;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceService;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.HostSessionDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.HostTeamDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.HostTeamDetailDTO;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * An editor host's session at the host API (ADR 0175 rules 1, 2, 5 and 7): the credential separation both ways, rule 5
 * at every call, and the TEAM-PROOF rows. Case table sections A and B, E2.
 */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
class HostClientSessionIntegrationTest extends RealAuthIntegrationTest {

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private WorkspaceService workspaceService;

    @Autowired
    private TeamProjectService teamProjects;

    @Autowired
    private AccountService accountService;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private HostSessionClient host;
    private String cookie;
    private long member;
    private Workspace course;
    private UUID team;
    private HostSessionDTO session;

    @BeforeEach
    void setUp() {
        host = new HostSessionClient(http, cookieName);
        cookie = host.signIn("host-member");
        member = McpAuthorizationFlow.accountId(cookie);
        course = workspace(member);
        team = team(course, "Cup return", member);
        session = host.pair(cookie);
    }

    // A1: no token, a garbage token and a token of an expired session answer 401 with one body
    @Test
    void shouldRefuseEveryHostCallWithoutAValidToken() {
        HostSessionDTO expired = host.pair(cookie);
        jdbc.update(
                "UPDATE client_session SET session_expires_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(5)),
                sessionId(expired));

        var none = problem(host.get(null, "/host/teams"), HttpStatus.UNAUTHORIZED);
        var garbage = problem(host.get("not.a.token", "/host/teams"), HttpStatus.UNAUTHORIZED);
        var ended = problem(host.get(expired.accessToken(), "/host/teams"), HttpStatus.UNAUTHORIZED);

        assertThat(none).containsEntry("type", ProblemType.GRANT_INVALID.uri().toString());
        assertThat(stable(garbage)).isEqualTo(stable(none));
        assertThat(stable(ended)).isEqualTo(stable(none));
        for (String bearer : Arrays.asList(null, "not.a.token", expired.accessToken())) {
            assertThat(stable(problem(host.get(bearer, teamPath(course, team)), HttpStatus.UNAUTHORIZED)))
                    .isEqualTo(stable(none));
        }
        host.get(session.accessToken(), "/host/teams").expectStatus().isOk().expectBody(Void.class);
    }

    // A2: the account's own web session is no credential of the host API
    @Test
    void shouldRefuseAnAccountSessionTokenAtTheHostApi() {
        host.get(cookie, "/host/teams").expectStatus().isUnauthorized().expectBody(Void.class);
        host.get(cookie, teamPath(course, team)).expectStatus().isUnauthorized().expectBody(Void.class);
    }

    // A4: a host token reaches nothing outside the host API
    @Test
    void shouldRefuseAHostTokenOnEveryRouteOutsideTheHostApi() {
        // The sign-in check answers before the operation, so the specification declares no such answer for it.
        var unchecked = new HostSessionClient(http.mutate().filters(List::clear).build(), cookieName);
        String workspace = "/workspaces/" + course.getWorkspaceSlug();
        for (String uri : List.of("/user", "/user/sessions", "/workspaces", workspace, workspace + "/members/me")) {
            unchecked
                    .get(session.accessToken(), uri)
                    .expectStatus()
                    .isUnauthorized()
                    .expectBody(Void.class);
        }
        http.delete()
                .uri("/user/sessions/{id}", sessionId(session))
                .headers(h -> h.setBearerAuth(session.accessToken()))
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        assertThat(revokedAt(sessionId(session))).isNull();
    }

    // A5: the session cookie on a host route is refused, with or without a valid token
    @Test
    void shouldRefuseAHostCallThatCarriesTheSessionCookie() {
        for (String uri : List.of("/host/teams", teamPath(course, team))) {
            for (String bearer : Arrays.asList(null, session.accessToken())) {
                var refused = problem(
                        http.get()
                                .uri(uri)
                                .cookie(cookieName, cookie)
                                .headers(h -> {
                                    if (bearer != null) h.setBearerAuth(bearer);
                                })
                                .exchange(),
                        HttpStatus.BAD_REQUEST);
                assertThat(refused)
                        .as(uri)
                        .containsEntry("type", ProblemType.SESSION_REFUSED.uri().toString());
            }
        }
    }

    // A6: the host token carries the host audience, the kind's scopes, the session id and no roles
    @Test
    void shouldIssueATokenWithTheHostAudienceTheKindsScopesAndNoRoles() {
        var claims = McpAuthorizationFlow.payload(session.accessToken());

        assertThat(claims.path("aud").toString()).contains("-host");
        assertThat(claims.path("scope").asString().split(" "))
                .containsExactlyInAnyOrder(HostScope.SUBMIT.value(), HostScope.READ_FEEDBACK.value());
        assertThat(claims.has("roles")).isFalse();
        assertThat(claims.path("sid").asString()).isEqualTo(sessionId(session).toString());
        assertThat(claims.path("sub").asString()).isEqualTo(Long.toString(member));
    }

    @Test
    void shouldDenyUnlistedHostPathsEvenWhenTheTokenHoldsEveryScope() {
        var token = session.accessToken();
        assertThat(List.of(McpAuthorizationFlow.payload(token)
                        .path("scope")
                        .asString()
                        .split(" ")))
                .containsExactlyInAnyOrderElementsOf(
                        Arrays.stream(HostScope.values()).map(HostScope::value).toList());
        for (String path : List.of("/host/nothing", teamPath(course, team) + "/nothing")) {
            assertThat(problem(host.get(token, path), HttpStatus.FORBIDDEN))
                    .as(path)
                    .containsEntry("status", 403);
        }
    }

    // A8: a workspace host path without a team still answers like an unknown team.
    @Test
    void shouldAnswerNotFoundForAWorkspaceHostRouteWithoutATeam() {
        var unknown = unknownTeam();
        String workspace = "/workspaces/" + course.getWorkspaceSlug() + "/host";
        for (String uri : List.of(workspace, workspace + "/nothing", workspace + "/teams")) {
            assertThat(stable(problem(host.get(session.accessToken(), uri), HttpStatus.NOT_FOUND)))
                    .as(uri)
                    .isEqualTo(unknown);
            host.get(null, uri).expectStatus().isUnauthorized().expectBody(Void.class);
        }
    }

    // A9: a preflight from a plugin origin is allowed without credentials, and the plugin may read Retry-After
    @Test
    void shouldAnswerAPreflightFromAnyOriginWithoutCredentials() {
        for (String uri : List.of("/host/teams", teamPath(course, team))) {
            http.options()
                    .uri(uri)
                    .header(HttpHeaders.ORIGIN, "null")
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization")
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
                    .expectHeader()
                    .doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS)
                    .expectBody(Void.class);
            http.get()
                    .uri(uri)
                    .header(HttpHeaders.ORIGIN, "null")
                    .headers(h -> h.setBearerAuth(session.accessToken()))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .valueEquals(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, HttpHeaders.RETRY_AFTER)
                    .expectBody(Void.class);
        }
    }

    // B1, B2
    @Test
    void shouldListTheTeamsOfTheMemberAndReadOne() {
        Workspace elsewhere = workspace(member);
        UUID second = team(elsewhere, "Elsewhere", member);

        var teams = list(session);

        assertThat(teams)
                .containsExactlyInAnyOrder(
                        new HostTeamDTO(team, "Cup return", course.getWorkspaceSlug(), course.getDisplayName()),
                        new HostTeamDTO(second, "Elsewhere", elsewhere.getWorkspaceSlug(), elsewhere.getDisplayName()));
        host.get(session.accessToken(), teamPath(course, team))
                .expectStatus()
                .isOk()
                .expectBody(HostTeamDetailDTO.class)
                .isEqualTo(new HostTeamDetailDTO(
                        team, "Cup return", course.getWorkspaceSlug(), course.getDisplayName(), List.of()));
    }

    // B3: a team the member is not in, of another workspace, a removed team, an unknown id and a non-id: one body
    @Test
    void shouldAnswerOneNotFoundForEveryTeamThatIsNotTheMembers() {
        UUID notMine = team(course, "Not mine");
        UUID removed = team(course, "Removed", member);
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", removed);
        long other = McpAuthorizationFlow.accountId(host.signIn("host-other"));
        Workspace theirs = workspace(other);
        UUID foreign = team(theirs, "Foreign", other);

        var unknown =
                problem(host.get(session.accessToken(), teamPath(course, UUID.randomUUID())), HttpStatus.NOT_FOUND);

        assertThat(unknown).containsEntry("reason", "UNAVAILABLE");
        for (String uri : List.of(
                teamPath(course, notMine),
                teamPath(course, removed),
                teamPath(course, foreign),
                teamPath(theirs, foreign),
                teamPath(course, "not-an-id"))) {
            assertThat(stable(problem(host.get(session.accessToken(), uri), HttpStatus.NOT_FOUND)))
                    .as(uri)
                    .isEqualTo(stable(unknown));
        }
    }

    // B3c: the team belongs to the workspace in the path
    @Test
    void shouldAnswerNotFoundWhenThePathNamesAnotherWorkspaceThanTheTeams() {
        Workspace elsewhere = workspace(member);
        UUID second = team(elsewhere, "Elsewhere", member);
        Workspace theirs = workspace(McpAuthorizationFlow.accountId(host.signIn("host-other")));
        var unknown = unknownTeam();

        for (String uri : List.of(
                teamPath(elsewhere, team),
                teamPath(course, second),
                teamPath(theirs, team),
                "/workspaces/no-such-workspace/host/teams/" + team,
                "/workspaces/Not_A_Slug/host/teams/" + team)) {
            assertThat(stable(problem(host.get(session.accessToken(), uri), HttpStatus.NOT_FOUND)))
                    .as(uri)
                    .isEqualTo(unknown);
        }
    }

    // B3d: an old slug answers like an unknown team, never with the redirect to the new one
    @Test
    void shouldAnswerNotFoundWithoutARedirectForAnOldSlugOfTheWorkspace() {
        String oldPath = teamPath(course, team);
        Workspace renamed = workspaceService.renameSlug(
                course.getId(), "host-" + UUID.randomUUID().toString().substring(0, 8));
        var unknown = unknownTeam();

        var refused = host.get(session.accessToken(), oldPath);
        refused.expectHeader().doesNotExist(HttpHeaders.LOCATION);
        assertThat(stable(problem(refused, HttpStatus.NOT_FOUND))).isEqualTo(unknown);
        host.get(session.accessToken(), teamPath(renamed, team))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    // B3b: a workspace that is not active answers like an unknown team, and its teams leave the list
    @Test
    void shouldAnswerNotFoundForATeamOfAWorkspaceThatIsNotActive() {
        var unknown =
                problem(host.get(session.accessToken(), teamPath(course, UUID.randomUUID())), HttpStatus.NOT_FOUND);

        assertHidden("SUSPENDED", unknown);

        jdbc.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", course.getId());
        host.get(session.accessToken(), teamPath(course, team))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        // A purged workspace keeps its status, so this comes last.
        assertHidden("PURGED", unknown);
    }

    private void assertHidden(String status, Map<String, Object> unknown) {
        jdbc.update("UPDATE workspace SET status = ? WHERE id = ?", status, course.getId());

        var refused = problem(host.get(session.accessToken(), teamPath(course, team)), HttpStatus.NOT_FOUND);
        assertThat(stable(refused)).as(status).isEqualTo(stable(unknown));
        assertThat(list(session)).as(status).isEmpty();
    }

    // A4: a host token is no credential at the MCP endpoint or at the MCP authorization routes
    @Test
    void shouldRefuseAHostTokenAtTheMcpDoors() {
        var mcp = new McpAuthorizationFlow(http, cookieName);
        mcp.callTool(session.accessToken(), course.getWorkspaceSlug(), """
                        {"jsonrpc": "2.0", "id": 1, "method": "tools/list"}
                        """)
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);

        String consent = "/mcp/oauth/requests/" + UUID.randomUUID();
        for (var door : List.of(
                Map.entry(HttpMethod.GET, consent),
                Map.entry(HttpMethod.PUT, consent + "/approval"),
                Map.entry(HttpMethod.DELETE, consent),
                Map.entry(HttpMethod.POST, "/mcp/oauth/token"))) {
            http.method(door.getKey())
                    .uri(door.getValue())
                    .headers(h -> h.setBearerAuth(session.accessToken()))
                    .exchange()
                    .expectStatus()
                    .isUnauthorized()
                    .expectBody(Void.class);
        }
    }

    // C12: an MCP client's refresh secret is nothing at the host's logout
    @Test
    void shouldKeepAnMcpSessionWhenItsSecretComesToTheHostLogout() {
        var mcp = new McpAuthorizationFlow(http, cookieName);
        Workspace administered = workspace();
        memberships.createMembership(administered, member, WorkspaceRole.ADMIN);
        McpAuthorizationFlow.Tokens client = mcp.connect(cookie, administered.getWorkspaceSlug());

        host.logout(client.refreshToken()).expectStatus().isNoContent().expectBody(Void.class);

        mcp.tokens(mcp.token(mcp.refreshForm(client.refreshToken())));
    }

    // B4, TEAM-PROOF 8b (1): revoking the session fails every host call at once
    @Test
    void shouldFailEveryHostCallAtOnceWhenTheSessionIsRevoked() {
        host.get(session.accessToken(), "/host/teams").expectStatus().isOk().expectBody(Void.class);
        host.get(session.accessToken(), teamPath(course, team))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        http.delete()
                .uri("/user/sessions/{id}", sessionId(session))
                .headers(h -> h.setBearerAuth(cookie))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        for (String uri : List.of("/host/teams", teamPath(course, team))) {
            var refused = problem(host.get(session.accessToken(), uri), HttpStatus.UNAUTHORIZED);
            assertThat(refused)
                    .as(uri)
                    .containsEntry("type", ProblemType.GRANT_INVALID.uri().toString());
        }
        problem(host.refresh(session.refreshToken()), HttpStatus.UNAUTHORIZED);
    }

    // B5, TEAM-PROOF 8b (2): leaving one team cuts that team and keeps the others and the session
    @Test
    void shouldCutAccessToALeftTeamAtOnceAndKeepTheOthers() {
        jdbc.update("UPDATE workspace SET team_mentor_enabled = TRUE WHERE id = ?", course.getId());
        UUID second = team(course, "Second", member);

        teamProjects.leave(course.getId(), team, member);

        var left = problem(host.get(session.accessToken(), teamPath(course, team)), HttpStatus.NOT_FOUND);
        assertThat(left).containsEntry("reason", "UNAVAILABLE");
        host.get(session.accessToken(), teamPath(course, second))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        assertThat(list(session)).extracting(HostTeamDTO::teamId).containsExactly(second);
        assertThat(revokedAt(sessionId(session))).isNull();
    }

    // B6: leaving the workspace cuts its teams; the teams of another workspace stay
    @Test
    void shouldCutAccessToTheTeamsOfALeftWorkspaceAndKeepTheTeamsOfAnother() {
        Workspace elsewhere = workspace(member);
        UUID other = team(elsewhere, "Elsewhere", member);

        memberships.leave(course.getId(), member);

        problem(host.get(session.accessToken(), teamPath(course, team)), HttpStatus.NOT_FOUND);
        host.get(session.accessToken(), teamPath(elsewhere, other))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        assertThat(revokedAt(sessionId(session))).isNull();
    }

    // B7: a blocked account fails at once, and the session stays ended after the unblock
    @Test
    void shouldKeepTheSessionEndedWhenTheAccountIsBlockedAndUnblocked() {
        long admin = McpAuthorizationFlow.accountId(host.signIn("host-admin"));

        accountService.adminSetStatus(member, Account.Status.BLOCKED, admin);

        host.get(session.accessToken(), "/host/teams")
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        accountService.adminSetStatus(member, Account.Status.ACTIVE, admin);
        host.get(session.accessToken(), "/host/teams")
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        host.get(session.accessToken(), teamPath(course, team))
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        assertThat(revokedAt(sessionId(session))).isNotNull();
    }

    // B8: a deleted account fails at once and holds no session row afterwards
    @Test
    void shouldFailAtOnceWhenTheAccountIsDeleted() {
        accountService.softDelete(member);

        host.get(session.accessToken(), "/host/teams")
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        host.get(session.accessToken(), teamPath(course, team))
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    // B4b (ADR 0175 rule 8): signing one editor out in Settings also refuses the person's approved pairing requests
    @Test
    void shouldRefuseAnApprovedPairingRequestWhenTheMemberSignsOneEditorOutInTheSettings() {
        var pairing = host.create();
        host.approval(cookie, pairing.pairingId(), pairing.userCode())
                .expectStatus()
                .isNoContent();

        http.delete()
                .uri("/user/sessions/{id}", sessionId(session))
                .headers(h -> h.setBearerAuth(cookie))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        problem(host.redeem(pairing.pairingId(), HostSessionClient.VERIFIER), HttpStatus.NOT_FOUND);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM host_pairing WHERE id = ?", Integer.class, pairing.pairingId()))
                .isZero();
    }

    // B4c: a retried revoke of a session that already ended changes nothing, so it keeps a newer approval
    @Test
    void shouldKeepAFreshApprovalWhenTheSameEditorSessionIsRevokedAgain() {
        revokeInTheSettings(sessionId(session));
        var replacement = host.create();
        host.approval(cookie, replacement.pairingId(), replacement.userCode())
                .expectStatus()
                .isNoContent();

        revokeInTheSettings(sessionId(session));

        host.redeem(replacement.pairingId(), HostSessionClient.VERIFIER)
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        // The retry leaves its own audit row, which says that the session had already ended.
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM auth_event WHERE event_type = 'JWT_REVOKED' AND account_id = ?"
                                + " AND details LIKE '%alreadyEnded%'",
                        Long.class, member))
                .isOne();
    }

    private void revokeInTheSettings(UUID sessionId) {
        http.delete()
                .uri("/user/sessions/{id}", sessionId)
                .headers(h -> h.setBearerAuth(cookie))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
    }

    // B9: sign out everywhere, and sign out the other sessions, end the host session
    @Test
    void shouldEndTheHostSessionWhenTheMemberSignsOutEverywhereOrOthers() {
        http.delete()
                .uri("/user/sessions")
                .headers(h -> h.setBearerAuth(cookie))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        host.get(session.accessToken(), "/host/teams")
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        assertThat(revokedAt(sessionId(session))).isNotNull();
    }

    // B10: an admin who revokes every session of the account ends the host session
    @Test
    void shouldEndTheHostSessionWhenAnAdminRevokesEverySession() {
        long admin = McpAuthorizationFlow.accountId(host.signIn("host-admin"));

        accountService.adminRevokeAllSessions(member, admin);

        host.get(session.accessToken(), "/host/teams")
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        assertThat(revokedAt(sessionId(session))).isNotNull();
    }

    // B11: an instance admin's host session has no admin rights: no way into a workspace, no recorded elevation
    @Test
    void shouldGiveAnInstanceAdminsHostSessionNoWayIntoAWorkspace() {
        String admin = host.signInAdmin("host-instance-admin");
        long adminId = McpAuthorizationFlow.accountId(admin);
        assertThat(McpAuthorizationFlow.payload(admin).path("roles").toString()).contains("app_admin");
        HostSessionDTO adminSession = host.pair(admin);
        var unknown = unknownTeam();

        var refused = problem(host.get(adminSession.accessToken(), teamPath(course, team)), HttpStatus.NOT_FOUND);

        assertThat(stable(refused)).isEqualTo(unknown);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM auth_event WHERE event_type = 'WORKSPACE_ELEVATION' AND account_id = ?",
                        Long.class,
                        adminId))
                .isZero();
    }

    // The list and the team's read agree: a workspace without the team mentor answers its team like an unknown team
    @Test
    void shouldAnswerTheReadOfATeamOfAWorkspaceWithoutTheTeamMentorLikeAnUnknownTeam() {
        var unknown = unknownTeam();
        jdbc.update("UPDATE workspace SET team_mentor_enabled = FALSE WHERE id = ?", course.getId());

        var refused = problem(host.get(session.accessToken(), teamPath(course, team)), HttpStatus.NOT_FOUND);

        assertThat(stable(refused)).isEqualTo(unknown);
    }

    // ... and leaves that team out of the list, beside a team of a workspace with the team mentor on
    @Test
    void shouldLeaveATeamOfAWorkspaceWithoutTheTeamMentorOutOfTheList() {
        Workspace off = workspace(member);
        jdbc.update("UPDATE workspace SET team_mentor_enabled = FALSE WHERE id = ?", off.getId());
        team(off, "Mentor off", member);

        assertThat(list(session))
                .containsExactly(
                        new HostTeamDTO(team, "Cup return", course.getWorkspaceSlug(), course.getDisplayName()));
    }

    // ... and so do both review routes, the read of a review and the request of one
    @Test
    void shouldAnswerBothReviewRoutesOfATeamOfAWorkspaceWithoutTheTeamMentorLikeAnUnknownTeam() {
        var unknown = unknownTeam();
        jdbc.update("UPDATE workspace SET team_mentor_enabled = FALSE WHERE id = ?", course.getId());

        var reading = problem(
                host.get(session.accessToken(), teamPath(course, team) + "/reviews/" + UUID.randomUUID()),
                HttpStatus.NOT_FOUND);
        var asking = problem(
                http.post()
                        .uri(teamPath(course, team) + "/reviews")
                        .headers(h -> h.setBearerAuth(session.accessToken()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(Map.of("versionId", UUID.randomUUID()))
                        .exchange(),
                HttpStatus.NOT_FOUND);

        assertThat(stable(reading)).isEqualTo(unknown);
        assertThat(stable(asking)).isEqualTo(unknown);
    }

    // E1: the session list shows the host session with its kind, label and scopes; a web session has no scopes
    @Test
    void shouldListTheHostSessionWithItsDeviceLabelAndScopesInTheSettings() {
        var sessions = Objects.requireNonNull(http.get()
                .uri("/user/sessions")
                .headers(h -> h.setBearerAuth(cookie))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<Map<String, Object>>>() {})
                .returnResult()
                .getResponseBody());

        assertThat(sessions)
                .filteredOn(entry -> "FIGMA_PLUGIN".equals(entry.get("client")))
                .singleElement()
                .satisfies(entry -> {
                    assertThat(entry)
                            .containsEntry("sessionId", sessionId(session).toString());
                    assertThat(entry).containsEntry("deviceLabel", "Ada's Figma");
                    assertThat(entry).containsEntry("current", false);
                    assertThat(entry.get("scopes"))
                            .isEqualTo(Arrays.stream(HostScope.values())
                                    .map(HostScope::value)
                                    .toList());
                });
        assertThat(sessions)
                .filteredOn(entry -> "WEB".equals(entry.get("client")))
                .allSatisfy(entry -> assertThat((List<?>) entry.get("scopes")).isEmpty());
    }

    private static String teamPath(Workspace workspace, Object teamId) {
        return "/workspaces/" + workspace.getWorkspaceSlug() + "/host/teams/" + teamId;
    }

    /** What the host API answers for a team that does not exist, without the per-request members. */
    private Map<String, @Nullable Object> unknownTeam() {
        return stable(
                problem(host.get(session.accessToken(), teamPath(course, UUID.randomUUID())), HttpStatus.NOT_FOUND));
    }

    private List<HostTeamDTO> list(HostSessionDTO from) {
        return Objects.requireNonNull(host.get(from.accessToken(), "/host/teams")
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<HostTeamDTO>>() {})
                .returnResult()
                .getResponseBody());
    }

    private UUID sessionId(HostSessionDTO tokens) {
        return UUID.fromString(
                McpAuthorizationFlow.payload(tokens.accessToken()).path("sid").asString());
    }

    private @Nullable Object revokedAt(UUID sessionId) {
        return jdbc.queryForMap("SELECT revoked_at FROM client_session WHERE id = ?", sessionId)
                .get("revoked_at");
    }

    /** A workspace where the member is a member. */
    private Workspace workspace(long... accounts) {
        var workspace = WorkspaceTestFixtures.saveWithSettings(
                workspaces,
                jdbc,
                WorkspaceTestFixtures.activeWorkspace(
                        "host-" + UUID.randomUUID().toString().substring(0, 8)));
        // A team's read lists its items, which a workspace without the team mentor refuses as an unknown team.
        jdbc.update("UPDATE workspace SET team_mentor_enabled = TRUE WHERE id = ?", workspace.getId());
        for (long account : accounts) {
            memberships.createMembership(workspace, account, WorkspaceRole.MEMBER);
        }
        return workspace;
    }

    private UUID team(Workspace workspace, String name, long... members) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, ?, now())",
                id,
                workspace.getId(),
                name);
        for (long account : members) {
            jdbc.update(
                    "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                            + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                    workspace.getId(),
                    id,
                    account);
        }
        return id;
    }
}
