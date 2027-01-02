package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.audit.ConnectionAuditRows;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRows;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WaitingConnectionReads;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Replacing the token of a connection through {@code PUT /workspaces/{slug}/connections/{connectionId}/token}: what the
 * connection stores and what the config audit records, for a replaced token, a refused one, a caller who may not
 * replace it and a connection that takes none.
 */
class ConnectionTokenReplacementIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private CredentialReader credentialReader;

    @Autowired
    private ScriptedGitHub gitHub;

    @Autowired
    private RepositoryMonitors monitors;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ConnectionProblemRecorder problems;

    @Autowired
    private WaitingConnectionReads reads;

    @BeforeEach
    void setUpAdminIdentity() {
        connectionRepository = fixtureSql.asWorkspaceCaller(connectionRepository);
        credentialReader = fixtureSql.asWorkspaceCaller(credentialReader);
        problems = fixtureSql.asWorkspaceCaller(problems);
        reads = fixtureSql.asWorkspaceCaller(reads);
        persistUser("admin");
    }

    @Test
    @WithAdminUser
    void shouldStoreTheNewTokenAndRecordTheRotationWhenAnAdminReplacesIt() {
        Workspace workspace = patWorkspace("pat-token-rotated", "ghp_original_token");

        assertCredentialRefusal(
                tokenRequest(workspace, scmConnection(workspace).getId(), "ghp_replacement_token"),
                Objects.requireNonNull(ensureAdminMembership(workspace).getAccountId()),
                "WORKSPACE_TOKEN_REPLACEMENT");
        assertThat(credentialReader.credentialsOf(scmConnection(workspace)))
                .contains(new BearerToken("ghp_original_token", null));

        replaceToken(workspace, "ghp_replacement_token")
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(credentialReader.credentialsOf(scmConnection(workspace)))
                .contains(new BearerToken("ghp_replacement_token", null));
        assertThat(tokenAudits(workspace)).singleElement().satisfies(row -> {
            assertThat(row.oldValue()).contains("\"tokenSet\":true").contains("\"providerKind\":\"GITHUB\"");
            assertThat(row.newValue())
                    .contains("\"tokenSet\":true")
                    .contains("\"providerKind\":\"GITHUB\"")
                    .contains("\"rotatedAt\":");
            assertThat(row.newValue()).doesNotContain("ghp_");
        });
        assertThat(ConnectionAuditRows.of(
                        jdbc, workspace.getId(), scmConnection(workspace).getId(), "CREDENTIAL_REPLACED"))
                .singleElement()
                .satisfies(entry -> {
                    assertThat(entry.actorAccountId()).isNotNull();
                    assertThat(entry.detail()).isNotNull().doesNotContain("ghp_");
                });
    }

    /** A new token is the way out when the server can no longer read the stored one. */
    @Test
    @WithAdminUser
    void shouldStoreTheNewTokenWhenTheStoredOneIsUnreadable() {
        Workspace workspace = patWorkspace("pat-token-unreadable", "ghp_original_token");
        fixtureRows.update(
                "UPDATE connection SET credentials_encrypted = ? WHERE workspace_id = ?",
                new byte[] {1, 2, 3},
                workspace.getId());
        assertThatThrownBy(() -> credentialReader.credentialsOf(scmConnection(workspace)))
                .isInstanceOf(CredentialUnreadableException.class);

        replaceToken(workspace, "ghp_replacement_token")
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(credentialReader.credentialsOf(scmConnection(workspace)))
                .contains(new BearerToken("ghp_replacement_token", null));
    }

    /** The last sync failed with the old token, so without a new one the page says so until the next scheduled sync. */
    @Test
    @WithAdminUser
    void shouldStartASyncOnlyWhenTheReplacedTokenWasRefused() {
        Workspace workspace = patWorkspace("pat-token-restores", "ghp_original_token");
        long connectionId = scmConnection(workspace).getId();

        replaceToken(workspace, "ghp_second_token").expectStatus().isNoContent().expectBody(Void.class);
        assertThat(reads.afterAGap(workspace.getId())).isEmpty();

        problems.report(connectionId, workspace.getId(), ConnectionProblemType.CREDENTIAL_REFUSED, false);
        replaceToken(workspace, "ghp_third_token").expectStatus().isNoContent().expectBody(Void.class);
        assertThat(reads.afterAGap(workspace.getId())).isNotEmpty().allSatisfy(reads::start);
        assertThat(syncsOfTheServer(connectionId)).containsExactly("RECONCILIATION");
    }

    private List<@Nullable String> syncsOfTheServer(long connectionId) {
        return fixtureRows.queryForList(
                "SELECT type FROM sync_job WHERE connection_id = ? AND trigger_source = 'LIFECYCLE'",
                String.class,
                connectionId);
    }

    /** The stored token is lost once it is replaced, so a token that GitHub refuses must never take its place. */
    @Test
    @WithAdminUser
    void shouldKeepTheStoredTokenWhenGitHubRefusesTheReplacement() {
        Workspace workspace = patWorkspace("pat-token-refused", "ghp_original_token");
        gitHub.refuseToken("ghp_revoked_token");

        replaceToken(workspace, "ghp_revoked_token")
                .expectStatus()
                .isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo(
                        "GitHub does not accept this token. Check that you copied all of it and that it has not expired.");

        assertThat(credentialReader.credentialsOf(scmConnection(workspace)))
                .contains(new BearerToken("ghp_original_token", null));
        assertThat(tokenAudits(workspace)).isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldStoreAReplacementOnlyWhenItReadsARepositoryOfTheWorkspace() {
        Workspace workspace = patWorkspace("pat-token-reach", "ghp_original_token");
        fixtureSql
                .transactionsOf(workspace.getId())
                .executeWithoutResult(status -> monitors.add(
                        workspace.getId(),
                        WorkspaceTestFixtures.sourceId(workspace.getId()),
                        "pat-token-reach-org/project",
                        90_210L));

        replaceToken(workspace, "ghp_replacement_token")
                .expectStatus()
                .isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
                .expectBody(Void.class);
        assertThat(credentialReader.credentialsOf(scmConnection(workspace)))
                .contains(new BearerToken("ghp_original_token", null));
        assertThat(tokenAudits(workspace)).isEmpty();

        gitHub.readableRepository(90_210L);
        replaceToken(workspace, "ghp_replacement_token")
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertThat(credentialReader.credentialsOf(scmConnection(workspace)))
                .contains(new BearerToken("ghp_replacement_token", null));
    }

    @Test
    @WithAdminUser
    void shouldKeepTheStoredTokenWhenTheReplacementIsBlank() {
        Workspace workspace = patWorkspace("pat-token-blank", "ghp_original_token");

        replaceToken(workspace, " ")
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errors.token")
                .exists();

        assertThat(credentialReader.credentialsOf(scmConnection(workspace)))
                .contains(new BearerToken("ghp_original_token", null));
        assertThat(tokenAudits(workspace)).isEmpty();
    }

    /** The ID of another workspace's connection is unknown here, so a guess learns and changes nothing. */
    @Test
    @WithAdminUser
    void shouldKeepTheTokenOfAConnectionThatBelongsToAnotherWorkspace() {
        Workspace workspace = patWorkspace("pat-token-mismatch", "ghp_original_token");
        Workspace other = patWorkspace("pat-token-other", "ghp_other_token");

        replaceToken(workspace, scmConnection(other), "ghp_replacement_token")
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        assertThat(credentialReader.credentialsOf(scmConnection(workspace)))
                .contains(new BearerToken("ghp_original_token", null));
        assertThat(credentialReader.credentialsOf(scmConnection(other)))
                .contains(new BearerToken("ghp_other_token", null));
        assertThat(tokenAudits(workspace)).isEmpty();
        assertThat(tokenAudits(other)).isEmpty();
    }

    /** A member may read the workspace but not replace its token. */
    @Test
    @WithMentorUser
    void shouldKeepTheStoredTokenWhenAMemberSendsAReplacement() {
        Workspace workspace = patWorkspace("pat-token-member", "ghp_original_token");
        ensureMembership(workspace, persistUser("mentor"), WorkspaceRole.MEMBER);

        replaceToken(workspace, "ghp_replacement_token")
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        assertThat(credentialReader.credentialsOf(scmConnection(workspace)))
                .contains(new BearerToken("ghp_original_token", null));
        assertThat(tokenAudits(workspace)).isEmpty();
    }

    /** GitHub answers after the request was admitted, so the role is asked again with the write, behind a role change. */
    @Test
    @WithMentorUser
    void shouldKeepTheStoredTokenWhenTheAdminLosesTheRoleDuringTheRequest() throws Exception {
        Workspace workspace = patWorkspace("pat-token-demoted", "ghp_original_token");
        ProviderUser admin = persistUser("mentor");
        ensureMembership(workspace, admin, WorkspaceRole.ADMIN);
        long connectionId = scmConnection(workspace).getId();
        var request = tokenRequest(workspace, connectionId, "ghp_replacement_token");
        HeldTransaction demotion = HeldTransaction.holdIn(
                transactions, jdbc, () -> MembershipRows.demote(jdbc, workspace.getId(), accountId(admin)));

        var response = CompletableFuture.supplyAsync(request::exchange);
        demotion.commitAfter(response);

        response.get(20, TimeUnit.SECONDS)
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("You can no longer manage this workspace, so Hephaestus changed nothing.");
        assertThat(credentialReader.credentialsOf(scmConnection(workspace)))
                .contains(new BearerToken("ghp_original_token", null));
        assertThat(tokenAudits(workspace)).isEmpty();
        assertThat(ConnectionAuditRows.of(jdbc, workspace.getId(), connectionId, "CREDENTIAL_REPLACED"))
                .isEmpty();
    }

    /** An admin of one workspace cannot reach another workspace's token through its slug. */
    @Test
    @WithMentorUser
    void shouldKeepTheOtherWorkspacesTokenWhenAnAdminOfOneWorkspaceSendsIt() {
        Workspace own = patWorkspace("pat-token-own", "ghp_own_token");
        Workspace foreign = patWorkspace("pat-token-foreign", "ghp_foreign_token");
        ensureMembership(own, persistUser("mentor"), WorkspaceRole.ADMIN);

        replaceToken(foreign, "ghp_replacement_token")
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        assertThat(credentialReader.credentialsOf(scmConnection(foreign)))
                .contains(new BearerToken("ghp_foreign_token", null));
        assertThat(credentialReader.credentialsOf(scmConnection(own))).contains(new BearerToken("ghp_own_token", null));
        assertThat(tokenAudits(foreign)).isEmpty();
        assertThat(tokenAudits(own)).isEmpty();
    }

    /** A GitHub App installation takes no personal access token, so the request may not turn it into one. */
    @Test
    @WithAdminUser
    void shouldKeepAnAppConnectionUnchangedWhenItIsSentAToken() {
        ProviderUser owner = persistUser("pat-token-app-owner");
        Workspace workspace = createWorkspace("pat-token-app", "App", "pat-token-app", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        Connection app = new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(200L, null));
        app.setDisplayName("pat-token-app");
        ConnectionFixtures.reachState(app, ConnectionState.ACTIVE);
        connectionRepository.save(app);

        replaceToken(workspace, "ghp_replacement_token")
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody()
                .jsonPath("$.title")
                .isEqualTo("Connection mode conflict")
                .jsonPath("$.detail")
                .isEqualTo("This connection gets its access from the provider. It has no token that you can replace.");

        Connection stored = scmConnection(workspace);
        assertThat(stored.getConfig()).isInstanceOf(GitHubAppConfig.class);
        assertThat(stored.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(credentialReader.credentialsOf(stored)).isEmpty();
        assertThat(tokenAudits(workspace)).isEmpty();
    }

    private Workspace patWorkspace(String slug, String token) {
        ProviderUser owner = persistUser(slug + "-owner");
        Workspace workspace = createTokenWorkspace(slug, slug, slug + "-org", new GitHubPatConfig(null), token, owner);
        ensureAdminMembership(workspace);
        return workspace;
    }

    private WebTestClient.ResponseSpec replaceToken(Workspace workspace, String token) {
        return replaceToken(workspace, scmConnection(workspace), token);
    }

    private WebTestClient.ResponseSpec replaceToken(Workspace workspace, Connection connection, String token) {
        return tokenRequest(workspace, connection.getId(), token).exchange();
    }

    private WebTestClient.RequestHeadersSpec<?> tokenRequest(Workspace workspace, long connectionId, String token) {
        return webTestClient
                .put()
                .uri(
                        "/workspaces/{workspaceSlug}/connections/{connectionId}/token",
                        workspace.getWorkspaceSlug(),
                        connectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("token", token));
    }

    private Connection scmConnection(Workspace workspace) {
        return connectionRepository.findByWorkspaceId(workspace.getId()).stream()
                .filter(connection -> IntegrationKind.GITHUB.equals(connection.getKind()))
                .findFirst()
                .orElseThrow();
    }

    private record TokenAudit(String oldValue, String newValue) {}

    private List<TokenAudit> tokenAudits(Workspace workspace) {
        return WorkspaceTestFixtures.readInWorkspace(
                fixtureRows,
                workspace.getId(),
                bound -> bound.query(
                        "SELECT old_value, new_value FROM config_audit_event"
                                + " WHERE workspace_id = ? AND entity_type = 'WORKSPACE_TOKEN' ORDER BY id",
                        (rs, rowNum) -> new TokenAudit(rs.getString("old_value"), rs.getString("new_value")),
                        workspace.getId()));
    }
}
