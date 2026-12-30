package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope.ErrorPass;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope.MonitoredWork;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope.SourceScope;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope.SyncedPart;
import de.tum.cit.aet.hephaestus.work.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunWriteCheck;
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
 * Resolves the job's source and its monitors in the caller's transaction.
 */
@Component
public class RepositorySyncTargets implements SyncTargetProvider {

    private static final Logger log = LoggerFactory.getLogger(RepositorySyncTargets.class);

    private final RepositorySyncScope scope;
    private final ActiveConnections sources;
    private final SyncRunWriteCheck writeCheck;

    public RepositorySyncTargets(RepositorySyncScope scope, ActiveConnections sources, SyncRunWriteCheck writeCheck) {
        this.writeCheck = writeCheck;
        this.scope = scope;
        this.sources = sources;
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncTarget> getSyncTargetsForScope(Long scopeId, IntegrationKind kind) {
        return scope.syncScope(scopeId, kind, null).map(this::targets).orElse(List.of());
    }

    private List<SyncTarget> targets(SourceScope selected) {
        return scope.allowedMonitors(selected).stream()
                .flatMap(monitor -> SyncTargetFactory.create(monitor, sources).stream())
                .toList();
    }

    @Override
    public boolean isScopeActiveForSync(Long scopeId, IntegrationKind kind) {
        return scope.activeForSync(scopeId, kind);
    }

    @Override
    @Transactional
    public void updateSyncTimestamp(Long syncTargetId, SyncType syncType, Instant syncedAt) {
        writeCheck.checkWithConnection();
        scope.recordSynced(syncTargetId, SyncedPart.valueOf(syncType.name()), syncedAt);
    }

    @Override
    @Transactional
    public void updateSyncError(Long syncTargetId, SyncPass pass, @Nullable String error) {
        writeCheck.checkWithConnection();
        scope.recordSyncError(syncTargetId, ErrorPass.valueOf(pass.name()), error);
    }

    @Override
    public ReadersRead beginReadersProof(Long scopeId, Long syncTargetId, long repositoryNativeId, long providerId) {
        return scope.beginReadersProof(scopeId, syncTargetId, repositoryNativeId, providerId);
    }

    @Override
    public RepositoryReads beginRepositoryReads(Long scopeId, long providerId, long connectionId) {
        return scope.beginRepositoryReads(scopeId, providerId, connectionId);
    }

    @Override
    @Transactional
    public void recordRepositoryLoss(ReadersRead read) {
        writeCheck.checkWithConnection();
        scope.recordRepositoryLoss(read);
    }

    @Override
    public boolean readersListingDue(Long scopeId, Long syncTargetId, Instant now, Duration renewAfter) {
        return scope.readersListingDue(scopeId, syncTargetId, now, renewAfter);
    }

    @Override
    @Transactional
    public void recordRepositoryReaders(ReadersRead read, ReaderListing listing) {
        writeCheck.checkWithConnection();
        scope.recordRepositoryReaders(read, listing);
    }

    @Override
    @Transactional
    public boolean deferUnavailableRepository(Long scopeId, Long syncTargetId) {
        writeCheck.checkWithConnection();
        return scope.deferUnavailableRepository(scopeId, syncTargetId);
    }

    @Override
    public boolean isRepositoryUnavailable(Long scopeId, Long syncTargetId) {
        return scope.isRepositoryUnavailable(scopeId, syncTargetId);
    }

    @Override
    @Transactional
    public void retryUnavailableRepository(Long scopeId, Long syncTargetId) {
        writeCheck.checkWithConnection();
        scope.retryUnavailableRepository(scopeId, syncTargetId);
    }

    @Override
    @Transactional
    public void recheckUnavailableRepositories(Long scopeId) {
        writeCheck.checkWithConnection();
        scope.recheckUnavailableRepositories(scopeId);
    }

    @Override
    public ConnectionFencingToken beginListing(long workspaceId, IntegrationKind kind) {
        var source = scope.source(workspaceId, kind).orElseThrow(() -> new ConnectionEndedException(workspaceId));
        SyncRunFence.requireSource(workspaceId, source.fencingToken());
        return source.fencingToken();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SyncMetadata> getSyncMetadata(Long scopeId, ConnectionFencingToken source) {
        SyncRunFence.requireSource(scopeId, source);
        var active = sources.findActive(scopeId, source.connectionId())
                .filter(connection -> connection.fencingToken().equals(source))
                .orElseThrow(() -> new ConnectionEndedException(scopeId));
        return scope.workspace(scopeId)
                .flatMap(workspace -> Optional.ofNullable(active.accountPath())
                        .map(login -> toSyncMetadata(workspace, login, scope.scopeTimes(scopeId, source))));
    }

    @Override
    @Transactional
    public void updateScopeSyncTimestamp(
            Long scopeId, ConnectionFencingToken source, SyncType syncType, Instant syncedAt) {
        scope.recordScopeSynced(scopeId, source, SyncedPart.valueOf(syncType.name()), syncedAt);
    }

    /**
     * The account owns the repositories, even when the workspace has no linked organization. A personal account has no
     * teams to sync.
     */
    private static SyncMetadata toSyncMetadata(
            SyncedWorkspace workspace, String orgLogin, WorkspaceSyncStates.Times times) {
        return new SyncMetadata(
                workspace.id(),
                workspace.displayName(),
                orgLogin,
                times.organizationId(),
                times.issueTypes(),
                times.issueDependencies(),
                times.subIssues());
    }

    @Override
    @Transactional
    public void updateTeamsSyncTimestamp(Long scopeId, ConnectionFencingToken source, Instant syncedAt) {
        scope.recordTeamsSynced(scopeId, source, syncedAt);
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
        writeCheck.checkWithConnection();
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
        writeCheck.checkWithConnection();
        scope.recordBackfillState(syncTargetId, MonitoredWork.ISSUE, highWaterMark, checkpoint, lastRunAt);
    }

    @Override
    @Transactional
    public void updatePullRequestBackfillState(
            Long syncTargetId,
            @Nullable Integer highWaterMark,
            @Nullable Integer checkpoint,
            @Nullable Instant lastRunAt) {
        writeCheck.checkWithConnection();
        scope.recordBackfillState(syncTargetId, MonitoredWork.PULL_REQUEST, highWaterMark, checkpoint, lastRunAt);
    }

    @Override
    @Transactional
    public void removeSyncTarget(Long syncTargetId) {
        writeCheck.checkWithConnection();
        scope.removeMonitor(syncTargetId);
    }

    @Override
    @Transactional
    public boolean mergeSyncTarget(Long keptSyncTargetId, Long duplicateSyncTargetId) {
        writeCheck.checkWithConnection();
        return scope.mergeMonitors(keptSyncTargetId, duplicateSyncTargetId);
    }

    @Override
    @Transactional
    public void reconcileSyncTargetIdentity(
            Long syncTargetId, @Nullable Long resolvedNativeId, @Nullable String resolvedNameWithOwner) {
        writeCheck.checkWithConnection();
        scope.reconcileMonitorIdentity(syncTargetId, resolvedNativeId, resolvedNameWithOwner);
    }

    @Override
    @Transactional
    public void reconcileSyncTargetsForRepository(
            long providerId, @Nullable Long nativeId, @Nullable String newNameWithOwner) {
        writeCheck.checkWithConnection();
        scope.reconcileMonitorsOfRepository(providerId, nativeId, newNameWithOwner);
    }

    @Override
    @Transactional
    public void updateRecentWindow(Long syncTargetId, SyncCursorKind kind, @Nullable RecentWindow window) {
        writeCheck.checkWithConnection();
        scope.recordRecentWindow(
                syncTargetId,
                MonitoredWork.valueOf(kind.name()),
                window == null ? null : window.resumeCursor(),
                window == null ? null : window.startedAt());
    }

    @Override
    @Transactional
    public void updateSyncCursor(Long syncTargetId, SyncCursorKind kind, @Nullable String cursor) {
        writeCheck.checkWithConnection();
        scope.recordSyncCursor(syncTargetId, MonitoredWork.valueOf(kind.name()), cursor);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncSession> getSyncSessions(IntegrationKind kind) {
        return scope.syncScopes(kind).stream()
                .<SyncSession>mapMulti((selected, sessions) -> {
                    try {
                        toSyncSession(selected).ifPresent(sessions);
                    } catch (CredentialUnreadableException | MissingCredentialKeyException unreadable) {
                        log.error(
                                "Skipping connection from sync enumeration: reason=credentialUnreadable,"
                                        + " workspaceId={}, connectionId={}, kind={}",
                                selected.workspace().id(),
                                selected.source().connectionId(),
                                kind);
                    }
                })
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SyncSession> getSyncSession(Long scopeId, IntegrationKind kind) {
        return scope.syncScope(scopeId, kind, null).flatMap(this::toSyncSession);
    }

    private Optional<SyncSession> toSyncSession(SourceScope selected) {
        var workspace = selected.workspace();
        var source = selected.source();
        String login = source.accountPath();
        if (login == null) return Optional.empty();
        long workspaceId = workspace.id();
        List<SyncTarget> syncTargets = targets(selected);
        // Discovery can take time. Do not start a session if its source changed while we read the monitors.
        if (sources.findActive(workspaceId, source.connectionId())
                .filter(source::equals)
                .isEmpty()) return Optional.empty();
        Long installationId = InstallationFacts.installationOf(source).orElse(null);
        SyncContextProvider.SyncContext syncContext = new SyncContextProvider.SyncContext(
                workspaceId, workspace.slug(), workspace.displayName(), installationId);

        return Optional.of(new SyncSession(
                workspaceId,
                workspace.slug(),
                workspace.displayName(),
                login,
                installationId,
                source.serverUrl(),
                syncTargets,
                syncContext,
                source.connectionId()));
    }
}
