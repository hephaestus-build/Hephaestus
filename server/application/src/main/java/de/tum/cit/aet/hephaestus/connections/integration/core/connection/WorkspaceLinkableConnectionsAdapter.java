package de.tum.cit.aet.hephaestus.connections.integration.core.connection;

import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLinkableConnections;
import java.util.List;
import org.jspecify.annotations.Nullable;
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
                .filter(connection ->
                        connection.kind() == IntegrationKind.SLACK || connection.kind() == IntegrationKind.OUTLINE)
                .map(connection -> new LinkableConnection(
                        connection.id(),
                        connection.kind(),
                        connection.state() == IntegrationState.ACTIVE,
                        serverUrl(connection),
                        teamId(connection),
                        teamName(connection),
                        connection.displayName()))
                .toList();
    }

    private static @Nullable String serverUrl(ConnectionView connection) {
        var config = connection.config();
        if (config instanceof ConnectionConfig.SlackConfig) return "https://slack.com";
        return config instanceof ConnectionConfig.OutlineConfig outline ? outline.serverUrl() : null;
    }

    private static @Nullable String teamId(ConnectionView connection) {
        return connection.config() instanceof ConnectionConfig.SlackConfig slack
                ? slack.teamId()
                : connection.instanceKey();
    }

    private static @Nullable String teamName(ConnectionView connection) {
        return connection.config() instanceof ConnectionConfig.SlackConfig slack ? slack.teamName() : null;
    }
}
