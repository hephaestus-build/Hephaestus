package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnections;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorSources;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
    private final SourceConnections connections;
    private final IdentityProviderLookup providers;

    /** What the workspace uses now. */
    List<Long> of(long workspaceId) {
        return usedThrough(workspaceId, connections.findActive(workspaceId));
    }

    /** What the workspace uses through this connection, also after the connection ended. */
    List<Long> of(IntegrationRef ref) {
        return usedThrough(ref.workspaceId(), connections.find(ref.workspaceId(), ref.connectionId()));
    }

    private List<Long> usedThrough(long workspaceId, Optional<SourceConnection> connection) {
        Set<Long> used = new LinkedHashSet<>();
        connection
                .flatMap(source -> providers.findId(
                        IdentityProviderType.valueOf(source.kind().name()), source.serverUrl()))
                .ifPresent(providerId -> used.addAll(
                        repositories.findIdsByProvider(providerId, monitors.monitoredNativeIds(workspaceId))));
        used.addAll(repositories.findIndexedRepositoryIds(workspaceId));
        return List.copyOf(used);
    }
}
