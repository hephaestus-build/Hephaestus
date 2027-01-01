package de.tum.cit.aet.hephaestus.organizations.workspaces.host;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.host.HostSessionClient.problem;
import static de.tum.cit.aet.hephaestus.organizations.workspaces.host.HostSessionClient.stable;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.HostScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto.HostSessionDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto.HostWorkspaceDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * An editor host's session at the host API (ADR 0175 rules 1, 2, 5 and 7): the credential separation both ways, rule 5
 * at every call, and the end of a session by revocation or by leaving. Case table sections A and B, E2.
 */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
class HostClientSessionIntegrationTest extends RealAuthIntegrationTest {

    /** A key that no board has: its list of reviews is empty for a member. */
    private static final UUID BOARD_KEY = UUID.randomUUID();

    @Autowired
    private WebTestClient http;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private WorkspaceService workspaceService;

    @Autowired
    private AccountService accountService;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private HostSessionClient host;
    private String cookie;
    private long member;
    private Workspace course;
    private HostSessionDTO session;

    @BeforeEach
    void setUp() {
        host = new HostSessionClient(http, cookieName);
        cookie = host.signIn("host-member");
        member = McpAuthorizationFlow.accountId(cookie);
        course = workspace(member);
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

        var none = problem(host.get(null, "/host/workspaces"), HttpStatus.UNAUTHORIZED);
        var garbage = problem(host.get("not.a.token", "/host/workspaces"), HttpStatus.UNAUTHORIZED);
        var ended = problem(host.get(expired.accessToken(), "/host/workspaces"), HttpStatus.UNAUTHORIZED);

        assertThat(none).containsEntry("type", ProblemType.GRANT_INVALID.uri().toString());
        assertThat(stable(garbage)).isEqualTo(stable(none));
        assertThat(stable(ended)).isEqualTo(stable(none));
        for (String bearer : Arrays.asList(null, "not.a.token", expired.accessToken())) {
            assertThat(stable(problem(host.get(bearer, reviewsPath(course)), HttpStatus.UNAUTHORIZED)))
                    .isEqualTo(stable(none));
        }
        host.get(session.accessToken(), "/host/workspaces")
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    // A2: the account's own web session is no credential of the host API
    @Test
    void shouldRefuseAnAccountSessionTokenAtTheHostApi() {
        host.get(cookie, "/host/workspaces").expectStatus().isUnauthorized().expectBody(Void.class);
        host.get(cookie, reviewsPath(course)).expectStatus().isUnauthorized().expectBody(Void.class);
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
        for (String uri : List.of("/host/workspaces", reviewsPath(course))) {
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
        assertThat(problem(host.get(token, "/host/nothing"), HttpStatus.FORBIDDEN))
                .containsEntry("status", 403);
    }

    // A8: a workspace host path that is no route answers like an unknown workspace.
    @Test
    void shouldAnswerNotFoundForAPathBelowAWorkspaceHostThatIsNoRoute() {
        var unknown = unknownWorkspace();
        String workspace = "/workspaces/" + course.getWorkspaceSlug() + "/host";
        for (String uri : List.of(
                workspace,
                workspace + "/nothing",
                workspace + "/boards/" + BOARD_KEY,
                reviewsPath(course) + "/x/nothing")) {
            assertThat(stable(problem(host.get(session.accessToken(), uri), HttpStatus.NOT_FOUND)))
                    .as(uri)
                    .isEqualTo(unknown);
            host.get(null, uri).expectStatus().isUnauthorized().expectBody(Void.class);
        }
    }

    // A9: a preflight from a plugin origin is allowed without credentials, and the plugin may read Retry-After
    @Test
    void shouldAnswerAPreflightFromAnyOriginWithoutCredentials() {
        for (String uri : List.of("/host/workspaces", reviewsPath(course))) {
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

    // B3: a workspace the member is not in, an unknown slug and a non-slug: one body
    @Test
    void shouldAnswerOneNotFoundForEveryWorkspaceThatIsNotTheMembers() {
        Workspace theirs = workspace(McpAuthorizationFlow.accountId(host.signIn("host-other")));
        var unknown = unknownWorkspace();

        assertThat(unknown).containsEntry("reason", "UNAVAILABLE");
        for (String uri :
                List.of(reviewsPath(theirs), "/workspaces/Not_A_Slug/host/boards/" + BOARD_KEY + "/reviews")) {
            assertThat(stable(problem(host.get(session.accessToken(), uri), HttpStatus.NOT_FOUND)))
                    .as(uri)
                    .isEqualTo(unknown);
        }
    }

    // B3d: an old slug answers like an unknown workspace, never with the redirect to the new one
    @Test
    void shouldAnswerNotFoundWithoutARedirectForAnOldSlugOfTheWorkspace() {
        String oldPath = reviewsPath(course);
        Workspace renamed = workspaceService.renameSlug(
                course.getId(), "host-" + UUID.randomUUID().toString().substring(0, 8));
        var unknown = unknownWorkspace();

        var refused = host.get(session.accessToken(), oldPath);
        refused.expectHeader().doesNotExist(HttpHeaders.LOCATION);
        assertThat(stable(problem(refused, HttpStatus.NOT_FOUND))).isEqualTo(unknown);
        host.get(session.accessToken(), reviewsPath(renamed))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    // B3b: a workspace that is not active answers like an unknown one, and leaves the list
    @Test
    void shouldAnswerNotFoundForAWorkspaceThatIsNotActive() {
        var unknown = unknownWorkspace();

        assertHidden("SUSPENDED", unknown);

        jdbc.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", course.getId());
        host.get(session.accessToken(), reviewsPath(course))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        // A purged workspace keeps its status, so this comes last.
        assertHidden("PURGED", unknown);
    }

    private void assertHidden(String status, Map<String, @Nullable Object> unknown) {
        jdbc.update("UPDATE workspace SET status = ? WHERE id = ?", status, course.getId());

        var refused = problem(host.get(session.accessToken(), reviewsPath(course)), HttpStatus.NOT_FOUND);
        assertThat(stable(refused)).as(status).isEqualTo(unknown);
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

    // B4: revoking the session fails every host call at once
    @Test
    void shouldFailEveryHostCallAtOnceWhenTheSessionIsRevoked() {
        host.get(session.accessToken(), "/host/workspaces")
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        host.get(session.accessToken(), reviewsPath(course))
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

        for (String uri : List.of("/host/workspaces", reviewsPath(course))) {
            var refused = problem(host.get(session.accessToken(), uri), HttpStatus.UNAUTHORIZED);
            assertThat(refused)
                    .as(uri)
                    .containsEntry("type", ProblemType.GRANT_INVALID.uri().toString());
        }
        problem(host.refresh(session.refreshToken()), HttpStatus.UNAUTHORIZED);
    }

    // B6: leaving a workspace cuts it; another workspace stays
    @Test
    void shouldCutAccessToALeftWorkspaceAndKeepAnother() {
        Workspace elsewhere = workspace(member);

        memberships.leave(course.getId(), member);

        problem(host.get(session.accessToken(), reviewsPath(course)), HttpStatus.NOT_FOUND);
        host.get(session.accessToken(), reviewsPath(elsewhere))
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

        host.get(session.accessToken(), "/host/workspaces")
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        accountService.adminSetStatus(member, Account.Status.ACTIVE, admin);
        host.get(session.accessToken(), "/host/workspaces")
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        host.get(session.accessToken(), reviewsPath(course))
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        assertThat(revokedAt(sessionId(session))).isNotNull();
    }

    // B8: a deleted account fails at once and holds no session row afterwards
    @Test
    void shouldFailAtOnceWhenTheAccountIsDeleted() {
        accountService.softDelete(member);

        host.get(session.accessToken(), "/host/workspaces")
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        host.get(session.accessToken(), reviewsPath(course))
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

        host.get(session.accessToken(), "/host/workspaces")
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

        host.get(session.accessToken(), "/host/workspaces")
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
        var unknown = unknownWorkspace();

        var refused = problem(host.get(adminSession.accessToken(), reviewsPath(course)), HttpStatus.NOT_FOUND);

        assertThat(stable(refused)).isEqualTo(unknown);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM auth_event WHERE event_type = 'WORKSPACE_ELEVATION' AND account_id = ?",
                        Long.class,
                        adminId))
                .isZero();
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

    private static String reviewsPath(Workspace workspace) {
        return "/workspaces/" + workspace.getWorkspaceSlug() + "/host/boards/" + BOARD_KEY + "/reviews";
    }

    /** What the host API answers for a workspace that does not exist, without the per-request members. */
    private Map<String, @Nullable Object> unknownWorkspace() {
        return stable(problem(
                host.get(session.accessToken(), "/workspaces/no-such-workspace/host/boards/" + BOARD_KEY + "/reviews"),
                HttpStatus.NOT_FOUND));
    }

    private List<HostWorkspaceDTO> list(HostSessionDTO from) {
        return Objects.requireNonNull(host.get(from.accessToken(), "/host/workspaces")
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<HostWorkspaceDTO>>() {})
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
                fixtureSql,
                WorkspaceTestFixtures.activeWorkspace(
                        "host-" + UUID.randomUUID().toString().substring(0, 8)));
        for (long account : accounts) {
            memberships.createMembership(workspace, account, WorkspaceRole.MEMBER);
        }
        return workspace;
    }
}
