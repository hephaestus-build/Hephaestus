package de.tum.cit.aet.hephaestus.project;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.AccountService;
import de.tum.cit.aet.hephaestus.core.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.core.auth.AuthSessionService;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.core.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.core.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * The host chain (ADR 0166 rules 1, 5 and 7), case table A of H1c: one test for each row, over real HTTP. Grants are
 * written with SQL, because pairing is a later unit; the stored hash is the one the authenticator computes.
 */
class HostGrantAuthenticationIntegrationTest extends RealAuthIntegrationTest {

    private static final String DISCONNECT = "/host/grant";

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private AuthSessionService sessions;

    @Autowired
    private AccountService accountService;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private HephaestusJwtIssuer jwtIssuer;

    @Autowired
    private AuthProperties auth;

    private Workspace course;
    private long student;
    private long classmate;
    private UUID team;

    @BeforeEach
    void setUp() {
        course = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "course-" + UUID.randomUUID().toString().substring(0, 8)));
        student = account();
        classmate = account();
        memberships.createMembership(course, student, WorkspaceRole.MEMBER);
        memberships.createMembership(course, classmate, WorkspaceRole.MEMBER);
        team = team(student, classmate);
    }

    // A1
    @Test
    void shouldRefuseAHostRouteWithoutAGrant() {
        var problem = refused(http.delete().uri(DISCONNECT), HttpStatus.UNAUTHORIZED);

        assertThat(problem)
                .containsEntry("type", ProblemType.GRANT_INVALID.uri().toString());
    }

    // A2, A1: one body for every 401
    @Test
    void shouldRefuseAnUnknownGrantWithTheSameBodyAsAMissingOne() {
        var missing = refused(http.delete().uri(DISCONNECT), HttpStatus.UNAUTHORIZED);
        var unknown = refused(bearer("not-a-grant"), HttpStatus.UNAUTHORIZED);

        assertThat(stable(unknown)).isEqualTo(stable(missing));
    }

    // A3
    @Test
    void shouldRefuseARevokedGrant() {
        String token = grant(student, "now() + interval '60 minutes'");
        jdbc.update("UPDATE host_grant SET revoked_at = now() WHERE account_id = ?", student);

        assertThat(refused(bearer(token), HttpStatus.UNAUTHORIZED))
                .containsEntry("type", ProblemType.GRANT_INVALID.uri().toString());
    }

    // A4
    @Test
    void shouldRefuseAnExpiredGrant() {
        String token = grant(student, "now() - interval '1 second'");

        assertThat(refused(bearer(token), HttpStatus.UNAUTHORIZED))
                .containsEntry("type", ProblemType.GRANT_INVALID.uri().toString());
    }

    // A5: the status is set with SQL, so no revocation hook ends the grant first and only the request check refuses it
    @Test
    void shouldRefuseTheGrantOfAnAccountThatIsNotActive() {
        String token = grant(student, "now() + interval '60 minutes'");
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", student);

        assertThat(refused(bearer(token), HttpStatus.UNAUTHORIZED))
                .containsEntry("type", ProblemType.GRANT_INVALID.uri().toString());
        assertThat(openGrants(student)).isOne();
    }

    // A6
    @Test
    void shouldAnswerLikeAnUnknownTeamWhenTheTeamWasRemoved() {
        String token = grant(student, "now() + interval '60 minutes'");
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", team);

        var problem = refused(bearer(token), HttpStatus.NOT_FOUND);

        assertThat(problem)
                .containsEntry("reason", "UNAVAILABLE")
                .containsEntry("detail", "This team project does not exist.");
    }

    // A7, A23: leaving the workspace ends its team memberships, and the grant with them
    @Test
    void shouldRefuseTheGrantOfAMemberWhoLeftTheWorkspace() {
        String token = grant(student, "now() + interval '60 minutes'");

        leaveWithSession(student, "/workspaces/{slug}/members/me", course.getWorkspaceSlug());

        assertGrantDeleted(token);
    }

    // A8: leaving the team deletes the member row, and the grant with it
    @Test
    void shouldRefuseTheGrantOfAMemberWhoLeftTheTeam() {
        String token = grant(student, "now() + interval '60 minutes'");
        new TeamProjectRows(jdbc).teamMentoring(id(course), true);

        leaveWithSession(
                student, "/workspaces/{slug}/team-projects/{teamId}/members/me", course.getWorkspaceSlug(), team);

        assertGrantDeleted(token);
    }

    // A8: a workspace admin's removal ends the same membership
    @Test
    void shouldRefuseTheGrantOfAMemberRemovedFromTheTeam() {
        String token = grant(student, "now() + interval '60 minutes'");
        new TeamProjectRows(jdbc).teamMentoring(id(course), true);
        long admin = account();
        memberships.createMembership(course, admin, WorkspaceRole.ADMIN);

        leaveWithSession(
                admin,
                "/workspaces/{slug}/admin/team-projects/{teamId}/members/{accountId}",
                course.getWorkspaceSlug(),
                team,
                student);

        assertGrantDeleted(token);
    }

    // A17
    @Test
    void shouldRefuseTheGrantAfterTheAccountSignsOutEverywhere() {
        String token = grant(student, "now() + interval '60 minutes'");

        sessions.revokeAllExcept(student, UUID.randomUUID(), null);

        assertEnded(token, student);
    }

    // A18: signing out the other sessions keeps the caller's own session, and still ends every grant
    @Test
    void shouldRefuseTheGrantAfterTheAccountSignsOutItsOtherSessions() {
        String token = grant(student, "now() + interval '60 minutes'");

        sessions.revokeAllExcept(student, UUID.randomUUID(), UUID.randomUUID());

        assertEnded(token, student);
    }

    // A19: an unblock does not bring the ended grant back
    @Test
    void shouldKeepRefusingTheGrantOfABlockedAccountAfterItsUnblock() {
        String token = grant(student, "now() + interval '60 minutes'");
        long admin = account();

        accountService.adminSetStatus(student, Account.Status.BLOCKED, admin);
        accountService.adminSetStatus(student, Account.Status.ACTIVE, admin);

        assertEnded(token, student);
    }

    // A20
    @Test
    void shouldRefuseTheGrantAfterAnAdminRevokesAllSessions() {
        String token = grant(student, "now() + interval '60 minutes'");

        accountService.adminRevokeAllSessions(student, account());

        assertEnded(token, student);
    }

    // A21
    @Test
    void shouldRefuseTheGrantOfADemotedAdmin() {
        long admin = account();
        accountService.adminSetRole(admin, "APP_ADMIN", admin);
        accountService.adminSetRole(student, "APP_ADMIN", admin);
        String token = grant(student, "now() + interval '60 minutes'");

        accountService.adminSetRole(student, "USER", admin);

        assertEnded(token, student);
    }

    // A22
    @Test
    void shouldRefuseTheGrantOfAnAccountThatIsDeleted() {
        String token = grant(student, "now() + interval '60 minutes'");

        accountService.softDelete(student);

        assertEnded(token, student);
    }

    // A22: erasure deletes the grant row
    @Test
    void shouldRefuseTheGrantOfAnErasedAccount() {
        String token = grant(student, "now() + interval '60 minutes'");

        personData.eraseForAccount(student);

        assertEnded(token, student);
    }

    // A9: refused before the grant is read, so even a standing grant does not pass and stays open
    @Test
    void shouldRefuseAHostRequestThatCarriesTheSessionCookie() {
        String token = grant(student, "now() + interval '60 minutes'");

        var problem = refused(bearer(token).cookie(auth.cookieName(), sessionToken(student)), HttpStatus.BAD_REQUEST);

        assertThat(problem)
                .containsEntry("type", ProblemType.SESSION_REFUSED.uri().toString());
        assertThat(openGrants(student)).isOne();
    }

    // A9, preflight: CORS ends a preflight itself, so the refusal runs before it
    @Test
    void shouldRefuseAHostPreflightThatCarriesTheSessionCookie() {
        var problem = refused(
                http.options()
                        .uri(DISCONNECT)
                        .header(HttpHeaders.ORIGIN, "https://example.org")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "DELETE")
                        .cookie(auth.cookieName(), sessionToken(student)),
                HttpStatus.BAD_REQUEST);

        assertThat(problem)
                .containsEntry("type", ProblemType.SESSION_REFUSED.uri().toString());
    }

    // A10
    @Test
    void shouldRefuseAnAccountTokenAsTheHostBearer() {
        grant(student, "now() + interval '60 minutes'");

        assertThat(refused(bearer(sessionToken(student)), HttpStatus.UNAUTHORIZED))
                .containsEntry("type", ProblemType.GRANT_INVALID.uri().toString());
        assertThat(openGrants(student)).isOne();
    }

    // A11: the app chain's decoder reads only its own tokens; the account token is the positive control
    @Test
    void shouldRefuseATeamGrantOnAnAppRoute() {
        String token = grant(student, "now() + interval '60 minutes'");

        http.get()
                .uri("/user/personal-goal")
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isUnauthorized();
        http.get()
                .uri("/user/personal-goal")
                .headers(h -> h.setBearerAuth(sessionToken(student)))
                .exchange()
                .expectStatus()
                .value(status -> assertThat(status).isNotEqualTo(HttpStatus.UNAUTHORIZED.value()));
    }

    // A12
    @Test
    void shouldAdmitAPreflightFromAnyOriginWithoutCredentials() {
        for (String origin : new String[] {"null", "https://example.org"}) {
            http.options()
                    .uri(DISCONNECT)
                    .header(HttpHeaders.ORIGIN, origin)
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "DELETE")
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization")
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
                    .expectHeader()
                    .doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS);
        }
    }

    // A12: a refusal keeps the CORS headers, so a host on any origin can read the problem
    @Test
    void shouldKeepTheCorsHeadersOnARefusedHostRequest() {
        http.delete()
                .uri(DISCONNECT)
                .header(HttpHeaders.ORIGIN, "null")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectHeader()
                .valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
                .expectHeader()
                .valueEquals(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, HttpHeaders.RETRY_AFTER);
    }

    // A15: a plain OPTIONS without a grant is refused like any other request
    @Test
    void shouldRefuseAPlainOptionsRequestWithoutAGrant() {
        assertThat(refused(http.options().uri(DISCONNECT), HttpStatus.UNAUTHORIZED))
                .containsEntry("type", ProblemType.GRANT_INVALID.uri().toString());
    }

    // A12, reverse: the app's own CORS rule still admits no origin it does not list
    @Test
    void shouldNotAdmitAnAppRoutePreflightFromAnUnlistedOrigin() {
        http.options()
                .uri("/user/personal-goal")
                .header(HttpHeaders.ORIGIN, "null")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                .exchange()
                .expectHeader()
                .doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
    }

    // A14, A16: the handler's principal is this grant, so only this grant ends
    @Test
    void shouldEndOnlyTheGrantThatTheHostDisconnects() {
        String token = grant(student, "now() + interval '60 minutes'");
        String classmatesToken = grant(classmate, "now() + interval '60 minutes'");

        bearer(token).exchange().expectStatus().isNoContent();

        assertThat(openGrants(student)).isZero();
        assertThat(openGrants(classmate)).isOne();
        assertThat(refused(bearer(token), HttpStatus.UNAUTHORIZED))
                .containsEntry("type", ProblemType.GRANT_INVALID.uri().toString());
        bearer(classmatesToken).exchange().expectStatus().isNoContent();
    }

    // A15
    @Test
    void shouldAnswerNotFoundForAnUnknownHostRouteWithAStandingGrant() {
        String token = grant(student, "now() + interval '60 minutes'");

        http.get()
                .uri("/host/no-such-route")
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isNotFound();
    }

    /** The grant no longer passes, and no open grant of the account is left. */
    private void assertEnded(String token, long account) {
        assertThat(refused(bearer(token), HttpStatus.UNAUTHORIZED))
                .containsEntry("type", ProblemType.GRANT_INVALID.uri().toString());
        assertThat(openGrants(account)).isZero();
    }

    private void assertGrantDeleted(String token) {
        assertThat(refused(bearer(token), HttpStatus.UNAUTHORIZED))
                .containsEntry("type", ProblemType.GRANT_INVALID.uri().toString());
        assertThat(jdbc.queryForList(
                        "SELECT id FROM host_grant WHERE token_hash = ?",
                        UUID.class,
                        HostGrantAuthenticator.hash(token)))
                .isEmpty();
    }

    private void leaveWithSession(long account, String path, Object... variables) {
        String csrf = TestAuthUtils.fetchCsrfToken(http);
        http.delete()
                .uri(path, variables)
                .header(
                        HttpHeaders.COOKIE,
                        auth.cookieName() + "=" + sessionToken(account) + "; __Host-XSRF-TOKEN=" + csrf)
                .header("X-XSRF-TOKEN", csrf)
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
    }

    private String sessionToken(long account) {
        return jwtIssuer
                .issue(account, TokenConstraints.session(null, Instant.now()), null)
                .value();
    }

    private WebTestClient.RequestHeadersSpec<?> bearer(String token) {
        return http.delete().uri(DISCONNECT).headers(h -> h.setBearerAuth(token));
    }

    private Map<String, Object> refused(WebTestClient.RequestHeadersSpec<?> request, HttpStatus status) {
        var body = request.exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(body);
    }

    /** The problem without the per-request reference, which differs by design. */
    private static Map<String, Object> stable(Map<String, Object> problem) {
        return Map.of(
                "status", problem.get("status"),
                "detail", problem.get("detail"),
                "type", String.valueOf(problem.get("type")),
                "title", String.valueOf(problem.get("title")));
    }

    private String grant(long account, String expiresAt) {
        String token = UUID.randomUUID() + "." + UUID.randomUUID();
        jdbc.update(
                "INSERT INTO host_grant(id, workspace_id, team_id, account_id, host_kind, token_hash, created_at,"
                        + " expires_at) VALUES (?, ?, ?, ?, 'FIGJAM', ?, now(), " + expiresAt + ")",
                UUID.randomUUID(),
                id(course),
                team,
                account,
                HostGrantAuthenticator.hash(token));
        return token;
    }

    private UUID team(long... accountIds) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cup return', now())",
                id,
                id(course));
        for (long account : accountIds) {
            jdbc.update(
                    "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                            + " VALUES (?, ?, ?, ?, now())",
                    UUID.randomUUID(),
                    id(course),
                    id,
                    account);
        }
        return id;
    }

    private long account() {
        return Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
    }

    private long openGrants(long account) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM host_grant WHERE account_id = ? AND revoked_at IS NULL", Long.class, account));
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }
}
