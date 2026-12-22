package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceConnectionSummaries;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional(readOnly = true)
class WorkspaceConnectionSummariesAdapter implements WorkspaceConnectionSummaries {
    private final ConnectionRepository connectionRepository;

    WorkspaceConnectionSummariesAdapter(ConnectionRepository connectionRepository) {
        this.connectionRepository = connectionRepository;
    }

    @Override
    public Summary of(long workspaceId) {
        return connectionRepository.findActiveWorkspaceConfigs(List.of(workspaceId)).stream()
                .filter(WorkspaceConnectionSummariesAdapter::isSource)
                .findFirst()
                .map(row -> new Summary(row.kind(), row.config().configuredUrl()))
                .orElseGet(() -> new Summary(null, null));
    }

    private static boolean isSource(ConnectionRepository.WorkspaceConfigRow row) {
        return row.kind().family() == IntegrationFamily.SCM;
    }

    @Override
    public Map<Long, Listing> listings(Collection<Long> workspaceIds) {
        if (workspaceIds.isEmpty()) {
            return Map.of();
        }
        List<ConnectionRepository.WorkspaceConfigRow> active =
                connectionRepository.findActiveWorkspaceConfigs(workspaceIds);
        var sourceKinds = new HashMap<Long, IntegrationKind>();
        var linkHosts = new HashMap<Long, Set<String>>();
        for (var row : active) {
            linkHosts
                    .computeIfAbsent(row.workspaceId(), id -> new HashSet<>())
                    .addAll(row.config().linkHosts());
            if (isSource(row)) {
                sourceKinds.putIfAbsent(row.workspaceId(), row.kind());
            }
        }
        var listings = new HashMap<Long, Listing>();
        for (Long id : workspaceIds) {
            listings.put(id, new Listing(sourceKinds.get(id), Set.copyOf(linkHosts.getOrDefault(id, Set.of()))));
        }
        return listings;
    }
}
