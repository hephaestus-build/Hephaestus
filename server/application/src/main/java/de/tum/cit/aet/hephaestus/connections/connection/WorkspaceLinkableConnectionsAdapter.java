package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLinkableConnections;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
class WorkspaceLinkableConnectionsAdapter implements WorkspaceLinkableConnections {
    private final ConnectionRepository connections;

    WorkspaceLinkableConnectionsAdapter(ConnectionRepository connections) {
        this.connections = connections;
    }

    @Override
    public List<LinkableConnection> of(long workspaceId) {
        return connections.findSettingsRows(workspaceId).stream()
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
