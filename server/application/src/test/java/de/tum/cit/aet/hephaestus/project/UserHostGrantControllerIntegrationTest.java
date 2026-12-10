package de.tum.cit.aet.hephaestus.project;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.core.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.core.web.RequestReference;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.node.ObjectNode;

class UserHostGrantControllerIntegrationTest extends RealAuthIntegrationTest {

    private static final String GRANTS = "/user/host-grants";
    private static final String GRANT = GRANTS + "/{grantId}";
    private static final String TEAM_NAME = "Cup return";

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
    private AuthProperties auth;

    @Autowired
    private HephaestusJwtIssuer jwtIssuer;

    private long owner;
    private long otherAccount;
    private Team team;
    private Instant now;
    private String session;

    @BeforeEach
    void setUp() {
        owner = account("Owner");
        otherAccount = account("Classmate");
        team = team(owner, otherAccount);
        now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        session = auth.cookieName() + "="
                + jwtIssuer
                        .issue(owner, TokenConstraints.session(null, now), null)
                        .value();
    }

    @Test
    void shouldListOnlyTheAccountsOpenGrantsAcrossWorkspacesNewestFirst() {
        Team otherTeam = team(owner);
        Grant older = grant(team, owner, HostKind.FIGJAM, now.minusSeconds(120), now.plusSeconds(60));
        Grant newer = grant(otherTeam, owner, HostKind.FIGMA_DESIGN, now.minusSeconds(60), now.plusSeconds(120));
        Grant revoked = openGrant(owner);
        markRevoked(revoked.id());
        grant(team, owner, HostKind.APOLLON, now.minusSeconds(120), now.minusSeconds(60));
        openGrant(otherAccount);
        Team removedTeam = team(owner);
        grant(removedTeam, owner, HostKind.FIGJAM, now.minusSeconds(30), now.plusSeconds(60));
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", removedTeam.id());

        http.get()
                .uri(GRANTS)
                .header(HttpHeaders.COOKIE, session)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .json(
                        "[%s,%s]"
                                .formatted(
                                        grantJson(
                                                newer,
                                                otherTeam,
                                                HostKind.FIGMA_DESIGN,
                                                now.minusSeconds(60),
                                                now.plusSeconds(120)),
                                        grantJson(
                                                older,
                                                team,
                                                HostKind.FIGJAM,
                                                now.minusSeconds(120),
                                                now.plusSeconds(60))),
                        JsonCompareMode.STRICT);
    }

