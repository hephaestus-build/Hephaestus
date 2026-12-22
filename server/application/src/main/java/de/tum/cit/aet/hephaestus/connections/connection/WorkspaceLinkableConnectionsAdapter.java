package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLinkableConnections;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
class WorkspaceLinkableConnectionsAdapter implements WorkspaceLinkableConnections {
    private final ConnectionQueries connections;

    WorkspaceLinkableConnectionsAdapter(ConnectionQueries connections) {
        this.connections = connections;
    }

    @Override
    public List<LinkableConnection> of(long workspaceId) {
        return connections.findByWorkspaceId(workspaceId).stream()
                .flatMap(connection -> connection.config().accountLink(connection.instanceKey()).stream()
                        .map(link -> new LinkableConnection(
                                connection.id(),
                                connection.kind(),
                                connection.state() == IntegrationState.ACTIVE,
                                link.serverUrl(),
                                link.teamId(),
                                link.teamName(),
                                connection.displayName())))
                .toList();
    }
}
