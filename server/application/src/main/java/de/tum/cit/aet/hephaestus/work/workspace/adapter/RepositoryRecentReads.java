package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.work.spi.RecentRepositoryReads;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope.ErrorPass;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope.SyncedPart;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunWriteCheck;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetFactory;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class RepositoryRecentReads implements RecentRepositoryReads {
    private final RepositorySyncScope scope;
    private final ActiveConnections sources;
    private final ConnectionStatus connectionStatus;
    private final SyncRunWriteCheck writeCheck;

    RepositoryRecentReads(
            RepositorySyncScope scope,
            ActiveConnections sources,
            ConnectionStatus connectionStatus,
            SyncRunWriteCheck writeCheck) {
        this.scope = scope;
        this.sources = sources;
        this.connectionStatus = connectionStatus;
        this.writeCheck = writeCheck;
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncTarget> waitingRepositories(
            long workspaceId, long connectionId, IntegrationKind kind, @Nullable Instant jobStartedAt) {
        SyncRunFence.requireTarget(workspaceId, connectionId);
        return scope.syncScope(workspaceId, kind, connectionId).stream()
                .flatMap(source -> scope.allowedMonitors(source).stream())
                .filter(monitor -> waitsForRead(monitor, jobStartedAt))
                .flatMap(monitor -> SyncTargetFactory.create(monitor, sources, connectionStatus).stream())
                .toList();
    }

    private static boolean waitsForRead(RepositoryToMonitor monitor, @Nullable Instant jobStartedAt) {
        Instant completion = monitor.getRepositorySyncedAt();
        String error = monitor.getRecentSyncError();
        if (jobStartedAt != null && completion != null && !completion.isBefore(jobStartedAt)) {
            // The adapter can still need to finish a later step or report a saved warning.
            return true;
        }
        if (error != null || monitor.getUnavailableSince() != null) return false;
        Instant issues = monitor.getIssuesSyncedAt();
        Instant pulls = monitor.getPullRequestsSyncedAt();
        if (issues == null || pulls == null) return true;
        return completion == null || issues.isAfter(completion) || pulls.isAfter(completion);
    }

    @Override
    @Transactional
    public void finishRecentRead(Long syncTargetId, Instant readAt, @Nullable String error) {
        writeCheck.checkWithConnection();
        scope.recordSynced(syncTargetId, SyncedPart.FULL_REPOSITORY, readAt);
        scope.recordSyncError(syncTargetId, ErrorPass.RECENT, error);
    }
}