    @Test
    void shouldRevokeTheAccountsOpenGrantAndRefuseItsNextHostRequest() {
        Grant grant = openGrant(owner);
        Grant kept = openGrant(owner);
        deleteWithSession(grant.id(), TestAuthUtils.fetchCsrfToken(http))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(revokedAt(grant.id())).isNotNull();
        assertThat(revokedAt(kept.id())).isNull();
        http.delete()
                .uri("/host/grant")
                .headers(headers -> headers.setBearerAuth(grant.token()))
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.GRANT_INVALID.uri().toString());
    }

    @Test
    void shouldGiveTheSameNotFoundResponseForAnUnknownOtherAccountsRevokedOrExpiredGrant() {
        Grant other = openGrant(otherAccount);
        Grant revoked = openGrant(owner);
        Grant expired = grant(team, owner, HostKind.FIGJAM, now.minusSeconds(120), now.minusSeconds(60));
        markRevoked(revoked.id());
        var revokedBefore = revokedAt(revoked.id());
        String csrf = TestAuthUtils.fetchCsrfToken(http);
        ObjectNode unknown = unavailable(UUID.randomUUID(), csrf);

        for (Grant grant : new Grant[] {other, revoked, expired}) {
            assertThat(unavailable(grant.id(), csrf)).isEqualTo(unknown);
        }
        assertThat(revokedAt(other.id())).isNull();
        assertThat(revokedAt(expired.id())).isNull();
        assertThat(revokedAt(revoked.id())).isEqualTo(revokedBefore);
    }

    @Test
    void shouldRefuseBothRoutesWithoutAnAccountSession() {
        Grant grant = openGrant(owner);
        http.get().uri(GRANTS).exchange().expectStatus().isUnauthorized().expectBody(Void.class);
        http.delete()
                .uri(GRANT, grant.id())
                .headers(TestAuthUtils.withCsrf(TestAuthUtils.fetchCsrfToken(http)))
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        assertThat(revokedAt(grant.id())).isNull();
    }

    @Test
    void shouldRefuseRevocationWithoutCsrf() {
        Grant grant = openGrant(owner);
        http.delete()
                .uri(GRANT, grant.id())
                .header(HttpHeaders.COOKIE, session)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.CSRF_TOKEN_REJECTED.uri().toString());
        assertThat(revokedAt(grant.id())).isNull();
    }

    @Test
    void shouldRefuseBothRoutesWithOnlyAHostBearerGrant() {
        Grant grant = openGrant(owner);
        http.get()
                .uri(GRANTS)
                .headers(headers -> headers.setBearerAuth(grant.token()))
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        http.delete()
                .uri(GRANT, grant.id())
                .headers(headers -> headers.setBearerAuth(grant.token()))
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        assertThat(revokedAt(grant.id())).isNull();
    }

    private ObjectNode unavailable(UUID grantId, String csrf) {
        var response = deleteWithSession(grantId, csrf)
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody(ObjectNode.class)
                .returnResult();
        ObjectNode body = Objects.requireNonNull(response.getResponseBody());
        assertThat(body.path("type").asString())
                .isEqualTo(ProblemType.GRANT_UNAVAILABLE.uri().toString());
        body.remove(RequestReference.PROPERTY);
        return body;
    }

    private WebTestClient.RequestHeadersSpec<?> deleteWithSession(UUID grantId, String csrf) {
        return http.delete()
                .uri(GRANT, grantId)
                .header(HttpHeaders.COOKIE, session + "; __Host-XSRF-TOKEN=" + csrf)
                .header("X-XSRF-TOKEN", csrf);
    }

    private long account(String name) {
        return Objects.requireNonNull(accounts.save(AccountFixtures.withStatus(name, Account.Status.ACTIVE))
                .getId());
    }

    private Team team(long... members) {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("course-" + UUID.randomUUID()));
        long workspaceId = Objects.requireNonNull(workspace.getId());
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, ?, now())",
                id,
                workspaceId,
                TEAM_NAME);
        for (long member : members) {
            memberships.createMembership(workspace, member, WorkspaceRole.MEMBER);
            jdbc.update("""
                INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)
                VALUES (?, ?, ?, ?, now())
                """, UUID.randomUUID(), workspaceId, id, member);
        }
        return new Team(id, workspace);
    }

    private Grant openGrant(long account) {
        return grant(team, account, HostKind.FIGJAM, now.minusSeconds(60), now.plusSeconds(60));
    }

    private Grant grant(Team project, long account, HostKind kind, Instant issuedAt, Instant expiresAt) {
        var grant = new Grant(UUID.randomUUID(), UUID.randomUUID() + "." + UUID.randomUUID());
        jdbc.update(
                """
                INSERT INTO host_grant(id, workspace_id, team_id, account_id, host_kind, token_hash, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                grant.id(),
                project.workspace().getId(),
                project.id(),
                account,
                kind.name(),
                HostGrantAuthenticator.hash(grant.token()),
                Timestamp.from(issuedAt),
                Timestamp.from(expiresAt));
        return grant;
    }

    private void markRevoked(UUID id) {
        jdbc.update("UPDATE host_grant SET revoked_at = ? WHERE id = ?", Timestamp.from(now), id);
    }

    private @Nullable Timestamp revokedAt(UUID id) {
        return jdbc.queryForObject("SELECT revoked_at FROM host_grant WHERE id = ?", Timestamp.class, id);
    }

    private static String grantJson(Grant grant, Team team, HostKind kind, Instant issuedAt, Instant expiresAt) {
        return """
                {"grantId":"%s","hostKind":"%s","team":{"id":"%s","name":"%s"},
                 "workspace":{"slug":"%s","name":"%s"},"issuedAt":"%s","expiresAt":"%s"}
                """.formatted(
                        grant.id(),
                        kind,
                        team.id(),
                        TEAM_NAME,
                        team.workspace().getWorkspaceSlug(),
                        team.workspace().getDisplayName(),
                        issuedAt,
                        expiresAt);
    }

    private record Team(UUID id, Workspace workspace) {}

    private record Grant(UUID id, String token) {}
}
