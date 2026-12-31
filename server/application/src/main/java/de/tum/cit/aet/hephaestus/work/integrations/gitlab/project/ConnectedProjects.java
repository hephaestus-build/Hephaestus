package de.tum.cit.aet.hephaestus.work.integrations.gitlab.project;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepository;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepository.FeatureLevels;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.ToolRepositories;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The projects that workspaces take from GitLab, as other code asks for them. */
@Component
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class ConnectedProjects implements ToolRepositories {
    private final ConnectedProjectRepository connected;
    private final ProjectRepository projects;
    private final RepositorySourceLocks locks;
    private final IdentityProviderLookup providers;
    private final OwnerScope owners;

    @Override
    public List<RepositoryMonitor> ofWorkspace(long workspaceId) {
        return monitors(connected.findAllByWorkspaceId(workspaceId));
    }

    @Override
    public List<MonitoredRepository> repositories(long workspaceId) {
        return connected.findCovered(workspaceId).stream()
                .map(ConnectedProjects::repository)
                .toList();
    }

    @Override
    public List<RepositoryMonitor> ofSource(long workspaceId, long connectionId) {
        return monitors(connected.findActive(workspaceId, connectionId));
    }

    @Override
    public Optional<RepositoryMonitor> find(long monitorId) {
        return connected.findById(monitorId).map(ConnectedProjects::monitor);
    }

    @Override
    public Optional<RepositoryMonitor> find(long workspaceId, long connectionId, long nativeId) {
        return connected
                .findByWorkspaceIdAndConnectionIdAndNativeId(workspaceId, connectionId, nativeId)
                .map(ConnectedProjects::monitor);
    }

    @Override
    public Optional<RepositoryMonitor> findAt(long workspaceId, long connectionId, String path) {
        return connected
                .findByWorkspaceIdAndConnectionIdAndPathWithNamespaceIgnoreCase(workspaceId, connectionId, path)
                .map(ConnectedProjects::monitor);
    }

    @Override
    @WorkspaceAgnostic("An instance-wide exclusion finds the workspaces; withdrawal locks and rechecks each of them")
    public List<Long> workspacesMonitoring(long providerId, long nativeId) {
        return connected.findWorkspaceIds(providerId, nativeId);
    }

    @Override
    public List<Long> workspacesMonitoringPath(String path) {
        return connected.findActiveWorkspaceIdsAt(path);
    }

    @Override
    public long countForRepository(long repositoryId) {
        return connected.countForProject(repositoryId);
    }

    @Override
    public List<Long> repositoryIds(long monitorId) {
        return connected.findCoveredProjectId(monitorId).stream().toList();
    }

    @Override
    public List<Long> removalRepositoryIds(long monitorId) {
        return connected.findProjectId(monitorId).stream().toList();
    }

    @Override
    public List<Long> removalRepositoryIds(long workspaceId, @Nullable Long connectionId) {
        return connected.findProjectIds(workspaceId, connectionId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<RepositoryMonitor> add(long workspaceId, long connectionId, String path, long nativeId) {
        return locks.lockProviderId(workspaceId, connectionId)
                .filter(providerId -> providers
                        .findById(providerId)
                        .filter(provider -> provider.type() == IdentityProviderType.GITLAB)
                        .isPresent())
                .map(providerId -> {
                    var project = new ConnectedProject();
                    project.setWorkspaceId(workspaceId);
                    project.setConnectionId(connectionId);
                    project.setProviderId(providerId);
                    project.setPathWithNamespace(path);
                    project.setNativeId(nativeId);
                    var saved = connected.saveAndFlush(project);
                    // A sync or a webhook adds a project too, and its transaction names no owner yet.
                    owners.inWorkspaceJob(
                            workspaceId, () -> connected.readIncompleteWorkFirst(workspaceId, saved.getId()));
                    return monitor(saved);
                });
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean rename(long workspaceId, long monitorId, String path) {
        var found = connected.findByWorkspaceIdAndId(workspaceId, monitorId);
        found.ifPresent(project -> {
            project.setPathWithNamespace(path);
            connected.saveAndFlush(project);
        });
        return found.isPresent();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void remove(long workspaceId, long monitorId) {
        connected.findByWorkspaceIdAndId(workspaceId, monitorId).ifPresent(connected::delete);
        connected.flush();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void clear(long workspaceId, @Nullable Long connectionId) {
        connected.deleteAll(
                connectionId == null
                        ? connected.findAllByWorkspaceId(workspaceId)
                        : connected.findAllByWorkspaceIdAndConnectionId(workspaceId, connectionId));
        connected.flush();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean claimForDeletion(long repositoryId) {
        return projects.claimForDeletion(repositoryId).isPresent();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void delete(long repositoryId) {
        projects.findById(repositoryId).ifPresent(projects::delete);
        projects.flush();
    }

    @Override
    public List<Reach> reachedBySeveral(long workspaceId) {
        return connected.findReachedBySeveral(workspaceId).stream()
                .map(row -> new Reach(row.getProjectId(), row.getPath(), row.getConnectionId(), row.getChosen()))
                .toList();
    }

    /** The old choice goes first: one project has at most one chosen connection in a workspace. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void chooseToAct(long workspaceId, long repositoryId, @Nullable Long connectionId) {
        connected.clearChosenToAct(workspaceId, repositoryId);
        if (connectionId != null) connected.chooseToAct(workspaceId, repositoryId, connectionId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void patchGeneratedPaths(long workspaceId, Map<Long, List<String>> paths) {
        if (paths.isEmpty()) return;
        for (var project : connected.lockForGeneratedPaths(workspaceId, paths.keySet())) {
            var patterns = paths.get(project.getId());
            if (patterns != null) project.setGeneratedPaths(patterns);
        }
    }

    private static MonitoredRepository repository(ConnectedProjectRepository.CoveredRow row) {
        var everyone = EnumSet.noneOf(Feature.class);
        var members = EnumSet.noneOf(Feature.class);
        for (var feature : Feature.values()) {
            String level = switch (feature) {
                case ISSUES -> row.getIssuesAccess();
                case CHANGES -> row.getMergeRequestsAccess();
                case FILES -> row.getRepositoryAccess();
            };
            if (ProjectFeatureAccess.ENABLED.name().equals(level)) everyone.add(feature);
            if (ProjectFeatureAccess.PRIVATE.name().equals(level)) members.add(feature);
        }
        return new MonitoredRepository(
                row.getConnectedProjectId(),
                row.getConnectionId(),
                row.getId(),
                row.getNativeId(),
                row.getProviderId(),
                row.getPath(),
                row.getDefaultBranch(),
                ProjectVisibility.PUBLIC.name().equals(row.getVisibility()),
                ProjectVisibility.PRIVATE.name().equals(row.getVisibility()),
                row.getReadersListedAt(),
                new FeatureLevels(everyone, members, row.getFeatureAccessReadAt()));
    }

    private static List<RepositoryMonitor> monitors(List<ConnectedProject> projects) {
        return projects.stream().map(ConnectedProjects::monitor).toList();
    }

    private static RepositoryMonitor monitor(ConnectedProject row) {
        boolean unread = row.getIssueRecentCursor() == null && row.getMergeRequestRecentCursor() == null;
        return new RepositoryMonitor(
                row.getId(),
                row.getWorkspaceId(),
                row.getConnectionId(),
                row.getNativeId(),
                row.getPathWithNamespace(),
                row.getGeneratedPaths(),
                row.getIssuesSyncedAt(),
                row.getMergeRequestsSyncedAt(),
                row.getUnavailableSince(),
                row.getHistoricalBackfillSyncError() != null || (row.getRecentSyncError() != null && unread),
                row.isBackfillComplete());
    }
}
