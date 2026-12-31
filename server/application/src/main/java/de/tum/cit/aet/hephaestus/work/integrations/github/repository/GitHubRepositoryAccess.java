package de.tum.cit.aet.hephaestus.work.integrations.github.repository;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.collaborator.RepositoryCollaborator.Permission;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.work.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.work.spi.ToolRepositoryAccess;
import de.tum.cit.aet.hephaestus.work.workspace.MonitoredReadersProof;
import java.util.Collection;
import java.util.EnumSet;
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
@OwnerScope.StoredOwnerOperation
class GitHubRepositoryAccess implements ToolRepositoryAccess {
    /** An unknown role reads nothing. */
    private static final Set<Permission> READING =
            EnumSet.of(Permission.READ, Permission.TRIAGE, Permission.WRITE, Permission.MAINTAIN, Permission.ADMIN);

    private final ConnectedRepositoryRepository monitors;
    private final RepositoryAccessRepository readers;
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
                        false))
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
        if (type != IdentityProviderType.GITHUB) return Set.of();
        return Set.copyOf(collaborators.findReadByAll(repositoryIds, providerId, named, READING, named.size()));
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
