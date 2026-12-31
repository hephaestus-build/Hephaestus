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
import de.tum.cit.aet.hephaestus.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.integrations.github.installation.InstallationRepositoryListing;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore.Observation;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.events.RepositoryDeletedInToolEvent;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoriesConfirmedEvent;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorSources;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.Credential;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReadersRead;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.RepositoryReads;
import de.tum.cit.aet.hephaestus.work.spi.StoppedRepositories;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.work.sync.SyncRuns;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryExcludedFromWorkspacesEvent;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import io.micrometer.common.util.StringUtils;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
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
    private final WorkspaceProviderAccounts accounts;

    private final WorkspaceLookup workspaceLookup;
    private final WorkspaceRepositoryMonitors monitors;
    private final RepositoryMonitorSources monitorSources;
    private final RepositoryMonitorCommands monitorCommands;
    private final UnusedRepositories unusedRepositories;
    private final IdentityProviderLookup identityProviders;

    private final WorkspaceScopeFilter workspaceScopeFilter;

    private final InstallationRepositoryListing installationRepositories;
    private final ApplicationEventPublisher eventPublisher;

    private final ActiveConnections sources;
    private final RecordedConnections recorded;
    private final ConnectionLocks locks;
    private final SyncRunFence fence;
    private final ActiveGitLabStops stops;
    private final StoppedRepositories stoppedRepositories;
    private final InstallationConnections installations;
    private final TransactionTemplate transactionTemplate;
    private final TransactionTemplate readTransactionTemplate;
    private final ManualRepositoryMonitorService manualAdds;

    public WorkspaceRepositoryMonitorService(
            WorkspaceLocks workspaceLocks,
            WorkspaceProviderAccounts accounts,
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
            SyncRunFence fence,
            ActiveGitLabStops stops,
            StoppedRepositories stoppedRepositories,
            InstallationConnections installations,
            InstallationRepositoryListing installationRepositories,
            ApplicationEventPublisher eventPublisher,
            TransactionTemplate transactionTemplate,
            ManualRepositoryMonitorService manualAdds,
            PrivacyJournal journal,
            RepositoryObservationStore observations) {
        this.observations = observations;
        this.journal = journal;
        this.manualAdds = manualAdds;
        this.workspaceLocks = workspaceLocks;
        this.accounts = accounts;
        this.workspaceLookup = workspaceLookup;
        this.monitors = monitors;
        this.monitorSources = monitorSources;
        this.monitorCommands = monitorCommands;
        this.unusedRepositories = unusedRepositories;
        this.identityProviders = identityProviders;
        this.workspaceScopeFilter = workspaceScopeFilter;
        this.sources = sources;
        this.recorded = recorded;
        this.locks = locks;
        this.fence = fence;
        this.stops = stops;
        this.stoppedRepositories = stoppedRepositories;
        this.installations = installations;
        this.installationRepositories = installationRepositories;
        this.eventPublisher = eventPublisher;
        this.transactionTemplate = transactionTemplate;
        this.readTransactionTemplate = new TransactionTemplate(
                Objects.requireNonNull(transactionTemplate.getTransactionManager()), transactionTemplate);
        this.readTransactionTemplate.setReadOnly(true);
    }

    public void addRepositoryToMonitor(String slug, long connectionId, String nameWithOwner)
            throws RepositoryAlreadyMonitoredException, EntityNotFoundException {
        addRepositoryToMonitor(slug, connectionId, nameWithOwner, null);
    }

    /**
     * @param expectedNativeId the repository that the admin chose; another one at this path is refused. Null if the path
     *     alone names it
     */
    public void addRepositoryToMonitor(
            String slug, long connectionId, String nameWithOwner, @Nullable Long expectedNativeId)
            throws RepositoryAlreadyMonitoredException, EntityNotFoundException {
        SyncedWorkspace workspace = requireWorkspace(slug);
        RepositoryToMonitor monitor = manualAdds.add(workspace, connectionId, nameWithOwner, expectedNativeId);
        log.info(
                "Added repository to monitor: nameWithOwner={}, workspaceId={}",
                LoggingUtils.sanitizeForLog(nameWithOwner),
                workspace.id());
        announceRepositoryMonitor(workspace, monitor, false);
    }

    public void addRepositoryToMonitor(WorkspaceContext workspaceContext, long connectionId, String nameWithOwner)
            throws RepositoryAlreadyMonitoredException, EntityNotFoundException {
        addRepositoryToMonitor(requireSlug(workspaceContext), connectionId, nameWithOwner);
    }

    public void removeRepositoryFromMonitor(String slug, long connectionId, String nameWithOwner)
            throws EntityNotFoundException {
        removeRepositoryFromMonitor(slug, connectionId, nameWithOwner, null);
    }

    /**
     * @param expectedMonitorId the selection that the admin decided on; a later one of the same path is refused. Null if
     *     any current one may go
     */
    public void removeRepositoryFromMonitor(
            String slug, long connectionId, String nameWithOwner, @Nullable Long expectedMonitorId)
            throws EntityNotFoundException {
        transactionTemplate.executeWithoutResult(status -> {
            SyncedWorkspace workspace = requireWorkspace(slug);

            var source = sources.findActive(workspace.id(), connectionId)
                    .orElseThrow(() -> new RepositoryProviderNotConnectedException(slug));
            if (locks.hold(workspace.id(), source.fencingToken()).isEmpty()) {
                throw new RepositoryProviderNotConnectedException(slug);
            }
            boolean gitLab = IntegrationKind.GITLAB.equals(source.kind());
            if (source.authMode() == AuthMode.INSTALLATION_APP) {
                throw new RepositoryManagementNotAllowedException(slug);
            }

            // Read after the GitLab lock, so a monitor that a concurrent discovery added while Stop waited is seen.
            RepositoryToMonitor repositoryToMonitor = monitors.monitorAt(
                            workspace.id(), source.connectionId(), nameWithOwner)
                    .orElse(null);

            if (repositoryToMonitor == null) {
                log.debug(
                        "Skipped repository monitor removal: reason=notMonitored,"
                                + " nameWithOwner={}, workspaceId={}",
                        LoggingUtils.sanitizeForLog(nameWithOwner),
                        workspace.id());
                throw new EntityNotFoundException("Repository", nameWithOwner);
            }
            if (expectedMonitorId != null && !expectedMonitorId.equals(repositoryToMonitor.getId())) {
                throw new RepositorySelectionChangedException();
            }

            log.info(
                    "Removed repository from monitor: nameWithOwner={}, workspaceId={}",
                    LoggingUtils.sanitizeForLog(nameWithOwner),
                    workspace.id());

            MonitorRemoval removal = removalOf(repositoryToMonitor, false);
            unusedRepositories.lockForRemoval(removal.repositoryIds());
            if (gitLab) {
                if (!stops.stop(workspace.id(), connectionId, repositoryToMonitor.getNativeId(), UUID.randomUUID())) {
                    throw new RepositoryProviderNotConnectedException(slug);
                }
            }
            // A GitLab Stop keeps the work the workspace indexed; Remove on the stopped project releases it.
            deleteRepositoryMonitor(workspace.id(), removal, gitLab);
            removal.repositoryIds().forEach(unusedRepositories::deleteIfUnused);
        });
    }

    public void removeRepositoryFromMonitor(WorkspaceContext workspaceContext, long connectionId, String nameWithOwner)
            throws EntityNotFoundException {
        removeRepositoryFromMonitor(requireSlug(workspaceContext), connectionId, nameWithOwner);
    }

    /**
     * Stops a repository that the tool deleted, also if the workspace is suspended, and erases the words of its work. A
     * workspace that stopped it before has only the words left.
     *
     * @param providerId the server of the repository, or null if none is stored, and then no words of it are stored
     */
    @Transactional
    public void removeDeletedRepository(long workspaceId, long connectionId, @Nullable Long providerId, long nativeId) {
        // Another tool can have a repository with the same ID.
        if (providerId == null || workspaceLocks.lock(workspaceId).isEmpty()) return;
        var source = sources.findActive(workspaceId, connectionId)
                .filter(active -> identityProviders
                        .findId(active.kind().scmProviderType(), active.serverUrl())
                        .filter(providerId::equals)
                        .isPresent())
                .orElse(null);
        if (source == null || locks.hold(workspaceId, source.fencingToken()).isEmpty()) return;
        removeMonitors(
                workspaceId,
                monitors.monitorOf(workspaceId, source.connectionId(), nativeId).stream()
                        .map(monitor -> removalOf(monitor, false))
                        .toList());
        eventPublisher.publishEvent(new RepositoryDeletedInToolEvent(workspaceId, providerId, nativeId));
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
        var installation = installations.fenceActiveInstallation(workspaceId, installationId);
        if (installation.isEmpty()) {
            log.info(
                    "Skipped repository removal: reason=installationNotConnected, installationId={}, workspaceId={}",
                    installationId,
                    workspaceId);
            return;
        }
        List<MonitorRemoval> removals = nativeIds.stream()
                .flatMap(nativeId ->
                        monitors
                                .monitorOf(
                                        workspaceId, installation.orElseThrow().connectionId(), nativeId)
                                .stream())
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
    private record MonitorRemoval(long monitorId, long connectionId, List<Long> repositoryIds, boolean withdrawal) {}

    private MonitorRemoval removalOf(RepositoryToMonitor monitor, boolean withdrawal) {
        long monitorId = monitor.getId();
        return new MonitorRemoval(
                monitorId, monitor.getConnectionId(), monitorSources.removalRepositoryIds(monitorId), withdrawal);
    }

    /** A caller passes all removals of its transaction in one call: {@link UnusedRepositories#lockForRemoval}. */
    private void removeMonitors(long workspaceId, List<MonitorRemoval> removals) {
        unusedRepositories.lockForRemoval(removals.stream()
                .flatMap(removal -> removal.repositoryIds().stream())
                .toList());
        for (MonitorRemoval removal : removals) {
            if (removal.withdrawal()) {
                eventPublisher.publishEvent(new RepositoryWithdrawnFromWorkspaceEvent(
                        workspaceId, removal.connectionId(), removal.repositoryIds()));
            }
            deleteRepositoryMonitor(workspaceId, removal, false);
            removal.repositoryIds().forEach(unusedRepositories::deleteIfUnused);
        }
    }

    void withdrawExcludedRepository(long workspaceId, RepositoryExcludedFromWorkspacesEvent event) {
        long nativeId = event.nativeId();
        // A workspace deleted since the caller looked keeps nothing.
        if (workspaceLocks.lock(workspaceId).isEmpty()) return;
        // Asked again under the workspace lock: the destination may have been replaced since the caller looked.
        if (!ExcludedRepositoryWithdrawalService.stillExcluded(workspaceScopeFilter, event)) return;
        var removals = recorded.findAll(workspaceId).stream()
                .filter(source -> source.kind().equals(event.kind()) && source.isAt(event.serverUrl()))
                .flatMap(source -> monitors.monitorOf(workspaceId, source.connectionId(), nativeId).stream())
                .map(monitor -> removalOf(monitor, true))
                .toList();
        if (!removals.isEmpty()) removeMonitors(workspaceId, removals);
    }

    @Transactional
    public Optional<SyncedWorkspace> removeAllRepositoriesFromMonitor(long installationId, boolean deleteRepositories) {
        var workspaceOpt = recorded.findInstallationWorkspaceId(installationId).flatMap(workspaceLocks::lockActive);
        workspaceOpt.ifPresent(workspace -> installations
                .fenceActiveInstallation(workspace.id(), installationId)
                .ifPresent(grant -> {
                    var removals = monitors.monitors(workspace.id()).stream()
                            .filter(monitor -> monitor.getConnectionId() == grant.connectionId())
                            .map(monitor -> removalOf(monitor, false))
                            .toList();
                    if (deleteRepositories) {
                        removeMonitors(workspace.id(), removals);
                    } else {
                        removals.forEach(removal -> deleteRepositoryMonitor(workspace.id(), removal, false));
                    }
                }));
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
        if (credential == null
                || stoppedInstallationRepositories(workspaceId, credential.connectionId())
                        .contains(snapshot.id())) return;

        Long providerId = identityProviders
                .findId(IdentityProviderType.GITHUB, GITHUB_SERVER_URL)
                .orElseThrow(() -> new IllegalStateException(
                        "GitHub is not set up on this instance. Ask your" + " instance operator to set it up."));

        // The inbox timestamp orders this payload. Only a pre-request generation can restore access.
        var read = new ReadersRead(workspaceId, null, snapshot.id(), providerId, -1L, observedAt, credential);
        if (ensureRepositoryFromSnapshot(
                accounts.organizationId(workspaceId, credential.connectionId()).orElse(null),
                read,
                snapshot.nameWithOwner(),
                snapshot.name(),
                snapshot.isPrivate())) {
            ensureRepositoryMonitorInternal(
                    workspace, credential.connectionId(), snapshot.id(), snapshot.nameWithOwner(), true);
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
        var reads = observations.capture(workspaceId, providerId, authority.connectionId(), null);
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
            boolean unchanged = locks.hold(workspaceId, authority.fencingToken())
                    .filter(held -> held.version() == authority.version())
                    .flatMap(held -> sources.findForRequests(workspaceId, authority.connectionId()))
                    .filter(source -> InstallationFacts.installationOf(source).equals(Optional.of(installationId)))
                    .isPresent();
            if (!unchanged) {
                discardedEnumeration(installationId, workspaceId, authority, "connectionChanged");
                return false;
            }
            fence.check();
            reconcileInstallationRepositories(
                    workspace,
                    authority.connectionId(),
                    installationId,
                    reads,
                    snapshots,
                    protectedRepositories,
                    deferSync);
            return true;
        }));
    }

    /** The connection that an enumeration of the installation's repositories was started for. */
    private record CapturedInstallation(long workspaceId, ActiveConnection connection) {}

    private Optional<CapturedInstallation> captureInstallation(long installationId) {
        return recorded.findInstallationWorkspaceId(installationId).flatMap(workspaceId -> {
            var matching = sources.activeSources(workspaceId).stream()
                    .filter(source -> InstallationFacts.installationOf(source).equals(Optional.of(installationId)))
                    .toList();
            if (matching.size() != 1) return Optional.empty();
            var selected = matching.getFirst();
            return sources.findForRequests(workspaceId, selected.connectionId())
                    .filter(source -> source.equals(selected))
                    .map(source -> new CapturedInstallation(workspaceId, source));
        });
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

    // An upgrade can leave an exclusion even when the original monitor had no provable owner.
    private Set<Long> stoppedInstallationRepositories(long workspaceId, long connectionId) {
        return stoppedRepositories
                .stopped(workspaceId, connectionId, IdentityProviderType.GITHUB, GITHUB_SERVER_URL)
                .stream()
                .map(StoppedRepositories.Stop::nativeId)
                .collect(Collectors.toSet());
    }

    private void reconcileInstallationRepositories(
            SyncedWorkspace workspace,
            long connectionId,
            long installationId,
            RepositoryReads reads,
            List<InstallationRepositoryListing.InstallationRepository> snapshots,
            @Nullable Collection<String> protectedRepositories,
            boolean deferSync) {
        List<RepositoryToMonitor> stored = monitors.monitors(workspace.id()).stream()
                .filter(m -> m.getConnectionId() == connectionId)
                .toList();
        Set<Long> monitoredIds =
                stored.stream().map(RepositoryToMonitor::getNativeId).collect(Collectors.toSet());

        Set<Long> listedIds = snapshots.stream()
                .map(InstallationRepositoryListing.InstallationRepository::id)
                .collect(Collectors.toSet());
        // Only its ID takes a monitored repository away. One that has nothing but the excluded name keeps its monitor.
        Set<Long> excludedIds = monitoredIds.stream()
                .filter(workspaceScopeFilter::excludesGitHubId)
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
        var stopped = stoppedInstallationRepositories(workspace.id(), connectionId);
        List<InstallationRepositoryListing.InstallationRepository> recorded = snapshots.stream()
                .filter(snapshot -> !stopped.contains(snapshot.id()))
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

        Long organizationId =
                accounts.organizationId(workspace.id(), connectionId).orElse(null);
        recorded.forEach(snapshot -> {
            if (ensureRepositoryFromSnapshot(
                    organizationId,
                    reads.forRepository(snapshot.id()),
                    snapshot.nameWithOwner(),
                    snapshot.name(),
                    snapshot.isPrivate())) {
                ensureRepositoryMonitorInternal(
                        workspace, connectionId, snapshot.id(), snapshot.nameWithOwner(), deferSync);
            }
        });
    }

    private void persistRepositoryMonitor(
            SyncedWorkspace workspace, long connectionId, String nameWithOwner, long nativeId, boolean deferSync) {
        RepositoryToMonitor monitor = monitorCommands.add(workspace.id(), connectionId, nameWithOwner, nativeId);
        eventPublisher.publishEvent(new RepositoryMonitoringChangedEvent(
                workspace.id(), connectionId, monitorSources.sourceRepositoryIds(monitor.getId())));
        announceRepositoryMonitor(workspace, monitor, deferSync);
    }

    private void announceRepositoryMonitor(SyncedWorkspace workspace, RepositoryToMonitor monitor, boolean deferSync) {
        if (deferSync) {
            log.debug(
                    "Persisted repository with deferred sync: repoName={}",
                    LoggingUtils.sanitizeForLog(monitor.getNameWithOwner()));
            return;
        }
        var source = sources.findActive(monitor.getWorkspaceId(), monitor.getConnectionId())
                .orElse(null);
        if (source != null && workspaceScopeFilter.mayMonitor(source.accountPath(), source, monitor)) {
            eventPublisher.publishEvent(new SyncRuns.SourceAdded(workspace.id(), source.connectionId(), source.kind()));
        } else {
            log.debug(
                    "Persisted repository without sync: reason=filteredByScope, repoName={}",
                    LoggingUtils.sanitizeForLog(monitor.getNameWithOwner()));
        }
    }

    private void deleteRepositoryMonitor(long workspaceId, MonitorRemoval removal, boolean retainIndex) {
        long monitorId = removal.monitorId();
        monitorCommands.remove(workspaceId, monitorId);
        if (!retainIndex) {
            journal.record(
                    PrivacyJournalKind.REPOSITORY_REMOVED, Map.of("workspaceId", workspaceId, "monitorId", monitorId));
        }
        eventPublisher.publishEvent(new RepositoryMonitoringChangedEvent(
                workspaceId, removal.connectionId(), removal.repositoryIds(), retainIndex));
    }

    /**
     * Callers hold the workspace lock and have recorded the snapshot on the mirrored repository. The
     * provider-stable id finds the monitor. The monitor takes the installation's path when no other monitor holds it.
     */
    private void ensureRepositoryMonitorInternal(
            SyncedWorkspace workspace, long connectionId, long nativeId, String nameWithOwner, boolean deferSync) {
        Long workspaceId = workspace.id();
        var existing = monitors.monitorOf(workspaceId, connectionId, nativeId);
        if (existing.isEmpty()) {
            if (monitors.monitorsPath(workspaceId, connectionId, nameWithOwner)) {
                log.warn(
                        "Skipped repository monitor: reason=nameHeldByAnotherMonitor, workspaceId={}, nativeId={}",
                        workspaceId,
                        nativeId);
                return;
            }
            persistRepositoryMonitor(workspace, connectionId, nameWithOwner, nativeId, deferSync);
            return;
        }

        RepositoryToMonitor monitor = existing.get();
        boolean renamed = !nameWithOwner.equals(monitor.getNameWithOwner());
        if (renamed && monitors.monitorsPathElsewhere(workspaceId, connectionId, nameWithOwner, monitor.getId())) {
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
                workspaceId, connectionId, monitorSources.sourceRepositoryIds(monitor.getId())));
    }

    /** Whether the mirrored repository with this id now has the snapshot's path. */
    private boolean ensureRepositoryFromSnapshot(
            @Nullable Long organizationId, ReadersRead read, String nameWithOwner, String name, boolean isPrivate) {
        if (StringUtils.isBlank(nameWithOwner)) {
            return false;
        }
        var patch = RepositoryObservationStore.path(nameWithOwner, name, GITHUB_SERVER_URL + "/" + nameWithOwner);
        if (organizationId != null) patch.put("organization_id", organizationId);
        var observation =
                isPrivate ? Observation.read(read, Repository.Visibility.PRIVATE, patch) : Observation.metadata(patch);
        boolean recorded = observations.observe(read, observation).applied();
        if (!recorded) {
            log.warn(
                    "Skipped repository from installation: reason=observationStale, workspaceId={},"
                            + " nativeId={}, repoName={}",
                    read.scopeId(),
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
}
