package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.InstallationConnections;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore.Observation;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository.MonitoredRepositoryRow;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.events.RepositoryDeletedInToolEvent;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.InstallationRepositoryListing;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.work.scm.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoriesConfirmedEvent;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorSources;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.Credential;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReadersRead;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.RepositoryReads;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import io.micrometer.common.util.StringUtils;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@WorkspaceAgnostic("Manages workspace-repository mapping configuration")
public class WorkspaceRepositoryMonitorService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceRepositoryMonitorService.class);
    private static final String GITHUB_SERVER_URL = "https://github.com";

    private final PrivacyJournal journal;
    private final RepositoryObservationStore observations;
    private final WorkspaceLocks workspaceLocks;

    private final WorkspaceLookup workspaceLookup;
    private final WorkspaceRepositoryMonitors monitors;
    private final WorkspaceAccessService access;
    private final RepositoryRepository repositories;
    private final RepositoryReadAccess repositoryReadAccess;
    private final WorkspaceMemberships memberships;
    private final RepositoryMonitorSources monitorSources;
    private final RepositoryMonitorCommands monitorCommands;
    private final UnusedRepositories unusedRepositories;
    private final IdentityProviderLookup identityProviders;

    private final WorkspaceScopeFilter workspaceScopeFilter;

    private final InstallationRepositoryListing installationRepositories;
    private final Map<IntegrationKind, WorkspaceDataSyncTrigger> dataSyncTriggers;
    private final ApplicationEventPublisher eventPublisher;

    private final ActiveConnections sources;
    private final RecordedConnections recorded;
    private final ConnectionLocks locks;
    private final ActiveGitLabStops stops;
    private final InstallationConnections installations;
    private final TransactionTemplate transactionTemplate;
    private final TransactionTemplate readTransactionTemplate;
    private final ManualRepositoryMonitorService manualAdds;

    public WorkspaceRepositoryMonitorService(
            WorkspaceLocks workspaceLocks,
            WorkspaceLookup workspaceLookup,
            WorkspaceRepositoryMonitors monitors,
            RepositoryMonitorSources monitorSources,
            RepositoryMonitorCommands monitorCommands,
            UnusedRepositories unusedRepositories,
            IdentityProviderLookup identityProviders,
            WorkspaceScopeFilter workspaceScopeFilter,
            ActiveConnections sources,
            RecordedConnections recorded,
            ConnectionLocks locks,
            ActiveGitLabStops stops,
            InstallationConnections installations,
            InstallationRepositoryListing installationRepositories,
            List<WorkspaceDataSyncTrigger> dataSyncTriggerList,
            ApplicationEventPublisher eventPublisher,
            TransactionTemplate transactionTemplate,
            ManualRepositoryMonitorService manualAdds,
            PrivacyJournal journal,
            RepositoryObservationStore observations,
            WorkspaceAccessService access,
            RepositoryRepository repositories,
            RepositoryReadAccess repositoryReadAccess,
            WorkspaceMemberships memberships) {
        this.observations = observations;
        this.journal = journal;
        this.manualAdds = manualAdds;
        this.workspaceLocks = workspaceLocks;
        this.workspaceLookup = workspaceLookup;
        this.monitors = monitors;
        this.access = access;
        this.repositories = repositories;
        this.repositoryReadAccess = repositoryReadAccess;
        this.memberships = memberships;
        this.monitorSources = monitorSources;
        this.monitorCommands = monitorCommands;
        this.unusedRepositories = unusedRepositories;
        this.identityProviders = identityProviders;
        this.workspaceScopeFilter = workspaceScopeFilter;
        this.sources = sources;
        this.recorded = recorded;
        this.locks = locks;
        this.stops = stops;
        this.installations = installations;
        this.installationRepositories = installationRepositories;
        this.eventPublisher = eventPublisher;
        this.transactionTemplate = transactionTemplate;
        this.readTransactionTemplate = new TransactionTemplate(
                Objects.requireNonNull(transactionTemplate.getTransactionManager()), transactionTemplate);
        this.readTransactionTemplate.setReadOnly(true);

        Map<IntegrationKind, WorkspaceDataSyncTrigger> triggerMap = new EnumMap<>(IntegrationKind.class);
        for (WorkspaceDataSyncTrigger t : dataSyncTriggerList) {
            triggerMap.put(t.kind(), t);
        }
        this.dataSyncTriggers = triggerMap;
    }

    @Transactional(readOnly = true)
    public List<String> getMonitoredRepositories(String slug) {
        SyncedWorkspace workspace = requireWorkspace(slug);
        log.debug("Retrieved monitored repositories: workspaceId={}", workspace.id());
        return monitors.monitors(workspace.id()).stream()
                .map(RepositoryToMonitor::getNameWithOwner)
                .toList();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<String> getMonitoredRepositories(WorkspaceContext workspaceContext) {
        long workspaceId = requireWorkspace(requireSlug(workspaceContext)).id();
        if (access.isAdmin()) {
            return monitors.monitors(workspaceId).stream()
                    .map(RepositoryToMonitor::getNameWithOwner)
                    .toList();
        }
        var monitored = repositories.findMonitoredRepositories(workspaceId);
        Set<Long> readable = repositoryReadAccess.confirmedForAll(
                workspaceId,
                monitored.stream().map(MonitoredRepositoryRow::getId).toList(),
                () -> memberships.currentAccountIds(workspaceId));
        return monitored.stream()
                .filter(row -> readable.contains(row.getId()))
                .map(MonitoredRepositoryRow::getNameWithOwner)
                .toList();
    }

    public void addRepositoryToMonitor(String slug, String nameWithOwner)
            throws RepositoryAlreadyMonitoredException, EntityNotFoundException {
        SyncedWorkspace workspace = requireWorkspace(slug);
        if (isGitHubAppWorkspace(workspace)) {
            throw new RepositoryManagementNotAllowedException(slug);
        }
        RepositoryToMonitor monitor = manualAdds.add(workspace, nameWithOwner);
        log.info(
                "Added repository to monitor: nameWithOwner={}, workspaceId={}",
                LoggingUtils.sanitizeForLog(nameWithOwner),
                workspace.id());
        announceRepositoryMonitor(workspace, monitor, false);
    }

    public void addRepositoryToMonitor(WorkspaceContext workspaceContext, String nameWithOwner)
            throws RepositoryAlreadyMonitoredException, EntityNotFoundException {
        addRepositoryToMonitor(requireSlug(workspaceContext), nameWithOwner);
    }

    public void addRepositoriesToMonitor(String slug, Collection<String> namesWithOwners)
            throws RepositoryAlreadyMonitoredException, EntityNotFoundException {
        for (String nameWithOwner : namesWithOwners) {
            addRepositoryToMonitor(slug, nameWithOwner);
        }
    }

    public void addRepositoriesToMonitor(WorkspaceContext workspaceContext, Collection<String> namesWithOwners)
            throws RepositoryAlreadyMonitoredException, EntityNotFoundException {
        addRepositoriesToMonitor(requireSlug(workspaceContext), namesWithOwners);
    }

    public void removeRepositoryFromMonitor(String slug, String nameWithOwner) throws EntityNotFoundException {
        transactionTemplate.executeWithoutResult(status -> {
            SyncedWorkspace workspace = requireWorkspace(slug);

            boolean gitLab =
                    sources.findActive(workspace.id(), IntegrationKind.GITLAB).isPresent();
            if (gitLab) {
                // Takes the GitLab lock, so a discovery that runs at the same time finishes first.
                if (locks.holdActive(workspace.id(), IntegrationKind.GITLAB).isEmpty()) {
                    throw new RepositoryProviderNotConnectedException(slug);
                }
            }

            if (isGitHubAppWorkspace(workspace)) {
                throw new RepositoryManagementNotAllowedException(slug);
            }

            // Read after the GitLab lock, so a monitor that a concurrent discovery added while Stop waited is seen.
            RepositoryToMonitor repositoryToMonitor =
                    monitors.monitorAt(workspace.id(), nameWithOwner).orElse(null);

            if (repositoryToMonitor == null) {
                log.debug(
                        "Skipped repository monitor removal: reason=notMonitored,"
                                + " nameWithOwner={}, workspaceId={}",
                        LoggingUtils.sanitizeForLog(nameWithOwner),
                        workspace.id());
                throw new EntityNotFoundException("Repository", nameWithOwner);
            }

            log.info(
                    "Removed repository from monitor: nameWithOwner={}, workspaceId={}",
                    LoggingUtils.sanitizeForLog(nameWithOwner),
                    workspace.id());

            MonitorRemoval removal = removalOf(repositoryToMonitor, false);
            unusedRepositories.lockForRemoval(removal.repositoryIds());
            if (gitLab) {
                if (!stops.stop(workspace.id(), repositoryToMonitor.getNativeId(), UUID.randomUUID())) {
                    throw new RepositoryProviderNotConnectedException(slug);
                }
            }
            // A GitLab Stop keeps the work the workspace indexed; Remove on the stopped project releases it.
            deleteRepositoryMonitor(workspace.id(), removal.monitorId(), gitLab);
            removal.repositoryIds().forEach(unusedRepositories::deleteIfUnused);
        });
    }

    public void removeRepositoryFromMonitor(WorkspaceContext workspaceContext, String nameWithOwner)
            throws EntityNotFoundException {
        removeRepositoryFromMonitor(requireSlug(workspaceContext), nameWithOwner);
    }

    /**
     * Stops a repository that the tool deleted, also if the workspace is suspended, and erases the words of its work. A
     * workspace that stopped it before has only the words left.
     *
     * @param providerId the server of the repository, or null if none is stored, and then no words of it are stored
     */
    @Transactional
    public void removeDeletedRepository(
            long workspaceId, IntegrationKind tool, @Nullable Long providerId, long nativeId) {
        // Another tool can have a repository with the same ID.
        if (workspaceLocks.lock(workspaceId).isEmpty()
                || locks.holdActive(workspaceId, tool).isEmpty()) return;
        removeMonitors(
                workspaceId,
                monitors.monitorOf(workspaceId, nativeId).stream()
                        .map(monitor -> removalOf(monitor, false))
                        .toList());
        if (providerId != null) {
            eventPublisher.publishEvent(new RepositoryDeletedInToolEvent(workspaceId, providerId, nativeId));
        }
    }

    /** A removal keeps the native repository id carried by the payload; null only for a payload that omitted it. */
    public record RepositoryRemoval(@Nullable Long nativeId, String nameWithOwner) {}

    /**
     * Provider events preserve the native identity; a reused path is not the removed repository. A removal for an
     * installation that the workspace no longer uses changes nothing. The erasure of the ended connection takes the
     * repository later, or the first sync of the next connection removes what its installation does not cover.
     */
    @Transactional
    public void removeRepositoryMonitorsForInstallation(long installationId, List<RepositoryRemoval> repositories) {
        // It can be suspended: the inbox does not keep an event of the installation for the resume. A purged one has no
        // active installation, which the fence below needs.
        var workspaceOpt = recorded.findInstallationWorkspaceId(installationId).flatMap(workspaceLocks::lock);
        if (workspaceOpt.isEmpty()) {
            return;
        }
        SyncedWorkspace workspace = workspaceOpt.get();
        Long workspaceId = workspace.id();
        Set<Long> nativeIds = new LinkedHashSet<>();
        for (var repository : repositories) {
            Long nativeId = repository.nativeId();
            // A path can have been reused since the event. An omitted ID cannot authorize removal.
            if (nativeId == null) {
                log.warn(
                        "Skipped repository removal: reason=missingNativeId, installationId={}, workspaceId={},"
                                + " repoName={}",
                        installationId,
                        workspaceId,
                        LoggingUtils.sanitizeForLog(repository.nameWithOwner()));
            } else {
                nativeIds.add(nativeId);
            }
        }
        if (nativeIds.isEmpty()) {
            return;
        }
        // The workspace may only have used this installation before, and another one may own its monitors now.
        if (installations.fenceActiveInstallation(workspaceId, installationId).isEmpty()) {
            log.info(
                    "Skipped repository removal: reason=installationNotConnected, installationId={}, workspaceId={}",
                    installationId,
                    workspaceId);
            return;
        }
        List<MonitorRemoval> removals = nativeIds.stream()
                .flatMap(nativeId -> monitors.monitorOf(workspaceId, nativeId).stream())
                .map(monitor -> removalOf(monitor, false))
                .toList();
        if (removals.size() < nativeIds.size()) {
            log.debug(
                    "Skipped repository removals: reason=notMonitored, workspaceId={}, count={}",
                    workspaceId,
                    nativeIds.size() - removals.size());
        }
        removeMonitors(workspaceId, removals);
    }

    /**
     * A monitor to remove and the mirrored repositories that can lose their last use by it. A withdrawal, unlike a
     * stopped monitor, also removes the history, so the workspace keeps nothing of the repository.
     */
    private record MonitorRemoval(long monitorId, List<Long> repositoryIds, boolean withdrawal) {}

    private MonitorRemoval removalOf(RepositoryToMonitor monitor, boolean withdrawal) {
        long monitorId = monitor.getId();
        return new MonitorRemoval(monitorId, monitorSources.removalRepositoryIds(monitorId), withdrawal);
    }

    /** A caller passes all removals of its transaction in one call: {@link UnusedRepositories#lockForRemoval}. */
    private void removeMonitors(long workspaceId, List<MonitorRemoval> removals) {
        unusedRepositories.lockForRemoval(removals.stream()
                .flatMap(removal -> removal.repositoryIds().stream())
                .toList());
        for (MonitorRemoval removal : removals) {
            if (removal.withdrawal()) {
                eventPublisher.publishEvent(
                        new RepositoryWithdrawnFromWorkspaceEvent(workspaceId, removal.repositoryIds()));
            }
            deleteRepositoryMonitor(workspaceId, removal.monitorId(), false);
            removal.repositoryIds().forEach(unusedRepositories::deleteIfUnused);
        }
    }

    void withdrawExcludedRepository(long workspaceId, long nativeId) {
        // A workspace deleted since the caller looked keeps nothing.
        if (workspaceLocks.lock(workspaceId).isEmpty()) return;
        // Asked again under the workspace lock: the destination may have been replaced since the caller looked.
        if (!isExcludedAtSource(workspaceId, nativeId)) return;
        monitors.monitorOf(workspaceId, nativeId).ifPresent(monitor -> {
            log.info("Removed an excluded repository from a workspace: workspaceId={}", workspaceId);
            removeMonitors(workspaceId, List.of(removalOf(monitor, true)));
        });
    }

    /** The same ID at another provider or server is another repository, also after the workspace disconnected. */
    private boolean isExcludedAtSource(long workspaceId, long nativeId) {
        return workspaceScopeFilter.exclusionsOf(nativeId).stream()
                .anyMatch(excluded -> recorded.findLastActive(workspaceId)
                        .filter(source -> source.kind() == excluded.kind() && source.isAt(excluded.serverUrl()))
                        .isPresent());
    }

    @Transactional
    public Optional<SyncedWorkspace> removeAllRepositoriesFromMonitor(long installationId, boolean deleteRepositories) {
        return removeAllRepositoriesInTransaction(installationId, deleteRepositories);
    }

    private Optional<SyncedWorkspace> removeAllRepositoriesInTransaction(
            long installationId, boolean deleteRepositories) {
        var workspaceOpt = recorded.findInstallationWorkspaceId(installationId).flatMap(workspaceLocks::lockActive);
        workspaceOpt.ifPresent(workspace -> removeMonitors(
                workspace.id(),
                monitors.monitors(workspace.id()).stream()
                        .map(monitor -> deleteRepositories
                                ? removalOf(monitor, false)
                                : new MonitorRemoval(monitor.getId(), List.of(), false))
                        .toList()));
        return workspaceOpt;
    }

    /** Monitors a repository that GitHub added to the installation in use, also while the workspace is suspended. */
    @Transactional
    public void ensureRepositoryAndMonitorFromSnapshot(
            long installationId, InstallationRepositoryListing.InstallationRepository snapshot, Instant observedAt) {
        if (StringUtils.isBlank(snapshot.nameWithOwner())) {
            return;
        }

        var workspaceOpt = recorded.findInstallationWorkspaceId(installationId).flatMap(workspaceLocks::lock);
        if (workspaceOpt.isEmpty()) {
            return;
        }

        SyncedWorkspace workspace = workspaceOpt.get();
        Long workspaceId = workspace.id();

        var credential = installations
                .fenceActiveInstallation(workspaceId, installationId)
                .map(token -> new Credential(
                        token.connectionId(), token.credentialGeneration(), token.lifecycleGeneration(), null))
                .orElse(null);
        if (credential == null) return;

        Long providerId = identityProviders
                .findId(IdentityProviderType.GITHUB, GITHUB_SERVER_URL)
                .orElseThrow(() -> new IllegalStateException(
                        "GitHub is not set up on this instance. Ask your" + " instance operator to set it up."));

        // The inbox timestamp orders this payload. Only a pre-request generation can restore access.
        var read = new ReadersRead(workspaceId, null, snapshot.id(), providerId, -1L, observedAt, credential);
        if (ensureRepositoryFromSnapshot(
                workspace, read, snapshot.nameWithOwner(), snapshot.name(), snapshot.isPrivate())) {
            ensureRepositoryMonitorInternal(workspace, snapshot.id(), snapshot.nameWithOwner(), true);
        }
    }

    /**
     * Enumerate all repositories available to the installation when repository selection is ALL and
     * ensure monitors exist.
     *
     * @param installationId the GitHub App installation ID
     * @param protectedRepositories repositories to keep even if not in installation (can be null)
     * @param deferSync if true, skip immediate sync (use during provisioning when activation will
     *     sync in bulk)
     */
    @Transactional(propagation = Propagation.NEVER)
    public boolean ensureAllInstallationRepositoriesCovered(
            long installationId, @Nullable Collection<String> protectedRepositories, boolean deferSync) {
        // Empty for a paused workspace, and while GitHub suspends the installation.
        var captured = readTransactionTemplate.execute(status -> captureInstallation(installationId));
        if (captured == null || captured.isEmpty()) return false;
        long workspaceId = captured.orElseThrow().workspaceId();
        var authority = captured.orElseThrow().connection();
        Long providerId = identityProviders
                .findId(IdentityProviderType.GITHUB, GITHUB_SERVER_URL)
                .orElseThrow();
        var reads = observations.capture(workspaceId, providerId, null);
        var snapshots = installationRepositories.enumerate(installationId);
        if (snapshots.isEmpty()) {
            log.warn(
                    "Skipped repository enumeration: reason=noDataReturned, installationId={}, workspaceId={}",
                    installationId,
                    workspaceId);
            return false;
        }
        return Boolean.TRUE.equals(transactionTemplate.execute(status -> {
            var workspace = workspaceLocks.lockActive(workspaceId).orElse(null);
            if (workspace == null) {
                discardedEnumeration(installationId, workspaceId, authority, "workspaceChanged");
                return false;
            }
            boolean unchanged = locks.holdActive(workspaceId, IntegrationKind.GITHUB)
                    .filter(held -> held.fencingToken().connectionId() == authority.connectionId())
                    .filter(held -> held.fencingToken().lifecycleGeneration()
                            == authority.fencingToken().lifecycleGeneration())
                    .filter(held -> held.version() == authority.version())
                    .flatMap(held -> sources.findActive(workspaceId, IntegrationKind.GITHUB))
                    .filter(source -> InstallationFacts.installationOf(source).equals(Optional.of(installationId)))
                    .isPresent();
            if (!unchanged) {
                discardedEnumeration(installationId, workspaceId, authority, "connectionChanged");
                return false;
            }
            reconcileInstallationRepositories(
                    workspace, installationId, reads, snapshots, protectedRepositories, deferSync);
            return true;
        }));
    }

    /** The connection that an enumeration of the installation's repositories was started for. */
    private record CapturedInstallation(long workspaceId, ActiveConnection connection) {}

    private Optional<CapturedInstallation> captureInstallation(long installationId) {
        return recorded.findInstallationWorkspaceId(installationId)
                .flatMap(workspaceId -> sources.findForRequests(workspaceId)
                        .filter(source ->
                                InstallationFacts.installationOf(source).equals(Optional.of(installationId)))
                        .map(source -> new CapturedInstallation(workspaceId, source)));
    }

    private void discardedEnumeration(
            long installationId, long workspaceId, ActiveConnection authority, String reason) {
        log.info(
                "Skipped repository enumeration result: reason={}, installationId={}, workspaceId={}, connectionId={}",
                reason,
                installationId,
                workspaceId,
                authority.connectionId());
    }

    private void reconcileInstallationRepositories(
            SyncedWorkspace workspace,
            long installationId,
            RepositoryReads reads,
            List<InstallationRepositoryListing.InstallationRepository> snapshots,
            @Nullable Collection<String> protectedRepositories,
            boolean deferSync) {
        List<RepositoryToMonitor> stored = monitors.monitors(workspace.id());
        Set<Long> monitoredIds =
                stored.stream().map(RepositoryToMonitor::getNativeId).collect(Collectors.toSet());

        Set<Long> listedIds = snapshots.stream()
                .map(InstallationRepositoryListing.InstallationRepository::id)
                .collect(Collectors.toSet());
        // Only its ID takes a monitored repository away. One that has nothing but the excluded name keeps its monitor.
        Set<Long> excludedIds = monitoredIds.stream()
                .filter(id -> !workspaceScopeFilter.exclusionsOf(id).isEmpty())
                .collect(Collectors.toSet());
        Set<String> protectedNames = protectedRepositories == null
                ? Set.of()
                : protectedRepositories.stream()
                        .filter(name -> !StringUtils.isBlank(name))
                        .filter(name -> workspaceScopeFilter.isRepositoryAllowed(name))
                        .map(name -> name.toLowerCase(Locale.ENGLISH))
                        .collect(Collectors.toSet());

        // Removal runs first so a path the installation now uses for another repository is free before it is
        // monitored. A monitor with a native id is kept by that id, so a renamed repository keeps its monitor.
        // The allow-lists decide what is synced, not what the installation covers, so they remove no monitor.
        List<MonitorRemoval> removals = stored.stream()
                .filter(monitor -> !StringUtils.isBlank(monitor.getNameWithOwner()))
                .filter(monitor -> {
                    String name = monitor.getNameWithOwner().toLowerCase(Locale.ENGLISH);
                    Long id = monitor.getNativeId();
                    boolean listed = listedIds.contains(id);
                    return excludedIds.contains(id) || (!listed && !protectedNames.contains(name));
                })
                .map(monitor -> removalOf(monitor, excludedIds.contains(monitor.getNativeId())))
                .toList();
        removeMonitors(workspace.id(), removals);

        // A repository outside the allow-lists gets no monitor and no mirror row. If it has a monitor, it takes its
        // current name, and that name keeps it out of the sync.
        List<InstallationRepositoryListing.InstallationRepository> recorded = snapshots.stream()
                .filter(snapshot -> monitoredIds.contains(snapshot.id())
                        ? !excludedIds.contains(snapshot.id())
                        : workspaceScopeFilter.isRepositoryAllowed(snapshot.nameWithOwner())
                                && !workspaceScopeFilter.refusesNew(snapshot.nameWithOwner(), snapshot.id()))
                .sorted(Comparator.comparingLong(InstallationRepositoryListing.InstallationRepository::id))
                .toList();
        if (recorded.size() < snapshots.size()) {
            log.debug(
                    "Filtered repositories during enumeration: recorded={}, total={}, installationId={}",
                    recorded.size(),
                    snapshots.size(),
                    installationId);
        }

        recorded.forEach(snapshot -> {
            if (ensureRepositoryFromSnapshot(
                    workspace,
                    reads.forRepository(snapshot.id()),
                    snapshot.nameWithOwner(),
                    snapshot.name(),
                    snapshot.isPrivate())) {
                ensureRepositoryMonitorInternal(workspace, snapshot.id(), snapshot.nameWithOwner(), deferSync);
            }
        });
    }

    private void persistRepositoryMonitor(
            SyncedWorkspace workspace, String nameWithOwner, long nativeId, boolean deferSync) {
        RepositoryToMonitor monitor = monitorCommands.add(workspace.id(), nameWithOwner, nativeId);
        eventPublisher.publishEvent(new RepositoryMonitoringChangedEvent(
                workspace.id(), monitorSources.sourceRepositoryIds(monitor.getId())));
        announceRepositoryMonitor(workspace, monitor, deferSync);
    }

    private void announceRepositoryMonitor(SyncedWorkspace workspace, RepositoryToMonitor monitor, boolean deferSync) {
        if (deferSync) {
            log.debug(
                    "Persisted repository with deferred sync: repoName={}",
                    LoggingUtils.sanitizeForLog(monitor.getNameWithOwner()));
            return;
        }
        Optional<IntegrationKind> source =
                sources.findActive(monitor.getWorkspaceId()).map(ActiveConnection::kind);
        if (workspaceScopeFilter.mayMonitor(workspace.accountLogin(), source.orElse(null), monitor)) {
            // Sync the just-persisted target through the bound kind's trigger (async, looked up
            // by monitor id). No trigger for the active kind = no sync wiring, not an error.
            source.ifPresent(kind -> {
                WorkspaceDataSyncTrigger trigger = dataSyncTriggers.get(kind);
                if (trigger != null) {
                    trigger.syncSingleSyncTarget(monitor.getId());
                } else {
                    log.debug(
                            "Skipped single-target sync: reason=noTriggerForKind," + " repoName={}, kind={}",
                            LoggingUtils.sanitizeForLog(monitor.getNameWithOwner()),
                            kind);
                }
            });
        } else {
            log.debug(
                    "Persisted repository without sync: reason=filteredByScope, repoName={}",
                    LoggingUtils.sanitizeForLog(monitor.getNameWithOwner()));
        }
    }

    private void deleteRepositoryMonitor(long workspaceId, long monitorId, boolean retainIndex) {
        List<Long> repositoryIds = monitorSources.removalRepositoryIds(monitorId);
        monitorCommands.remove(workspaceId, monitorId);
        if (!retainIndex) {
            journal.record(
                    PrivacyJournalKind.REPOSITORY_REMOVED, Map.of("workspaceId", workspaceId, "monitorId", monitorId));
        }
        eventPublisher.publishEvent(new RepositoryMonitoringChangedEvent(workspaceId, repositoryIds, retainIndex));
    }

    /**
     * Callers hold the workspace lock and have recorded the snapshot on the mirrored repository. The
     * provider-stable id finds the monitor. The monitor takes the installation's path when no other monitor holds it.
     */
    private void ensureRepositoryMonitorInternal(
            SyncedWorkspace workspace, long nativeId, String nameWithOwner, boolean deferSync) {
        Long workspaceId = workspace.id();
        var existing = monitors.monitorOf(workspaceId, nativeId);
        if (existing.isEmpty()) {
            if (monitors.monitorsPath(workspaceId, nameWithOwner)) {
                log.warn(
                        "Skipped repository monitor: reason=nameHeldByAnotherMonitor, workspaceId={}, nativeId={}",
                        workspaceId,
                        nativeId);
                return;
            }
            persistRepositoryMonitor(workspace, nameWithOwner, nativeId, deferSync);
            return;
        }

        RepositoryToMonitor monitor = existing.get();
        boolean renamed = !nameWithOwner.equals(monitor.getNameWithOwner());
        if (renamed && monitors.monitorsPathElsewhere(workspaceId, nameWithOwner, monitor.getId())) {
            log.warn(
                    "Skipped repository monitor re-key: reason=nameHeldByAnotherMonitor, workspaceId={},"
                            + " syncTargetId={}, nativeId={}",
                    workspaceId,
                    monitor.getId(),
                    nativeId);
            renamed = false;
        }
        if (renamed) {
            log.info(
                    "Re-keyed repository monitor to the installation's path: workspaceId={}, syncTargetId={},"
                            + " oldName={}, newName={}",
                    workspaceId,
                    monitor.getId(),
                    LoggingUtils.sanitizeForLog(monitor.getNameWithOwner()),
                    LoggingUtils.sanitizeForLog(nameWithOwner));
            monitorCommands.rename(workspaceId, monitor.getId(), nameWithOwner);
        }
        eventPublisher.publishEvent(new MonitoredRepositoriesConfirmedEvent(
                workspaceId, monitorSources.sourceRepositoryIds(monitor.getId())));
    }

    /** Whether the mirrored repository with this id now has the snapshot's path. */
    private boolean ensureRepositoryFromSnapshot(
            SyncedWorkspace workspace, ReadersRead read, String nameWithOwner, String name, boolean isPrivate) {
        if (StringUtils.isBlank(nameWithOwner)) {
            return false;
        }
        var patch = RepositoryObservationStore.path(nameWithOwner, name, GITHUB_SERVER_URL + "/" + nameWithOwner);
        if (workspace.organizationId() != null) patch.put("organization_id", workspace.organizationId());
        var observation =
                isPrivate ? Observation.read(read, Repository.Visibility.PRIVATE, patch) : Observation.metadata(patch);
        boolean recorded = observations.observe(read, observation).applied();
        if (!recorded) {
            log.warn(
                    "Skipped repository from installation: reason=observationStale, workspaceId={},"
                            + " nativeId={}, repoName={}",
                    workspace.id(),
                    read.repositoryNativeId(),
                    LoggingUtils.sanitizeForLog(nameWithOwner));
        }
        return recorded;
    }

    private SyncedWorkspace requireWorkspace(String slug) {
        if (StringUtils.isBlank(slug)) {
            throw new IllegalArgumentException("Workspace slug must not be blank.");
        }
        return workspaceLookup.findBySlug(slug).orElseThrow(() -> new EntityNotFoundException("Workspace", slug));
    }

    private String requireSlug(WorkspaceContext workspaceContext) {
        Objects.requireNonNull(workspaceContext, "WorkspaceContext must not be null");
        String slug = workspaceContext.slug();
        if (StringUtils.isBlank(slug)) {
            throw new IllegalArgumentException("Workspace context slug must not be blank.");
        }
        return slug;
    }

    private boolean isGitHubAppWorkspace(SyncedWorkspace workspace) {
        return sources.findActive(workspace.id())
                .filter(source -> source.authMode() == AuthMode.INSTALLATION_APP)
                .isPresent();
    }
}
