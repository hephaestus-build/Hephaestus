package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionSources;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class ConnectionSourcesIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ConnectionSources sources;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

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
    void shouldNameTheGroupOnlyOfADisconnectedGitLabConnectionInItsWorkspace() {
        var mine = workspace();
        String url = "https://gitlab.example.test";
        var connection = save(
                new Connection(
                        mine.getId(),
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
    void shouldKeepADisconnectedOutlineSourceOutOfTheActiveOnes() {
        var mine = workspace();
        String subscription = UUID.randomUUID().toString();
        String url = "https://wiki.example.test";
        var connection = save(
                new Connection(
                        mine.getId(),
                        IntegrationKind.OUTLINE,
                        "team",
                        new ConnectionConfig.OutlineConfig(url, subscription, "private-route", Set.of())),
                IntegrationState.ACTIVE);
        long id = connection.getId();
        var source = sources.findOutline(mine.getId(), id).orElseThrow();
        assertThat(source).isEqualTo(new OutlineSource(id, mine.getId(), true, url, url, "team", true));
        assertThat(source.toString()).doesNotContain("synthetic-credential", "private-route", subscription);
        assertThat(sources.findActiveOutline(mine.getId())).contains(source);
        assertThat(sources.findOutline(workspace().getId(), id)).isEmpty();

        ConnectionFixtures.reachState(connection, IntegrationState.UNINSTALLED);
        connections.flush();
        assertThat(sources.findActiveOutline(mine.getId())).doesNotContain(source);
        assertThat(sources.findOutline(mine.getId(), id))
                .contains(new OutlineSource(id, mine.getId(), false, url, url, "team", true));
    }
}
