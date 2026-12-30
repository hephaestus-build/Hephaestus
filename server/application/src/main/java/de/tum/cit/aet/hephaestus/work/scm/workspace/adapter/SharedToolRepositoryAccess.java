package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.work.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.work.spi.ToolRepositoryAccess;
import de.tum.cit.aet.hephaestus.work.workspace.MonitoredReadersProof;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.work.workspace.ResourceReaderRepository;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** GitHub and GitLab in the tables that both share. Each tool replaces it with a bean on its own tables. */
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
@OwnerScope.StoredOwnerOperation
class SharedToolRepositoryAccess implements ToolRepositoryAccess {
    private final RepositoryToMonitorRepository monitors;
    private final ResourceReaderRepository readers;
    private final RepositoryCollaboratorRepository collaborators;
    private final OwnerScope owners;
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
                        monitor.getFeatureLevelsRequired()))
                .toList();
    }

    /** Row security shows the readers only to the workspace that listed them, so the read binds it first. */
    @Override
    public Set<Long> listingEveryReader(
            long workspaceId, long providerId, Collection<Long> monitorIds, Collection<Long> readerIds) {
        if (monitorIds.isEmpty() || readerIds.isEmpty()) return Set.of();
        owners.ofWorkspaceJob(workspaceId);
        Set<Long> named = Set.copyOf(readerIds);
        return Set.copyOf(readers.findListingEveryReader(
                workspaceId, providerId, monitorIds, named, named.size(), visibility.maxAgeSeconds()));
    }

    @Override
    public Set<Long> readByEveryCollaborator(
            Collection<Long> repositoryIds, long providerId, IdentityProviderType type, Set<Long> named) {
        return Set.copyOf(collaborators.findReadByAll(
                repositoryIds, providerId, named, RepositoryCollaborator.Permission.readingWork(type), named.size()));
    }

    @Override
    public List<MonitoredReadersProof> proofs() {
        return monitors.findReadersProofs();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void settleProofs(long workspaceId, long connectionId) {
        monitors.settleProofs(workspaceId, connectionId);
    }
}
