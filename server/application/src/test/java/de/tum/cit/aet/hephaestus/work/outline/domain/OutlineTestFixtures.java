package de.tum.cit.aet.hephaestus.work.outline.domain;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class OutlineTestFixtures {
    private OutlineTestFixtures() {}

    public static Connection connection(ConnectionRepository connections, Workspace workspace) {
        var connection = new Connection(
                workspace.getId(),
                IntegrationKind.OUTLINE,
                UUID.randomUUID().toString(),
                new ConnectionConfig.OutlineConfig("https://wiki.example.com", null, null, Set.of()));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        return connections.saveAndFlush(connection);
    }
}
