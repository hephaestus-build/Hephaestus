package de.tum.cit.aet.hephaestus.context.integrations.outline.connections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Server;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class OutlineSourcesIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private Outline sources;

    @Autowired
    private FixtureSql fixtures;

    @Autowired
    private IdentityProviderLookup.Registration providers;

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
        var source = sources.recorded(mine.getId(), id).orElseThrow();
        assertThat(source.serverId()).isNotNull();
        assertThat(source).isEqualTo(new Server(source.connection(), true, url, url, null, source.serverId()));
        assertThat(source.toString()).doesNotContain("synthetic-credential");
        assertThat(sources.active(mine.getId())).contains(source);
        assertThat(sources.recorded(mine.getId(), id).filter(Server::active)).contains(source);
        assertThat(sources.recorded(workspace().getId(), id)).isEmpty();

        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(connection);
        assertThat(sources.active(mine.getId())).isEmpty();
        assertThat(sources.recorded(mine.getId(), id).filter(Server::active)).isEmpty();
        assertThat(sources.recorded(mine.getId(), id))
                .contains(new Server(source.connection(), false, url, url, null, source.serverId()));
    }

    @Test
    void shouldFindTheConnectionsOfEveryWorkspaceAtAServerInAnyState() {
        var mine = workspace();
        var second = workspace();
        String url = "https://" + UUID.randomUUID() + ".example.test";
        long server = fixtures.read(jdbc -> providers.registerIdentityProvider(IdentityProviderType.OUTLINE, url));
        var first = new Connection(mine.getId(), IntegrationKind.OUTLINE, new OutlineConfig(url, "team"));
        var next = new Connection(second.getId(), IntegrationKind.OUTLINE, new OutlineConfig(url, "other"));
        ConnectionFixtures.bindServer(first, server);
        ConnectionFixtures.bindServer(next, server);
        long active = Objects.requireNonNull(save(first, ConnectionState.ACTIVE).getId());
        long removed =
                Objects.requireNonNull(save(next, ConnectionState.DISCONNECTED).getId());
        save(
                new Connection(
                        workspace().getId(),
                        IntegrationKind.OUTLINE,
                        new OutlineConfig("https://elsewhere.example.test", "team")),
                ConnectionState.ACTIVE);

        assertThat(sources.at(Set.of(server)))
                .extracting(Server::connectionId, Server::workspaceId, Server::active)
                .containsExactly(tuple(active, mine.getId(), true), tuple(removed, second.getId(), false));
        assertThat(sources.at(Set.of())).isEmpty();
    }
}
