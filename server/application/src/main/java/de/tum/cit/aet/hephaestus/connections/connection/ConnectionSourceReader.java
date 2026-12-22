package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.api.ConnectionSources;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SourceRow;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ConnectionSourceReader implements ConnectionSources {
    private final ConnectionRepository connections;

    @Override
    public Optional<Long> findDisconnectedGitLabGroup(long workspaceId, String serverUrl) {
        return connections.findDisconnectedConfigs(workspaceId, serverUrl).stream()
                .filter(ConnectionConfig.GitLabConfig.class::isInstance)
                .map(config -> ((ConnectionConfig.GitLabConfig) config).gitlabGroupId())
                .findFirst();
    }

    @Override
    public List<OutlineSource> findActiveOutline(long workspaceId) {
        return connections.findSources(workspaceId, null).stream()
                .flatMap(row -> outline(workspaceId, row).stream())
                .toList();
    }

    @Override
    public Optional<OutlineSource> findOutline(long workspaceId, long connectionId) {
        return connections.findSources(workspaceId, connectionId).stream()
                .flatMap(row -> outline(workspaceId, row).stream())
                .findFirst();
    }

    private static Optional<OutlineSource> outline(long workspaceId, SourceRow row) {
        if (!(row.config() instanceof ConnectionConfig.OutlineConfig config)) return Optional.empty();
        return Optional.of(new OutlineSource(
                row.id(),
                workspaceId,
                row.state() == IntegrationState.ACTIVE,
                config.serverUrl(),
                row.outlineOrigin(),
                row.instanceKey(),
                config.webhookSubscriptionId() != null
                        && !config.webhookSubscriptionId().isBlank()));
    }
}
