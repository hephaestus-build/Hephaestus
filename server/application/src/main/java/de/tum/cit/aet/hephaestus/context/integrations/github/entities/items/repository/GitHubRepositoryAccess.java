package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.access.spi.MonitoredReadersProof;
import de.tum.cit.aet.hephaestus.context.access.spi.ToolRepositoryAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubAccessReader;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator.RepositoryCollaboratorRepository;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Who can open the repositories that workspaces take from GitHub. */
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
class GitHubRepositoryAccess implements ToolRepositoryAccess {
    private final ConnectedRepositoryRepository monitors;
    private final RepositoryAccessRepository readers;
    private final RepositoryCollaboratorRepository collaborators;
    private final PublicRepositoryVisibility visibility;

    @Override
    public List<AvailableMonitor> availableMonitors(long workspaceId) {
        return monitors.findAvailable(workspaceId, visibility.maxAgeSeconds()).stream()
                .map(monitor -> new AvailableMonitor(
                        monitor.getId(),
                        monitor.getNativeId(),
                        monitor.getConfirmedPublic(),
                        monitor.getConnectionId(),
                        monitor.getGeneration(),
                        monitor.getPublicAt(),
                        monitor.getReadersAt(),
                        false))
                .toList();
    }

    /** Row security shows the readers only to the workspace that listed them, so the read binds it first. */
    @Override
    public Set<Long> listingEveryReader(
            long workspaceId, long serverId, Collection<Long> monitorIds, Collection<Long> readerIds) {
        if (monitorIds.isEmpty() || readerIds.isEmpty()) return Set.of();
        Set<Long> named = Set.copyOf(readerIds);
        return Set.copyOf(readers.findListingEveryReader(
                workspaceId, serverId, monitorIds, named, named.size(), visibility.maxAgeSeconds()));
    }

    @Override
    public Set<Long> readByEveryCollaborator(
            Collection<Long> repositoryIds, long serverId, IdentityProviderType type, Set<Long> named) {
        if (type != IdentityProviderType.GITHUB) return Set.of();
        return Set.copyOf(collaborators.findReadByAll(
                repositoryIds, serverId, named, GitHubAccessReader.READ_PERMISSIONS, named.size()));
    }

    @Override
    public List<MonitoredReadersProof> proofs(long workspaceId) {
        return monitors.findReadersProofs(workspaceId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void settleProofs(long workspaceId, long connectionId) {
        monitors.settleProofs(workspaceId, connectionId);
    }
}
