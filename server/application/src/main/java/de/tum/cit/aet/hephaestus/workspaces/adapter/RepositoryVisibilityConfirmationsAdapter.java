package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.ResourceReaderRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryVisibilityConfirmations;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
@OwnerScope.StoredOwnerOperation
class RepositoryVisibilityConfirmationsAdapter implements RepositoryVisibilityConfirmations {
    private final RepositoryToMonitorRepository monitors;
    private final ResourceReaderRepository readers;
    private final OwnerScope owners;
    private final PublicRepositoryVisibility visibility;

    /**
     * The monitor is found by the repository's provider-stable id, so a rename on the provider keeps its confirmation. A
     * workspace has one active SCM connection, so the id names one repository; the monitor records no provider of its own.
     */
    @Override
    public boolean confirmedPublic(long workspaceId, long nativeId) {
        return monitors.findOneByWorkspaceIdAndNativeId(workspaceId, nativeId)
                .map(monitor -> monitors.confirmedPublic(workspaceId, monitor.getId(), visibility.maxAgeSeconds()))
                .orElse(false);
    }

    @Override
    public List<AvailableMonitor> availableMonitors(long workspaceId) {
        return monitors.findAvailable(workspaceId, visibility.maxAgeSeconds()).stream()
                .map(monitor ->
                        new AvailableMonitor(monitor.getId(), monitor.getNativeId(), monitor.getConfirmedPublic()))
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
}
