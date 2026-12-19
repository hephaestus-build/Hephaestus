package de.tum.cit.aet.hephaestus.connections.integration.core.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.UpdateWorkspaceTokenRequestDTO;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Replacing a workspace's personal access token through {@code PATCH /workspaces/{slug}/token}: what the connection
 * stores and what the config audit records, for a replaced token, a refused one, a caller who may not replace it and a
 * connection that takes none.
 */
class PatWorkspaceTokenIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PatWorkspaceService patWorkspaceService;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private CredentialReader credentialReader;

    @BeforeEach
    void setUpAdminIdentity() {
        persistUser("admin");
    }

    @Test
    @WithAdminUser
    void shouldStoreTheNewTokenAndRecordTheRotationWhenAnAdminReplacesIt() {
        Workspace workspace = patWorkspace("pat-token-rotated", "ghp_original_token");

        patchToken(workspace, "ghp_replacement_token").expectStatus().isOk().expectBody(Void.class);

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
    }

    @Test
    @WithAdminUser
    void shouldKeepTheStoredTokenWhenTheReplacementIsBlank() {
        Workspace workspace = patWorkspace("pat-token-blank", "ghp_original_token");

        patchToken(workspace, " ").expectStatus().isBadRequest().expectBody(Void.class);

        assertThat(credentialReader.credentialsOf(scmConnection(workspace)))
                .contains(new BearerToken("ghp_original_token", null));
        assertThat(tokenAudits(workspace)).isEmpty();
    }

    /** A slug that no longer names the authenticated workspace refuses the change and writes nothing. */
    @Test
    void shouldKeepTheStoredTokenWhenTheSlugNamesAnotherWorkspace() {
        Workspace workspace = patWorkspace("pat-token-mismatch", "ghp_original_token");
        Workspace other = patWorkspace("pat-token-other", "ghp_other_token");

        assertThatThrownBy(() -> patWorkspaceService.replaceToken(
                        workspace.getId(), other.getWorkspaceSlug(), "ghp_replacement_token"))
                .isInstanceOf(EntityNotFoundException.class);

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

        patchToken(workspace, "ghp_replacement_token")
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        assertThat(credentialReader.credentialsOf(scmConnection(workspace)))
                .contains(new BearerToken("ghp_original_token", null));
        assertThat(tokenAudits(workspace)).isEmpty();
    }

    /** An admin of one workspace cannot reach another workspace's token through its slug. */
    @Test
    @WithMentorUser
    void shouldKeepTheOtherWorkspacesTokenWhenAnAdminOfOneWorkspaceSendsIt() {
        Workspace own = patWorkspace("pat-token-own", "ghp_own_token");
        Workspace foreign = patWorkspace("pat-token-foreign", "ghp_foreign_token");
        ensureMembership(own, persistUser("mentor"), WorkspaceRole.ADMIN);

        patchToken(foreign, "ghp_replacement_token").expectStatus().isNotFound().expectBody(Void.class);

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
        User owner = persistUser("pat-token-app-owner");
        Workspace workspace = createWorkspace("pat-token-app", "App", "pat-token-app", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        Connection app = new Connection(
                workspace,
                IntegrationKind.GITHUB,
                "200",
                new ConnectionConfig.GitHubAppConfig(200L, "pat-token-app", null, Set.of()));
        app.setDisplayName("pat-token-app");
        ConnectionFixtures.reachState(app, IntegrationState.ACTIVE);
        connectionRepository.save(app);

        patchToken(workspace, "ghp_replacement_token")
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(Void.class);

        Connection stored = scmConnection(workspace);
        assertThat(stored.getConfig()).isInstanceOf(ConnectionConfig.GitHubAppConfig.class);
        assertThat(stored.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(credentialReader.credentialsOf(stored)).isEmpty();
        assertThat(tokenAudits(workspace)).isEmpty();
    }

    private Workspace patWorkspace(String slug, String token) {
        User owner = persistUser(slug + "-owner");
        Workspace workspace = patWorkspaceService
                .createWorkspace(
                        new CreateWorkspaceRequestDTO(
                                slug,
                                slug,
                                slug + "-org",
                                AccountType.ORG,
                                IntegrationKind.GITHUB,
                                token,
                                null,
                                null,
                                null),
                        owner.getId())
                .row();
        ensureAdminMembership(workspace);
        return workspace;
    }

    private WebTestClient.ResponseSpec patchToken(Workspace workspace, String token) {
        return webTestClient
                .patch()
                .uri("/workspaces/{workspaceSlug}/token", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceTokenRequestDTO(token))
                .exchange();
    }

    private Connection scmConnection(Workspace workspace) {
        return connectionRepository.findByWorkspaceId(workspace.getId()).stream()
                .filter(connection -> connection.getKind() == IntegrationKind.GITHUB)
                .findFirst()
                .orElseThrow();
    }

    private record TokenAudit(String oldValue, String newValue) {}

    private List<TokenAudit> tokenAudits(Workspace workspace) {
        return jdbc.query(
                "SELECT old_value, new_value FROM config_audit_event"
                        + " WHERE workspace_id = ? AND entity_type = 'WORKSPACE_TOKEN' ORDER BY id",
                (rs, rowNum) -> new TokenAudit(rs.getString("old_value"), rs.getString("new_value")),
                workspace.getId());
    }
}
