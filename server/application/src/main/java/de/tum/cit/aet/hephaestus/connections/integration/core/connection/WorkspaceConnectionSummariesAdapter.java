package de.tum.cit.aet.hephaestus.connections.integration.core.connection;

import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceConnectionSummaries;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional(readOnly = true)
class WorkspaceConnectionSummariesAdapter implements WorkspaceConnectionSummaries {
    private final ConnectionRepository connectionRepository;
    private final ModelLinkHosts modelLinkHosts;

    WorkspaceConnectionSummariesAdapter(ConnectionRepository connectionRepository, ModelLinkHosts modelLinkHosts) {
        this.connectionRepository = connectionRepository;
        this.modelLinkHosts = modelLinkHosts;
    }

    @Override
    public Summary of(long workspaceId) {
        return connectionRepository.findActiveWorkspaceConfigs(List.of(workspaceId)).stream()
                .filter(WorkspaceConnectionSummariesAdapter::isSource)
                .findFirst()
                .map(row -> new Summary(row.kind(), serverUrl(row.config())))
                .orElseGet(() -> new Summary(null, null));
    }

    private static boolean isSource(ConnectionRepository.WorkspaceConfigRow row) {
        return row.kind() == IntegrationKind.GITHUB || row.kind() == IntegrationKind.GITLAB;
    }

    private static @Nullable String serverUrl(ConnectionConfig config) {
        return switch (config) {
            case ConnectionConfig.GitHubAppConfig app -> app.serverUrl();
            case ConnectionConfig.GitHubPatConfig pat -> pat.serverUrl();
            case ConnectionConfig.GitLabConfig group -> group.serverUrl();
            default -> null;
        };
    }

    @Override
    public Map<Long, Listing> listings(Collection<Long> workspaceIds) {
        if (workspaceIds.isEmpty()) {
            return Map.of();
        }
        List<ConnectionRepository.WorkspaceConfigRow> active =
                connectionRepository.findActiveWorkspaceConfigs(workspaceIds);
        var sourceKinds = new HashMap<Long, IntegrationKind>();
        for (var row : active) {
            if (isSource(row)) {
                sourceKinds.putIfAbsent(row.workspaceId(), row.kind());
            }
        }
        var linkHosts = modelLinkHosts.forConnections(workspaceIds, active);
        var listings = new HashMap<Long, Listing>();
        for (Long id : workspaceIds) {
            listings.put(id, new Listing(sourceKinds.get(id), linkHosts.getOrDefault(id, Set.of())));
        }
        return listings;
    }
}
