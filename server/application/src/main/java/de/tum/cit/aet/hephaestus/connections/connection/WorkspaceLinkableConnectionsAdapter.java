package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionSettingsType;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLinkableConnections;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
class WorkspaceLinkableConnectionsAdapter implements WorkspaceLinkableConnections {
    private final ConnectionRepository connections;
    private final List<IntegrationKind> readableKinds;

    WorkspaceLinkableConnectionsAdapter(ConnectionRepository connections, List<ConnectionSettingsType> settings) {
        this.connections = connections;
        // One connection of any other tool, which this server cannot load, would fail the call for each member.
        readableKinds =
                settings.stream().map(ConnectionSettingsType::kind).distinct().toList();
    }

    @Override
    public List<LinkableConnection> of(long workspaceId) {
        return connections.findSettingsRows(workspaceId, readableKinds).stream()
                .flatMap(connection -> connection.config().accountLink().stream()
                        .map(link -> new LinkableConnection(
                                connection.id(),
                                connection.kind(),
                                connection.state() == ConnectionState.ACTIVE,
                                link.serverUrl(),
                                link.teamId(),
                                link.teamName(),
                                connection.displayName())))
                .toList();
    }
}
