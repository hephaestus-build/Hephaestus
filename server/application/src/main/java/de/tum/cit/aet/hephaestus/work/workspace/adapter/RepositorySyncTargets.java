package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetFactory;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositorySyncScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositorySyncScope.ErrorPass;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositorySyncScope.MonitoredWork;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositorySyncScope.SyncedPart;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The sync targets of the monitored repositories: the sync scope that Workspaces stores, with the credentials of the
 * workspace's active connection. Each read resolves the connection in the caller's transaction, so a rotated credential
 * is never served from a cache.
 */
@Component
public class RepositorySyncTargets implements SyncTargetProvider {

    private static final Logger log = LoggerFactory.getLogger(RepositorySyncTargets.class);

    private final RepositorySyncScope scope;
    private final ConnectionService connectionService;

    public RepositorySyncTargets(RepositorySyncScope scope, ConnectionService connectionService) {
        this.scope = scope;
        this.connectionService = connectionService;
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncTarget> getSyncTargetsForScope(Long scopeId) {
        return scope.workspace(scopeId)
                .map(ws -> {
                    List<RepositoryToMonitor> monitors = scope.monitorsForSync(scopeId);
                    List<SyncTarget> targets = monitors.stream()
                            .flatMap(rtm -> SyncTargetFactory.create(ws, rtm, connectionService).stream())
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
    public boolean isScopeActiveForSync(Long scopeId) {
        return scope.activeForSync(scopeId);
    }

    @Override
    public void updateSyncTimestamp(Long syncTargetId, SyncType syncType, Instant syncedAt) {
        scope.recordSynced(syncTargetId, SyncedPart.valueOf(syncType.name()), syncedAt);
    }

    @Override
    public void updateSyncError(Long syncTargetId, SyncPass pass, @Nullable String error) {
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
    public void recordRepositoryLoss(ReadersRead read) {
        scope.recordRepositoryLoss(read);
    }

    @Override
    public boolean readersListingDue(Long scopeId, Long syncTargetId, Instant now, Duration renewAfter) {
        return scope.readersListingDue(scopeId, syncTargetId, now, renewAfter);
    }

    @Override
    public void recordRepositoryReaders(ReadersRead read, ReaderListing listing) {
        scope.recordRepositoryReaders(read, listing);
    }

    @Override
    public void recordReaderRemoved(long providerId, long readerNativeId, Collection<Long> repositoryNativeIds) {
        scope.recordReaderRemoved(providerId, readerNativeId, repositoryNativeIds);
    }

    @Override
    public void recordRepositoryReadersStale(long providerId, long repositoryNativeId) {
        scope.recordRepositoryReadersStale(providerId, repositoryNativeId);
    }

    @Override
    public boolean deferUnavailableRepository(Long scopeId, Long syncTargetId) {
        return scope.deferUnavailableRepository(scopeId, syncTargetId);
    }

    @Override
    public boolean isRepositoryUnavailable(Long scopeId, Long syncTargetId) {
        return scope.isRepositoryUnavailable(scopeId, syncTargetId);
    }

    @Override
    public void retryUnavailableRepository(Long scopeId, Long syncTargetId) {
        scope.retryUnavailableRepository(scopeId, syncTargetId);
    }

    @Override
    public void recheckUnavailableRepositories(Long scopeId) {
        scope.recheckUnavailableRepositories(scopeId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SyncMetadata> getSyncMetadata(Long scopeId) {
        return scope.workspace(scopeId).map(RepositorySyncTargets::toSyncMetadata);
    }

    @Override
    public void updateScopeSyncTimestamp(Long scopeId, SyncType syncType, Instant syncedAt) {
        scope.recordScopeSynced(scopeId, SyncedPart.valueOf(syncType.name()), syncedAt);
    }

    private static SyncMetadata toSyncMetadata(Workspace workspace) {
        // The organization login is the workspace's accountLogin, with no lookup of a linked organization.
        // The accountLogin is always the GitHub account (org or user) that owns the repositories,
        // so it's safe to use for organization-level operations like team sync.
        // For user accounts, the team sync will simply find no teams (which is expected).
        String orgLogin = workspace.getAccountLogin();

        return new SyncMetadata(
                workspace.getId(),
                workspace.getDisplayName(),
                orgLogin,
                workspace.getOrganizationId(),
                workspace.getIssueTypesSyncedAt(),
                workspace.getIssueDependenciesSyncedAt(),
                workspace.getSubIssuesSyncedAt());
    }

    @Override
    public void updateUsersSyncTimestamp(Long scopeId, Instant syncedAt) {
        scope.recordUsersSynced(scopeId, syncedAt);
    }

    @Override
    public void updateTeamsSyncTimestamp(Long scopeId, Instant syncedAt) {
        scope.recordTeamsSynced(scopeId, syncedAt);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SyncTarget> findSyncTargetById(Long syncTargetId) {
        return loadSyncTarget(syncTargetId);
    }

    private Optional<SyncTarget> loadSyncTarget(Long syncTargetId) {
        return scope.monitor(syncTargetId).flatMap(rtm -> {
            var workspace = rtm.getWorkspace();
            return workspace == null ? Optional.empty() : SyncTargetFactory.create(workspace, rtm, connectionService);
        });
    }

    @Override
    @Transactional
    public Optional<SyncTarget> restartCompletedBackfill(
            long workspaceId,
            long syncTargetId,
            int providerCount,
            long storedCount,
            boolean repairIncompleteCoverage) {
        if (!scope.restartCompletedBackfill(
                workspaceId, syncTargetId, providerCount, storedCount, repairIncompleteCoverage)) {
            return Optional.empty();
        }
        return loadSyncTarget(syncTargetId);
    }

    @Override
    public void updateIssueBackfillState(
            Long syncTargetId,
            @Nullable Integer highWaterMark,
            @Nullable Integer checkpoint,
            @Nullable Instant lastRunAt) {
        scope.recordBackfillState(syncTargetId, MonitoredWork.ISSUE, highWaterMark, checkpoint, lastRunAt);
    }

    @Override
    public void updatePullRequestBackfillState(
            Long syncTargetId,
            @Nullable Integer highWaterMark,
            @Nullable Integer checkpoint,
            @Nullable Instant lastRunAt) {
        scope.recordBackfillState(syncTargetId, MonitoredWork.PULL_REQUEST, highWaterMark, checkpoint, lastRunAt);
    }

    @Override
    public void removeSyncTarget(Long syncTargetId) {
        scope.removeMonitor(syncTargetId);
    }

    @Override
    public boolean mergeSyncTarget(Long keptSyncTargetId, Long duplicateSyncTargetId) {
        return scope.mergeMonitors(keptSyncTargetId, duplicateSyncTargetId);
    }

    @Override
    public void reconcileSyncTargetIdentity(
            Long syncTargetId, @Nullable Long resolvedNativeId, @Nullable String resolvedNameWithOwner) {
        scope.reconcileMonitorIdentity(syncTargetId, resolvedNativeId, resolvedNameWithOwner);
    }

    @Override
    public void reconcileSyncTargetsForRepository(
            long providerId, @Nullable Long nativeId, @Nullable String newNameWithOwner) {
        scope.reconcileMonitorsOfRepository(providerId, nativeId, newNameWithOwner);
    }

    @Override
    public void updateRecentWindow(Long syncTargetId, SyncCursorKind kind, @Nullable RecentWindow window) {
        scope.recordRecentWindow(
                syncTargetId,
                MonitoredWork.valueOf(kind.name()),
                window == null ? null : window.resumeCursor(),
                window == null ? null : window.startedAt());
    }

    @Override
    public void updateSyncCursor(Long syncTargetId, SyncCursorKind kind, @Nullable String cursor) {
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
                                ws.getId(),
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

    @Override
    public SyncStatistics getSyncStatistics() {
        var counts = scope.syncCounts();
        return new SyncStatistics(
                counts.totalScopes(),
                counts.skippedByStatus(),
                counts.skippedByFilter(),
                counts.activeAndAllowed(),
                counts.filterActive());
    }

    private SyncSession toSyncSession(Workspace workspace) {
        List<SyncTarget> syncTargets = scope.allowedMonitors(workspace).stream()
                .flatMap(rtm -> SyncTargetFactory.create(workspace, rtm, connectionService).stream())
                .toList();

        long workspaceId = workspace.getId();
        Long installationId = connectionService
                .findActiveGitHubAppConfig(workspaceId)
                .map(ConnectionConfig.GitHubAppConfig::installationId)
                .orElse(null);
        String serverUrl = connectionService
                .findActiveGitLabConfig(workspaceId)
                .map(ConnectionConfig.GitLabConfig::serverUrl)
                .or(() -> connectionService
                        .findActiveGitHubAppConfig(workspaceId)
                        .map(ConnectionConfig.GitHubAppConfig::serverUrl))
                .or(() -> connectionService
                        .findActiveGitHubPatConfig(workspaceId)
                        .map(ConnectionConfig.GitHubPatConfig::serverUrl))
                .orElse(null);

        SyncContextProvider.SyncContext syncContext = new SyncContextProvider.SyncContext(
                workspaceId, workspace.getWorkspaceSlug(), workspace.getDisplayName(), installationId);

        return new SyncSession(
                workspaceId,
                workspace.getWorkspaceSlug(),
                workspace.getDisplayName(),
                workspace.getAccountLogin(),
                installationId,
                serverUrl,
                syncTargets,
                syncContext);
    }
}
