package de.tum.cit.aet.hephaestus.connections.outline;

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
import jakarta.persistence.EntityManager;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class OutlineSourcesIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private OutlineSources sources;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private OutlineConnectionRepository outlineConnections;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

    private Workspace workspace() {
        return workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("sources-" + UUID.randomUUID()));
    }

    private Connection save(Connection connection, IntegrationState state) {
        connection.setCredentials(new BearerToken("synthetic-credential", null), converter);
        ConnectionFixtures.reachState(connection, state);
        return connections.saveAndFlush(connection);
    }

    @Test
    void shouldKeepADisconnectedOutlineSourceOutOfTheActiveOnes() {
        var mine = workspace();
        String url = "https://wiki.example.test";
        var connection = save(
                new Connection(mine.getId(), IntegrationKind.OUTLINE, "team", new ConnectionConfig.OutlineConfig(url)),
                IntegrationState.ACTIVE);
        long id = connection.getId();
        var source = sources.find(mine.getId(), id).orElseThrow();
        assertThat(source).isEqualTo(new OutlineSource(id, mine.getId(), true, url, url, "team"));
        assertThat(source.toString()).doesNotContain("synthetic-credential");
        assertThat(sources.findActive(mine.getId())).contains(source);
        assertThat(sources.find(workspace().getId(), id)).isEmpty();

        ConnectionFixtures.reachState(connection, IntegrationState.UNINSTALLED);
        connections.flush();
        assertThat(sources.findActive(mine.getId())).doesNotContain(source);
        assertThat(sources.find(mine.getId(), id))
                .contains(new OutlineSource(id, mine.getId(), false, url, url, "team"));
    }
}
