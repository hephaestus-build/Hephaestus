package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnection;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorSources;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The mirrored repositories that a workspace uses, for its erasure: the ones that it monitors and the ones that it only
 * keeps indexed, as it does for a stopped GitLab project. A monitor finds its repository by the provider's id, because
 * a project can move before its row records the new path.
 */
@Component
@RequiredArgsConstructor
class WorkspaceMirrorSources {
    private final RepositoryMonitorSources monitors;
    private final RepositoryRepository repositories;
    private final RecordedConnections connections;
    private final IdentityProviderLookup providers;

    /** What the workspace uses through any of its connections, also through one that ended before its purge. */
    List<Long> of(long workspaceId) {
        return usedThrough(workspaceId, connections.findAll(workspaceId).stream());
    }

    /** What the workspace uses through this connection, also after the connection ended. */
    List<Long> of(WorkspaceConnectionRef ref) {
        return usedThrough(ref.workspaceId(), connections.find(ref.workspaceId(), ref.connectionId()).stream());
    }

    private List<Long> usedThrough(long workspaceId, Stream<RecordedConnection> sources) {
        Set<Long> nativeIds = monitors.monitoredNativeIds(workspaceId);
        Set<Long> used = new LinkedHashSet<>();
        sources.map(this::providerOf)
                .flatMap(Optional::stream)
                .distinct()
                .forEach(providerId -> used.addAll(repositories.findIdsByProvider(providerId, nativeIds)));
        used.addAll(repositories.findIndexedRepositoryIds(workspaceId));
        return List.copyOf(used);
    }

    private Optional<Long> providerOf(RecordedConnection source) {
        return providers.findId(IdentityProviderType.valueOf(source.kind().name()), source.serverUrl());
    }
}
