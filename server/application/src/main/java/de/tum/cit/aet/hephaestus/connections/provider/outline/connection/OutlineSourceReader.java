package de.tum.cit.aet.hephaestus.connections.provider.outline.connection;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineSource;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineSources;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConnectionRepository.SourceRow;
import java.util.Collection;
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
                .flatMap(row -> source(row).stream())
                .toList();
    }

    @Override
    public Optional<OutlineSource> find(long workspaceId, long connectionId) {
        return connections.findSources(workspaceId, connectionId).stream()
                .flatMap(row -> source(row).stream())
                .findFirst();
    }

    @Override
    public List<OutlineSource> findAt(Collection<String> origins) {
        if (origins.isEmpty()) return List.of();
        return connections.findSourcesAt(origins).stream()
                .flatMap(row -> source(row).stream())
                .toList();
    }

    private static Optional<OutlineSource> source(SourceRow row) {
        if (!(row.config() instanceof OutlineConfig config)) return Optional.empty();
        return Optional.of(new OutlineSource(
                row.id(),
                row.workspaceId(),
                row.state() == ConnectionState.ACTIVE,
                config.serverUrl(),
                row.origin(),
                row.providerAccountId()));
    }
}
