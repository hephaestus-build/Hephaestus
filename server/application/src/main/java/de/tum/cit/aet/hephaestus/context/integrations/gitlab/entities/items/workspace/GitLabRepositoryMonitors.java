package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjects;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkspaceScopeFilter.Discovery;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * How a connected GitLab workspace comes to monitor the projects GitLab reports for it (initial connect, discovery and
 * work or lifecycle events). {@link WorkspaceScopeFilter#startsMonitoring} decides which of them it starts to monitor.
 * Adding a project by hand is {@code WorkspaceRepositoryMonitorService}'s.
 *
 * <p>Callers hand in projects as GitLab reported them, so a monitor is matched by the project's id, not by the path it
 * had when it was created: a project renamed or moved inside the group keeps its one monitor, with its sync state,
 * under the new path.
 */
@Component
public class GitLabRepositoryMonitors {

    private static final Logger log = LoggerFactory.getLogger(GitLabRepositoryMonitors.class);

    private final WorkspaceScopeFilter workspaceScopeFilter;
    private final ConnectedProjectRepository connected;
    private final ConnectedProjects connecting;
    private final ProjectRepository projects;
    private final WorkspaceSyncStates states;
    private final ConnectionLocks locks;
    private final SyncRunFence fence;
    private final ActiveGitLabStops stops;
    private final SyncTargetProvider syncTargetProvider;
    private final IdentityProviderLookup providers;
    private final ApplicationEventPublisher events;

    public GitLabRepositoryMonitors(
            WorkspaceScopeFilter workspaceScopeFilter,
            ConnectedProjectRepository connected,
            ConnectedProjects connecting,
            ProjectRepository projects,
            WorkspaceSyncStates states,
            ConnectionLocks locks,
            SyncRunFence fence,
            ActiveGitLabStops stops,
            SyncTargetProvider syncTargetProvider,
            IdentityProviderLookup providers,
            ApplicationEventPublisher events) {
        this.workspaceScopeFilter = workspaceScopeFilter;
        this.connected = connected;
        this.connecting = connecting;
        this.projects = projects;
        this.states = states;
        this.locks = locks;
        this.fence = fence;
        this.stops = stops;
        this.syncTargetProvider = syncTargetProvider;
        this.providers = providers;
        this.events = events;
    }

    /**
     * Brings the workspace's monitors of the reported projects in line with them and monitors the allowed ones it does
     * not monitor yet; returns how many monitors were created.
     */
    @Transactional
    public int monitorAllowed(Workspace workspace, long connectionId, Collection<Project> reported) {
        return reconcile(workspace, connectionId, reported, Discovery.LATER);
    }

    /**
     * Brings the workspace's monitors of the reported projects in line with them and, unless the workspace selected its
     * projects, monitors every one it does not monitor yet, as when the workspace is first set up; returns how many
     * monitors were created.
     */
    @Transactional
    public int monitorAll(Workspace workspace, long connectionId, Collection<Project> reported) {
        return reconcile(workspace, connectionId, reported, Discovery.SETUP);
    }

    private int reconcile(Workspace given, long connectionId, Collection<Project> reported, Discovery discovery) {
        Long workspaceId = given.getId();
        if (workspaceId == null || reported.isEmpty()) {
            return 0;
        }
        // The connection's lifecycle lock, held until this transaction ends, serializes this with disconnect, manual
        // add and other calls here. The connection's state and instance and the workspace's group and selection are
        // read after it from the database, not from entities this transaction loaded before it.
        var connection = locks.holdActive(workspaceId, IntegrationKind.GITLAB, connectionId)
                .flatMap(held -> stops.find(workspaceId, held.fencingToken().connectionId()))
                .orElse(null);

        Optional<String> origin = connection != null ? ScmOrigin.of(connection.serverUrl()) : Optional.empty();
        if (connection == null || connection.accountPath() == null || origin.isEmpty()) {
            return 0;
        }
        fence.check();
        String group = connection.accountPath();
        boolean selected = states.followsSelectedOnly(workspaceId, connection.connectionId());
        var own = new HashMap<Long, String>();
        var ids = new HashMap<Long, Long>();
        for (var project : connected.findAllByWorkspaceIdAndConnectionId(workspaceId, connection.connectionId())) {
            own.put(project.getNativeId(), project.getPathWithNamespace());
            ids.put(project.getNativeId(), project.getId());
        }
        int created = 0;
        // Callers may hand in projects a finished transaction loaded; they are read again here, as stored now.
        var stored =
                projects.findCandidates(reported.stream().map(Project::getId).toList());
        var instances = providers.requireByIds(
                stored.stream().map(ProjectRepository.Candidate::serverId).collect(Collectors.toSet()));
        for (var project : stored) {
            String path = project.path();
            var provider = Objects.requireNonNull(instances.get(project.serverId()));
            if (!isOfConnection(path, provider, origin.get(), group)) {
                log.debug(
                        "Skipped project: reason=notOfCurrentConnection, workspaceId={}, projectId={}",
                        workspaceId,
                        project.id());
                continue;
            }
            long nativeId = project.nativeId();
            if (connection.excludes(nativeId)) {
                continue;
            }
            Long connectedId = ids.get(nativeId);
            if (connectedId != null) {
                syncTargetProvider.reconcileSyncTargetIdentity(connectedId, nativeId, path);
                continue;
            }
            if (!workspaceScopeFilter.startsMonitoring(selected, path, discovery)) continue;
            if (own.values().stream().anyMatch(path::equalsIgnoreCase)) {
                log.warn(
                        "Skipped project: reason=pathHeldByAnotherProject, workspaceId={}, projectId={}",
                        workspaceId,
                        project.id());
                continue;
            }
            if (connecting
                    .add(workspaceId, connection.connectionId(), path, nativeId)
                    .isEmpty()) {
                throw new EntityNotFoundException("Repository source", connection.connectionId());
            }
            events.publishEvent(new RepositoryMonitoringChangedEvent(
                    workspaceId, connection.connectionId(), List.of(project.id())));
            own.put(nativeId, path);
            created++;
        }
        if (created > 0) {
            log.info("Connected projects: workspaceId={}, created={}, total={}", workspaceId, created, reported.size());
        }
        return created;
    }

    /** Whether the project is on the connection's current GitLab instance, inside its current group. */
    private static boolean isOfConnection(
            String path, IdentityProviderLookup.Provider provider, String origin, String group) {
        String candidate = path.toLowerCase(Locale.ROOT);
        String root = group.toLowerCase(Locale.ROOT);
        return provider.type() == IdentityProviderType.GITLAB
                && ScmOrigin.of(provider.serverUrl()).equals(Optional.of(origin))
                && (candidate.equals(root) || candidate.startsWith(root + "/"));
    }
}
