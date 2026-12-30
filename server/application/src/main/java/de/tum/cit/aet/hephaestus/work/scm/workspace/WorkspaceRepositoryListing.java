package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository.MonitoredRepositoryRow;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class WorkspaceRepositoryListing {
    private final WorkspaceAccessService access;
    private final WorkspaceRepositoryMonitors monitors;
    private final RepositoryRepository repositories;
    private final RepositoryReadAccess repositoryReadAccess;
    private final WorkspaceMemberships memberships;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<String> names(long workspaceId, long connectionId) {
        if (access.isAdmin()) {
            // Admins see monitors as soon as they exist, before their repositories are synced.
            return monitors.monitors(workspaceId).stream()
                    .filter(monitor -> monitor.getConnectionId() == connectionId)
                    .map(RepositoryToMonitor::getNameWithOwner)
                    .sorted()
                    .toList();
        }
        Set<Long> readable = repositoryReadAccess.confirmedMonitors(
                workspaceId, connectionId, () -> memberships.currentAccountIds(workspaceId));
        return repositories.findMonitoredRepositories(workspaceId).stream()
                .filter(row -> row.getConnectionId() == connectionId && readable.contains(row.getMonitorId()))
                .map(MonitoredRepositoryRow::getNameWithOwner)
                .sorted()
                .toList();
    }

    /** The listed repositories with mirrored IDs. The team read supplies its snapshot. */
    public Set<Long> repositoryIds(long workspaceId) {
        Set<Long> monitored = repositories.findMonitoredRepositoryIds(workspaceId);
        return access.isAdmin() ? monitored : confirmedIds(workspaceId, monitored);
    }

    private Set<Long> confirmedIds(long workspaceId, Collection<Long> candidates) {
        return repositoryReadAccess.confirmedForAll(
                workspaceId, candidates, () -> memberships.currentAccountIds(workspaceId));
    }
}
