package de.tum.cit.aet.hephaestus.connections.outline;

import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineConnectionRepository.SourceRow;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
class OutlineSourceReader implements OutlineSources {
    private final OutlineConnectionRepository connections;

    @Override
    public List<OutlineSource> findActive(long workspaceId) {
        return connections.findSources(workspaceId, null).stream()
                .flatMap(row -> source(workspaceId, row).stream())
                .toList();
    }

    @Override
    public Optional<OutlineSource> find(long workspaceId, long connectionId) {
        return connections.findSources(workspaceId, connectionId).stream()
                .flatMap(row -> source(workspaceId, row).stream())
                .findFirst();
    }

    private static Optional<OutlineSource> source(long workspaceId, SourceRow row) {
        if (!(row.config() instanceof OutlineConfig config)) return Optional.empty();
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
