package de.tum.cit.aet.hephaestus.connections.provider.outline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentServers;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.DocumentHistory;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.DocumentServer;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class OutlineSourcesIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private DocumentServers activeServers;

    @Autowired
    private DocumentHistory sources;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

    private Workspace workspace() {
        return workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("sources-" + UUID.randomUUID()));
    }

    private Connection save(Connection connection, ConnectionState state) {
        connection.setCredentials(new BearerToken("synthetic-credential", null), converter);
        ConnectionFixtures.reachState(connection, state);
        return connections.saveAndFlush(connection);
    }

    @Test
    void shouldKeepADisconnectedOutlineSourceOutOfTheActiveOnes() {
        var mine = workspace();
        String url = "https://wiki.example.test";
        var connection = save(
                new Connection(mine.getId(), IntegrationKind.OUTLINE, new OutlineConfig(url, "team")),
                ConnectionState.ACTIVE);
        long id = connection.getId();
        var source = sources.find(mine.getId(), id).orElseThrow();
        assertThat(source).isEqualTo(new DocumentServer(id, mine.getId(), true, url, url, "team"));
        assertThat(source.toString()).doesNotContain("synthetic-credential");
        assertThat(activeServers.findActive(mine.getId())).contains(source);
        assertThat(activeServers.findActive(mine.getId(), id)).contains(source);
        assertThat(sources.find(workspace().getId(), id)).isEmpty();

        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connections.flush();
        assertThat(activeServers.findActive(mine.getId())).isEmpty();
        assertThat(activeServers.findActive(mine.getId(), id)).isEmpty();
        assertThat(sources.find(mine.getId(), id))
                .contains(new DocumentServer(id, mine.getId(), false, url, url, "team"));
    }

    @Test
    void shouldFindTheConnectionsOfEveryWorkspaceAtAServerInAnyState() {
        var mine = workspace();
        var second = workspace();
        String url = "https://" + UUID.randomUUID() + ".example.test";
        long active = Objects.requireNonNull(save(
                        new Connection(mine.getId(), IntegrationKind.OUTLINE, new OutlineConfig(url, "team")),
                        ConnectionState.ACTIVE)
                .getId());
        long removed = Objects.requireNonNull(save(
                        new Connection(second.getId(), IntegrationKind.OUTLINE, new OutlineConfig(url + "/", "other")),
                        ConnectionState.DISCONNECTED)
                .getId());
        save(
                new Connection(
                        workspace().getId(),
                        IntegrationKind.OUTLINE,
                        new OutlineConfig("https://elsewhere.example.test", "team")),
                ConnectionState.ACTIVE);

        assertThat(sources.findAt(List.of(url)))
                .extracting(DocumentServer::connectionId, DocumentServer::workspaceId, DocumentServer::active)
                .containsExactly(tuple(active, mine.getId(), true), tuple(removed, second.getId(), false));
        assertThat(sources.findAt(List.of())).isEmpty();
    }
}
