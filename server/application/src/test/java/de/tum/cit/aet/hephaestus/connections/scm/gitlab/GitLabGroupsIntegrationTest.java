package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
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
class GitLabGroupsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private GitLabGroups groups;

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
        assertThat(groups.findDisconnected(mine.getId(), url)).isEmpty();

        ConnectionFixtures.reachState(connection, IntegrationState.UNINSTALLED);
        connections.flush();
        assertThat(groups.findDisconnected(mine.getId(), url)).contains(41L);
        assertThat(groups.findDisconnected(workspace().getId(), url)).isEmpty();
    }
}
