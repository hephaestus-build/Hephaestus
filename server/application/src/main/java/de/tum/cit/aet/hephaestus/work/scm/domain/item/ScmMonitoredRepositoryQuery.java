package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoryRef;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmMonitoredRepositoryQuery implements MonitoredRepositoryQuery {
    private final ScmItemQueryRepository queries;
    private final ActiveConnections connections;

    @Override
    @Transactional(readOnly = true)
    public Map<Long, MonitoredRepositoryRef> repositories(long workspaceId) {
        Map<Long, MonitoredRepositoryRef> found = new LinkedHashMap<>();
        for (var source : connections.activeSources(workspaceId)) {
            for (var row : queries.monitored(
                    workspaceId,
                    source.connectionId(),
                    ScmItemEvents.REPOSITORY.value(),
                    source.kind().name())) {
                if (!source.isAt(row.getServerUrl())) continue;
                var ref = new MonitoredRepositoryRef(row.getItemId(), row.getMonitorId(), row.getNameWithOwner());
                if (found.putIfAbsent(ref.repositoryItemId(), ref) != null)
                    throw new IllegalStateException("Repository item has ambiguous monitor identity");
            }
        }
        return Map.copyOf(found);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, Long> itemsByMonitor(long workspaceId) {
        return queries.itemsByMonitor(workspaceId, ScmItemEvents.REPOSITORY.value()).stream()
                .collect(Collectors.toUnmodifiableMap(
                        ScmItemQueryRepository.MonitorItemRow::getMonitorId,
                        ScmItemQueryRepository.MonitorItemRow::getItemId));
    }
}
