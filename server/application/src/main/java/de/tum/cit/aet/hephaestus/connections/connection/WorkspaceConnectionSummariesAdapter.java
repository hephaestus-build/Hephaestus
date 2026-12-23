package de.tum.cit.aet.hephaestus.connections.connection;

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
    private final IntegrationCatalog tools;

    WorkspaceConnectionSummariesAdapter(ConnectionRepository connectionRepository, IntegrationCatalog tools) {
        this.connectionRepository = connectionRepository;
        this.tools = tools;
    }

    @Override
    public Map<Long, Listing> listings(Collection<Long> workspaceIds) {
        if (workspaceIds.isEmpty()) {
            return Map.of();
        }
        List<ConnectionRepository.WorkspaceConfigRow> active =
                connectionRepository.findActiveWorkspaceConfigs(workspaceIds, tools.readableKinds());
        var sourceKinds = new HashMap<Long, IntegrationKind>();
        var linkHosts = new HashMap<Long, Set<String>>();
        for (var row : active) {
            linkHosts
                    .computeIfAbsent(row.workspaceId(), id -> new HashSet<>())
                    .addAll(row.config().linkHosts());
            if (SourceConnectionReader.SOURCE_KINDS.contains(row.kind())
                    && sourceKinds.put(row.workspaceId(), row.kind()) != null) {
                throw new IllegalStateException(SourceConnectionReader.TWO_ACTIVE);
            }
        }
        var listings = new HashMap<Long, Listing>();
        for (Long id : workspaceIds) {
            listings.put(id, new Listing(sourceKinds.get(id), Set.copyOf(linkHosts.getOrDefault(id, Set.of()))));
        }
        return listings;
    }
}
