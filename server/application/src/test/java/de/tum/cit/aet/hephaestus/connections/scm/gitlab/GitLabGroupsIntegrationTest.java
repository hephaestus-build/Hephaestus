package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabConnectionRepository.DisconnectedRow;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class GitLabGroupsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private GitLabConnectionRepository groupConnections;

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
    void shouldReadOnlyTheDisconnectedConnectionsOfTheProviderInTheWorkspace() {
        var mine = workspace();
        String url = "https://gitlab.example.test";
        String key = url + ":41";
        var connection = save(
                new Connection(mine.getId(), IntegrationKind.GITLAB, key, new GitLabConfig(url, 41L, null)),
                IntegrationState.ACTIVE);
        assertThat(groupConnections.findDisconnected(mine.getId())).isEmpty();

        ConnectionFixtures.reachState(connection, IntegrationState.UNINSTALLED);
        connections.flush();
        assertThat(groupConnections.findDisconnected(mine.getId()))
                .containsExactly(new DisconnectedRow(key, connection.getConfig()));
        assertThat(groupConnections.findDisconnected(workspace().getId())).isEmpty();
    }
}
