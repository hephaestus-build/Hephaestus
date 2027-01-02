package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.access.spi.MonitoredReadersProof;
import de.tum.cit.aet.hephaestus.context.access.spi.ToolRepositoryAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PublicRepositoryVisibility;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** What GitLab proved about who reads the connected projects. */
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ProjectReaders implements ToolRepositoryAccess {
    private final ProjectReaderQueries queries;
    private final PublicRepositoryVisibility visibility;

    @Override
    public List<AvailableMonitor> availableMonitors(long workspaceId) {
        return queries.findAvailable(workspaceId, visibility.maxAgeSeconds()).stream()
                .map(row -> new AvailableMonitor(
                        row.getId(),
                        row.getNativeId(),
                        row.getConfirmedPublic(),
                        row.getConnectionId(),
                        row.getGeneration(),
                        row.getPublicAt(),
                        row.getReadersAt(),
                        true))
                .toList();
    }

    /** Row security shows the readers only to the workspace that listed them, so the read binds it first. */
    @Override
    public Set<Long> listingEveryReader(
            long workspaceId, long serverId, Collection<Long> monitors, Collection<Long> readers) {
        if (monitors.isEmpty() || readers.isEmpty()) return Set.of();
        Set<Long> named = Set.copyOf(readers);
        return Set.copyOf(queries.findListingEveryReader(
                workspaceId, serverId, monitors, named, named.size(), visibility.maxAgeSeconds()));
    }

    @Override
    public Set<Long> readByEveryCollaborator(
            Collection<Long> repositoryIds, long serverId, IdentityProviderType type, Set<Long> readers) {
        if (type != IdentityProviderType.GITLAB || repositoryIds.isEmpty() || readers.isEmpty()) return Set.of();
        return Set.copyOf(queries.findReadByEveryMember(repositoryIds, serverId, readers, readers.size()));
    }

    @Override
    public List<MonitoredReadersProof> proofs(long workspaceId) {
        return queries.findProofs(workspaceId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void settleProofs(long workspaceId, long connectionId) {
        queries.settleProofs(workspaceId, connectionId);
    }
}
