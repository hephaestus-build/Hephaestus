package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope.ErrorPass;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope.MonitoredWork;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope.SyncedPart;
import de.tum.cit.aet.hephaestus.work.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetFactory;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The sync targets of the monitored repositories: the sync scope of the workspace, with the active connection of
 * the workspace. Each read resolves the connection in the caller's transaction.
 */
@Component
public class RepositorySyncTargets implements SyncTargetProvider {

    private static final Logger log = LoggerFactory.getLogger(RepositorySyncTargets.class);

    private final RepositorySyncScope scope;
    private final ActiveConnections sources;
    private final SyncRunFence fence;

    public RepositorySyncTargets(RepositorySyncScope scope, ActiveConnections sources, SyncRunFence fence) {
        this.fence = fence;
        this.scope = scope;
        this.sources = sources;
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncTarget> getSyncTargetsForScope(Long scopeId) {
        return scope.workspace(scopeId)
                .map(ws -> {
                    List<RepositoryToMonitor> monitors = scope.monitorsForSync(scopeId);
                    List<SyncTarget> targets = monitors.stream()
                            .flatMap(rtm -> SyncTargetFactory.create(rtm, sources).stream())
                            .toList();
                    if (targets.isEmpty() && !monitors.isEmpty()) {
                        log.info(
                                "Skipped sync targets: reason=noActiveConnection, workspaceId={}, monitorCount={}",
                                scopeId,
                                monitors.size());
                    }
                    return targets;
                })
                .orElse(List.of());
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncTarget> waitingRepositories(long workspaceId, long connectionId, IntegrationKind kind) {
        if (sources.findActive(workspaceId, kind)
                .filter(source -> source.connectionId() == connectionId)
                .isEmpty()) return List.of();
        return scope.syncScope(workspaceId, kind).stream()
                .flatMap(workspace -> scope.allowedMonitors(workspace).stream())
                .filter(monitor -> monitor.getRecentSyncError() == null && monitor.getUnavailableSince() == null)
                .filter(monitor -> monitor.getIssuesSyncedAt() == null || monitor.getPullRequestsSyncedAt() == null)
                .flatMap(monitor -> SyncTargetFactory.create(monitor, sources).stream())
                .toList();
    }

    @Override
    public boolean isScopeActiveForSync(Long scopeId) {
        return scope.activeForSync(scopeId);
    }

    @Override
    @Transactional
    public void updateSyncTimestamp(Long syncTargetId, SyncType syncType, Instant syncedAt) {
        fence.checkWithConnection();
        scope.recordSynced(syncTargetId, SyncedPart.valueOf(syncType.name()), syncedAt);
    }

    @Override
    @Transactional
    public void updateSyncError(Long syncTargetId, SyncPass pass, @Nullable String error) {
        fence.checkWithConnection();
        scope.recordSyncError(syncTargetId, ErrorPass.valueOf(pass.name()), error);
    }

    @Override
    public ReadersRead beginReadersProof(Long scopeId, Long syncTargetId, long repositoryNativeId, long providerId) {
        return scope.beginReadersProof(scopeId, syncTargetId, repositoryNativeId, providerId);
    }

    @Override
    public RepositoryReads beginRepositoryReads(Long scopeId, long providerId) {
        return scope.beginRepositoryReads(scopeId, providerId);
    }

    @Override
    @Transactional
    public void recordRepositoryLoss(ReadersRead read) {
        fence.checkWithConnection();
        scope.recordRepositoryLoss(read);
    }

    @Override
    public boolean readersListingDue(Long scopeId, Long syncTargetId, Instant now, Duration renewAfter) {
        return scope.readersListingDue(scopeId, syncTargetId, now, renewAfter);
    }

    @Override
    @Transactional
    public void recordRepositoryReaders(ReadersRead read, ReaderListing listing) {
        fence.checkWithConnection();
        scope.recordRepositoryReaders(read, listing);
    }

    @Override
    @Transactional
    public boolean deferUnavailableRepository(Long scopeId, Long syncTargetId) {
        fence.checkWithConnection();
        return scope.deferUnavailableRepository(scopeId, syncTargetId);
    }

    @Override
    public boolean isRepositoryUnavailable(Long scopeId, Long syncTargetId) {
        return scope.isRepositoryUnavailable(scopeId, syncTargetId);
    }

    @Override
    @Transactional
    public void retryUnavailableRepository(Long scopeId, Long syncTargetId) {
        fence.checkWithConnection();
        scope.retryUnavailableRepository(scopeId, syncTargetId);
    }

    @Override
    @Transactional
    public void recheckUnavailableRepositories(Long scopeId) {
        fence.checkWithConnection();
        scope.recheckUnavailableRepositories(scopeId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SyncMetadata> getSyncMetadata(Long scopeId) {
        return scope.workspace(scopeId).map(workspace -> toSyncMetadata(workspace, scope.scopeTimes(scopeId)));
    }

    @Override
    @Transactional
    public void updateScopeSyncTimestamp(Long scopeId, SyncType syncType, Instant syncedAt) {
        fence.checkWithConnection();
        scope.recordScopeSynced(scopeId, SyncedPart.valueOf(syncType.name()), syncedAt);
    }

    private static SyncMetadata toSyncMetadata(SyncedWorkspace workspace, WorkspaceSyncStates.Times times) {
        // The organization login is the workspace's accountLogin, with no lookup of a linked organization.
        // The accountLogin is always the GitHub account (org or user) that owns the repositories,
        // so it's safe to use for organization-level operations like team sync.
        // For user accounts, the team sync will simply find no teams (which is expected).
        String orgLogin = workspace.accountLogin();

        return new SyncMetadata(
                workspace.id(),
                workspace.displayName(),
                orgLogin,
                workspace.organizationId(),
                times.issueTypes(),
                times.issueDependencies(),
                times.subIssues());
    }

    @Override
    @Transactional
    public void updateTeamsSyncTimestamp(Long scopeId, Instant syncedAt) {
        fence.checkWithConnection();
        scope.recordTeamsSynced(scopeId, syncedAt);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SyncTarget> findSyncTargetById(Long syncTargetId) {
        return loadSyncTarget(syncTargetId);
    }

    private Optional<SyncTarget> loadSyncTarget(Long syncTargetId) {
        return scope.monitor(syncTargetId).flatMap(rtm -> SyncTargetFactory.create(rtm, sources));
    }

    @Override
    @Transactional
    public Optional<SyncTarget> restartCompletedBackfill(
            long workspaceId,
            long syncTargetId,
            int providerCount,
            long storedCount,
            boolean repairIncompleteCoverage) {
        fence.checkWithConnection();
        if (!scope.restartCompletedBackfill(
                workspaceId, syncTargetId, providerCount, storedCount, repairIncompleteCoverage)) {
            return Optional.empty();
        }
        return loadSyncTarget(syncTargetId);
    }

    @Override
    @Transactional
    public void updateIssueBackfillState(
            Long syncTargetId,
            @Nullable Integer highWaterMark,
            @Nullable Integer checkpoint,
            @Nullable Instant lastRunAt) {
        fence.checkWithConnection();
        scope.recordBackfillState(syncTargetId, MonitoredWork.ISSUE, highWaterMark, checkpoint, lastRunAt);
    }

    @Override
    @Transactional
    public void updatePullRequestBackfillState(
            Long syncTargetId,
            @Nullable Integer highWaterMark,
            @Nullable Integer checkpoint,
            @Nullable Instant lastRunAt) {
        fence.checkWithConnection();
        scope.recordBackfillState(syncTargetId, MonitoredWork.PULL_REQUEST, highWaterMark, checkpoint, lastRunAt);
    }

    @Override
    @Transactional
    public void removeSyncTarget(Long syncTargetId) {
        fence.checkWithConnection();
        scope.removeMonitor(syncTargetId);
    }

    @Override
    @Transactional
    public boolean mergeSyncTarget(Long keptSyncTargetId, Long duplicateSyncTargetId) {
        fence.checkWithConnection();
        return scope.mergeMonitors(keptSyncTargetId, duplicateSyncTargetId);
    }

    @Override
    @Transactional
    public void reconcileSyncTargetIdentity(
            Long syncTargetId, @Nullable Long resolvedNativeId, @Nullable String resolvedNameWithOwner) {
        fence.checkWithConnection();
        scope.reconcileMonitorIdentity(syncTargetId, resolvedNativeId, resolvedNameWithOwner);
    }

    @Override
    @Transactional
    public void reconcileSyncTargetsForRepository(
            long providerId, @Nullable Long nativeId, @Nullable String newNameWithOwner) {
        fence.checkWithConnection();
        scope.reconcileMonitorsOfRepository(providerId, nativeId, newNameWithOwner);
    }

    @Override
    @Transactional
    public void updateRecentWindow(Long syncTargetId, SyncCursorKind kind, @Nullable RecentWindow window) {
        fence.checkWithConnection();
        scope.recordRecentWindow(
                syncTargetId,
                MonitoredWork.valueOf(kind.name()),
                window == null ? null : window.resumeCursor(),
                window == null ? null : window.startedAt());
    }

    @Override
    @Transactional
    public void updateSyncCursor(Long syncTargetId, SyncCursorKind kind, @Nullable String cursor) {
        fence.checkWithConnection();
        scope.recordSyncCursor(syncTargetId, MonitoredWork.valueOf(kind.name()), cursor);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncSession> getSyncSessions(IntegrationKind kind) {
        return scope.syncScopes(kind).stream()
                .<SyncSession>mapMulti((ws, sessions) -> {
                    try {
                        sessions.accept(toSyncSession(ws));
                    } catch (CredentialUnreadableException e) {
                        log.error(
                                "Skipping workspace from sync enumeration: reason=credentialUnreadable,"
                                        + " workspaceId={}, connectionId={}, kind={}",
                                ws.id(),
                                e.connectionId(),
                                e.kind());
                    }
                })
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SyncSession> getSyncSession(Long scopeId, IntegrationKind kind) {
        return scope.syncScope(scopeId, kind).map(this::toSyncSession);
    }

    private SyncSession toSyncSession(SyncedWorkspace workspace) {
        List<SyncTarget> syncTargets = scope.allowedMonitors(workspace).stream()
                .flatMap(rtm -> SyncTargetFactory.create(rtm, sources).stream())
                .toList();

        long workspaceId = workspace.id();
        var source = sources.findActive(workspaceId);
        Long installationId = source.flatMap(InstallationFacts::installationOf).orElse(null);
        String serverUrl = source.map(ActiveConnection::serverUrl).orElse(null);

        SyncContextProvider.SyncContext syncContext = new SyncContextProvider.SyncContext(
                workspaceId, workspace.slug(), workspace.displayName(), installationId);

        return new SyncSession(
                workspaceId,
                workspace.slug(),
                workspace.displayName(),
                workspace.accountLogin(),
                installationId,
                serverUrl,
                syncTargets,
                syncContext);
    }
}
