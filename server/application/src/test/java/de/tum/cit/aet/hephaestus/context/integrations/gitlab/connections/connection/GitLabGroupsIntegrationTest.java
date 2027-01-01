package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

@Transactional("fixtureTransactionManager")
class GitLabGroupsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private StoredConnectionQuery stored;

    @Autowired
    private StoredGitLabGroups groups;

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
    private Connection save(Connection connection, ConnectionState state) {
        connection.setCredentials(new BearerToken("synthetic-credential", null), converter);
        ConnectionFixtures.reachState(connection, state);
        return connections.saveAndFlush(connection);
    }

    @Test
    void shouldKnowTheGroupOfAWorkspaceAlsoAfterTheDisconnect() {
        var mine = workspace();
        assertThat(groups.belongsToGroup(mine.getId())).isFalse();

        var connection = save(
                new Connection(
                        mine.getId(),
                        IntegrationKind.GITLAB,
                        new GitLabConfig("https://gitlab.example.test", 41L, null)),
                ConnectionState.ACTIVE);
        assertThat(groups.belongsToGroup(mine.getId())).isTrue();

        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connections.flush();
        assertThat(groups.belongsToGroup(mine.getId())).isTrue();
        assertThat(groups.belongsToGroup(workspace().getId())).isFalse();
    }

    @Test
    void shouldReadAConnectionInAnyStateButOnlyOfTheKindAndTheWorkspace() {
        var mine = workspace();
        var connection = save(
                new Connection(
                        mine.getId(),
                        IntegrationKind.GITLAB,
                        new GitLabConfig("https://gitlab.example.test", 41L, null)),
                ConnectionState.ACTIVE);
        assertThat(stored.findAll(mine.getId(), IntegrationKind.GITLAB))
                .singleElement()
                .satisfies(active -> {
                    assertThat(active.active()).isTrue();
                    assertThat(active.hasCredentials()).isTrue();
                    assertThat(active.fencingToken()).isEqualTo(connection.fencingToken());
                });

        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connections.flush();
        assertThat(stored.findAll(mine.getId(), IntegrationKind.GITLAB))
                .singleElement()
                .satisfies(ended -> {
                    assertThat(ended.active()).isFalse();
                    assertThat(ended.fencingToken()).isEqualTo(connection.fencingToken());
                    assertThat(ended.config()).isEqualTo(connection.getConfig());
                });
        assertThat(stored.findAll(mine.getId(), IntegrationKind.OUTLINE)).isEmpty();
        assertThat(stored.findAll(workspace().getId(), IntegrationKind.GITLAB)).isEmpty();
    }
}
