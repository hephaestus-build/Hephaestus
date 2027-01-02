package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.ToolStoredRepositories.Monitored;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepositoryRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmMonitoredRepositoryQuery implements MonitoredRepositoryQuery {
    private final ScmItemRows items;
    private final ActiveConnections connections;

    @Override
    @Transactional(readOnly = true)
    public Map<ItemRef, Long> repositoryIds(long workspaceId, List<Long> itemIds) {
        Map<ItemRef, Long> found = new LinkedHashMap<>();
        for (var row : items.findConnected(workspaceId, itemIds)) {
            var item = row.item();
            var kind = new ItemKind(item.getKind());
            if (!kind.isRepository() || item.getRemoved()) continue;
            var ref = new ItemRef(item.getWorkspaceId(), item.getId(), kind, item.getConnectionId());
            found.put(ref, row.repository().id());
        }
        return Map.copyOf(found);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, MonitoredRepositoryRef> repositories(long workspaceId) {
        Map<Long, MonitoredRepositoryRef> found = new LinkedHashMap<>();
        var monitors = items.monitored(workspaceId);
        var rows = items.repositories(workspaceId);
        for (var source : connections.activeSources(workspaceId)) {
            for (var row : rows) {
                if (!Objects.equals(row.item().getConnectionId(), source.connectionId())
                        || !source.kind().name().equals(row.item().getTool())
                        || !source.isAt(row.provider().serverUrl())) continue;
                for (var monitor : monitors) {
                    if (monitor.connectionId() != source.connectionId()
                            || monitor.repository().id() != row.repository().id()) continue;
                    var ref = new MonitoredRepositoryRef(
                            row.item().getId(),
                            monitor.monitorId(),
                            row.repository().path());
                    if (found.putIfAbsent(ref.repositoryItemId(), ref) != null)
                        throw new IllegalStateException("Repository item has ambiguous monitor identity");
                }
            }
        }
        return Map.copyOf(found);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, Long> itemsByMonitor(long workspaceId) {
        var itemIds = items.repositories(workspaceId).stream()
                .collect(Collectors.toMap(
                        row -> row.repository().id(), row -> row.item().getId()));
        return items.monitored(workspaceId).stream()
                .filter(monitor -> itemIds.containsKey(monitor.repository().id()))
                .collect(Collectors.toUnmodifiableMap(
                        Monitored::monitorId,
                        monitor -> itemIds.get(monitor.repository().id())));
    }
}
