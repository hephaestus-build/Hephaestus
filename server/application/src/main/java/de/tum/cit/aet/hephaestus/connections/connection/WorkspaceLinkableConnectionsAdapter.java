package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLinkableConnections;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
class WorkspaceLinkableConnectionsAdapter implements WorkspaceLinkableConnections {
    private final ConnectionRepository connections;
    private final IntegrationCatalog tools;

    WorkspaceLinkableConnectionsAdapter(ConnectionRepository connections, IntegrationCatalog tools) {
        this.connections = connections;
        this.tools = tools;
    }

    @Override
    public List<LinkableConnection> of(long workspaceId) {
        return connections.findSettingsRows(workspaceId, tools.readableKinds()).stream()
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
