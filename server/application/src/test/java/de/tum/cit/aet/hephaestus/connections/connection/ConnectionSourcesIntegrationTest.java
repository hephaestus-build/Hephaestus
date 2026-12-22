package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionSources;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.SourceCredentials;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class ConnectionSourcesIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ConnectionSources sources;

    @Autowired
    private SourceCredentials credentials;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private JdbcTemplate jdbc;

    private Workspace workspace() {
        return workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("sources-" + UUID.randomUUID()));
    }

    /** Returns the managed copy. Spring Data merges a new connection, because its version is never null. */
    private Connection save(Connection connection, IntegrationState state) {
        connection.setCredentials(new BearerToken("synthetic-credential", null), converter);
        ConnectionFixtures.reachState(connection, state);
        return connections.saveAndFlush(connection);
    }

    @Test
    void shouldReturnOnlyTheRequestedWorkspacesSourceWithoutCredentials() {
        var mine = workspace();
        var other = workspace();
        long github = save(
                        new Connection(
                                mine,
                                IntegrationKind.GITHUB,
                                "pat",
                                new ConnectionConfig.GitHubPatConfig(null, null, Set.of())),
                        IntegrationState.ACTIVE)
                .getId();
        String url = "https://gitlab.example.test";
        long gitlab = save(
                        new Connection(
                                other,
                                IntegrationKind.GITLAB,
                                "group",
                                new ConnectionConfig.GitLabConfig(url, 41L, null, Set.of(), null)
                                        .withProjectHook(7, 8, "hash", "ownership-marker")),
                        IntegrationState.ACTIVE)
                .getId();

        var hub = sources.findActiveGitHub(mine.getId()).orElseThrow();
        assertThat(hub)
                .isEqualTo(new GitHubSource(github, AuthMode.PERSONAL_ACCESS_TOKEN, null, "https://github.com", "pat"));
        assertThat(hub.toString()).doesNotContain("synthetic-credential");
        assertThat(credentials.gitHubCredential(mine.getId(), 42L))
                .contains(new BearerToken("synthetic-credential", null));
        assertThat(sources.findGitHub(other.getId(), github)).isEmpty();
        assertThat(sources.findActiveGitLab(mine.getId())).isEmpty();
        var lab = sources.findActiveGitLab(other.getId()).orElseThrow();
        assertThat(lab).isEqualTo(new GitLabSource(gitlab, 41, url, true, false, false));
        assertThat(lab.toString()).doesNotContain("synthetic-credential", "ownership-marker");
    }

    @Test
    void shouldReadADisconnectedInstallationAndItsAttentionOnlyByIdInItsWorkspace() {
        var mine = workspace();
        var other = workspace();
        String key = UUID.randomUUID().toString();
        var connection = save(
                new Connection(
                        mine,
                        IntegrationKind.GITHUB,
                        key,
                        new ConnectionConfig.GitHubAppConfig(101L, "org", null, Set.of())),
                IntegrationState.UNINSTALLED);
        long id = connection.getId();
        connection.changeAttention(Problem.CREDENTIAL_REVOKED);
        connections.flush();

        assertThat(sources.findActiveGitHub(mine.getId())).isEmpty();
        assertThat(sources.findGitHub(mine.getId(), id))
                .contains(new GitHubSource(id, AuthMode.INSTALLATION_APP, 101L, "https://github.com", key));
        assertThat(sources.isCredentialRevoked(mine.getId(), id)).isTrue();
        assertThat(sources.isCredentialRevoked(other.getId(), id)).isFalse();
    }

    @Test
    void shouldNameTheGroupOnlyOfADisconnectedGitLabConnectionInItsWorkspace() {
        var mine = workspace();
        String url = "https://gitlab.example.test";
        var connection = save(
                new Connection(
                        mine,
                        IntegrationKind.GITLAB,
                        url,
                        new ConnectionConfig.GitLabConfig(url, 41L, null, Set.of(), null)),
                IntegrationState.ACTIVE);
        assertThat(sources.findDisconnectedGitLabGroup(mine.getId(), url)).isEmpty();

        ConnectionFixtures.reachState(connection, IntegrationState.UNINSTALLED);
        connections.flush();
        assertThat(sources.findDisconnectedGitLabGroup(mine.getId(), url)).contains(41L);
        assertThat(sources.findDisconnectedGitLabGroup(workspace().getId(), url))
                .isEmpty();
    }

    @Test
    void shouldMatchTheRouteOnlyWhileTheOutlineSubscriptionIsActive() {
        var mine = workspace();
        String subscription = UUID.randomUUID().toString();
        String url = "https://wiki.example.test";
        var connection = save(
                new Connection(
                        mine,
                        IntegrationKind.OUTLINE,
                        "team",
                        new ConnectionConfig.OutlineConfig(url, subscription, "private-route", Set.of())),
                IntegrationState.ACTIVE);
        long id = connection.getId();
        var source =
                sources.findOutlineSubscription(subscription, "private-route").orElseThrow();
        assertThat(source).isEqualTo(new OutlineSource(id, mine.getId(), true, url, url, "team", true));
        assertThat(source.toString()).doesNotContain("synthetic-credential", "private-route", subscription);
        assertThat(sources.findActiveOutline(mine.getId())).contains(source);
        assertThat(sources.findOutline(workspace().getId(), id)).isEmpty();
        assertThat(sources.findOutlineSubscription(subscription, "another-route"))
                .isEmpty();

        ConnectionFixtures.reachState(connection, IntegrationState.UNINSTALLED);
        connections.flush();
        assertThat(sources.findActiveOutline(mine.getId())).doesNotContain(source);
        assertThat(sources.findOutlineSubscription(subscription, "private-route"))
                .isEmpty();
        assertThat(sources.findOutline(mine.getId(), id))
                .contains(new OutlineSource(id, mine.getId(), false, url, url, "team", true));
    }

    @Test
    void shouldRejectSettingsForAnotherKind() {
        var mine = workspace();
        long id = save(
                        new Connection(
                                mine,
                                IntegrationKind.GITHUB,
                                "pat",
                                new ConnectionConfig.GitHubPatConfig(null, null, Set.of())),
                        IntegrationState.ACTIVE)
                .getId();
        // Bypass the entity guard to simulate an inconsistent stored row.
        jdbc.update(
                "UPDATE connection SET config = '{\"type\":\"FIGMA\"}'::jsonb WHERE workspace_id = ? AND id = ?",
                mine.getId(),
                id);
        assertThat(sources.findActiveGitHub(mine.getId())).isEmpty();
        assertThat(sources.findGitHub(mine.getId(), id)).isEmpty();
    }
}
