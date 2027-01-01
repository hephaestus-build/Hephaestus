package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.InstallationConnections;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.Credential;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReadersRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.RepositoryReads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryObservationStore.Observation;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.common.util.StringUtils;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Reconciles an installation's repository snapshots with the monitors under the workspace and connection locks. */
@Service
@WorkspaceAgnostic("Rechecks the workspace of the installation before updating its monitors")
public class InstallationRepositoryMonitors {
    private static final Logger log = LoggerFactory.getLogger(InstallationRepositoryMonitors.class);
    private static final String GITHUB_SERVER_URL = "https://github.com";

    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceProviderAccounts accounts;
    private final RepositoryMonitors monitors;
    private final IdentityProviderLookup identityProviders;
    private final WorkspaceScopeFilter workspaceScopeFilter;
    private final ActiveConnections sources;
    private final ConnectionLocks locks;
    private final SyncRunFence fence;
    private final InstallationConnections installations;
    private final InstallationRepositoryListing installationRepositories;
    private final TransactionTemplate transactionTemplate;
    private final RepositoryObservationStore observations;
    private final WorkspaceRepositoryMonitorService changes;
    private final TransactionTemplate readTransactionTemplate;

    public InstallationRepositoryMonitors(
            WorkspaceLocks workspaceLocks,
            WorkspaceProviderAccounts accounts,
            RepositoryMonitors monitors,
            IdentityProviderLookup identityProviders,
            WorkspaceScopeFilter workspaceScopeFilter,
            ActiveConnections sources,
            ConnectionLocks locks,
            SyncRunFence fence,
            InstallationConnections installations,
            InstallationRepositoryListing installationRepositories,
            TransactionTemplate transactionTemplate,
            RepositoryObservationStore observations,
            WorkspaceRepositoryMonitorService changes) {
        this.workspaceLocks = workspaceLocks;
        this.accounts = accounts;
        this.monitors = monitors;
        this.identityProviders = identityProviders;
        this.workspaceScopeFilter = workspaceScopeFilter;
        this.sources = sources;
        this.locks = locks;
        this.fence = fence;
        this.installations = installations;
        this.installationRepositories = installationRepositories;
        this.transactionTemplate = transactionTemplate;
        this.observations = observations;
        this.changes = changes;
        this.readTransactionTemplate = new TransactionTemplate(
                Objects.requireNonNull(transactionTemplate.getTransactionManager()), transactionTemplate);
        this.readTransactionTemplate.setReadOnly(true);
    }

    /** Monitors a repository that GitHub added to the installation in use, also while the workspace is suspended. */
    @Transactional
    public void ensureRepositoryAndMonitorFromSnapshot(
            long targetWorkspace,
            long connectionId,
            long installationId,
            InstallationRepositoryListing.InstallationRepository snapshot,
            Instant observedAt) {
        if (StringUtils.isBlank(snapshot.nameWithOwner())) {
            return;
        }

        var workspaceOpt = workspaceLocks.lock(targetWorkspace);
        if (workspaceOpt.isEmpty()) {
            return;
        }

        SyncedWorkspace workspace = workspaceOpt.get();
        Long workspaceId = workspace.id();

        var credential = installations
                .fenceActiveInstallation(workspaceId, connectionId, installationId)
                .map(token -> new Credential(
                        token.connectionId(), token.credentialGeneration(), token.lifecycleGeneration(), null))
                .orElse(null);
        if (credential == null) return;

        Long serverId = identityProviders
                .findId(IdentityProviderType.GITHUB, GITHUB_SERVER_URL)
                .orElseThrow(() -> new IllegalStateException(
                        "GitHub is not set up on this instance. Ask your" + " instance operator to set it up."));

        // The inbox timestamp orders this payload. Only a pre-request generation can restore access.
        var read = new ReadersRead(workspaceId, null, snapshot.id(), serverId, -1L, observedAt, credential);
        if (ensureRepositoryFromSnapshot(
                accounts.organizationId(workspaceId, credential.connectionId()).orElse(null),
                read,
                snapshot.nameWithOwner(),
                snapshot.name(),
                snapshot.isPrivate())) {
            changes.ensureMonitor(workspace, credential.connectionId(), snapshot.id(), snapshot.nameWithOwner(), true);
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
            long workspaceId,
            long connectionId,
            long installationId,
            @Nullable Collection<String> protectedRepositories,
            boolean deferSync) {
        // Empty for a paused workspace, and while GitHub suspends the installation.
        var captured = readTransactionTemplate.execute(
                status -> captureInstallation(workspaceId, connectionId, installationId));
        if (captured == null || captured.isEmpty()) return false;
        var authority = captured.orElseThrow().connection();
        Long serverId = identityProviders
                .findId(IdentityProviderType.GITHUB, GITHUB_SERVER_URL)
                .orElseThrow();
        var reads = observations.capture(workspaceId, serverId, authority.connectionId(), null);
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
                    .flatMap(held -> installations.selectionGeneration(workspaceId, authority.connectionId()))
                    .filter(generation -> generation == captured.orElseThrow().selectionGeneration())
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
    private record CapturedInstallation(long workspaceId, ActiveConnection connection, long selectionGeneration) {}

    private Optional<CapturedInstallation> captureInstallation(
            long workspaceId, long connectionId, long installationId) {
        return sources.findForRequests(workspaceId, connectionId)
                .filter(source -> InstallationFacts.installationOf(source).equals(Optional.of(installationId)))
                .flatMap(source -> installations
                        .selectionGeneration(workspaceId, connectionId)
                        .map(generation -> new CapturedInstallation(workspaceId, source, generation)));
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
            long connectionId,
            long installationId,
            RepositoryReads reads,
            List<InstallationRepositoryListing.InstallationRepository> snapshots,
            @Nullable Collection<String> protectedRepositories,
            boolean deferSync) {
        List<RepositoryMonitor> stored = monitors.ofWorkspace(workspace.id()).stream()
                .filter(m -> m.connectionId() == connectionId)
                .toList();
        Set<Long> monitoredIds =
                stored.stream().map(RepositoryMonitor::nativeId).collect(Collectors.toSet());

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
        var removals = stored.stream()
                .filter(monitor -> !StringUtils.isBlank(monitor.path()))
                .filter(monitor -> {
                    String name = monitor.path().toLowerCase(Locale.ENGLISH);
                    Long id = monitor.nativeId();
                    boolean listed = listedIds.contains(id);
                    return excludedIds.contains(id) || (!listed && !protectedNames.contains(name));
                })
                .toList();
        changes.removeUnlisted(workspace.id(), removals, excludedIds);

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

        Long organizationId =
                accounts.organizationId(workspace.id(), connectionId).orElse(null);
        recorded.forEach(snapshot -> {
            if (ensureRepositoryFromSnapshot(
                    organizationId,
                    reads.forRepository(snapshot.id()),
                    snapshot.nameWithOwner(),
                    snapshot.name(),
                    snapshot.isPrivate())) {
                changes.ensureMonitor(workspace, connectionId, snapshot.id(), snapshot.nameWithOwner(), deferSync);
            }
        });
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
}
