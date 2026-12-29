package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.work.spi.RecentRepositoryReads;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope.ErrorPass;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope.SyncedPart;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncTarget;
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
    private final SyncRunWriteCheck writeCheck;

    RepositoryRecentReads(RepositorySyncScope scope, ActiveConnections sources, SyncRunWriteCheck writeCheck) {
        this.scope = scope;
        this.sources = sources;
        this.writeCheck = writeCheck;
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncTarget> waitingRepositories(
            long workspaceId, long connectionId, IntegrationKind kind, @Nullable Instant jobStartedAt) {
        if (sources.findActive(workspaceId, kind)
                .filter(source -> source.connectionId() == connectionId)
                .isEmpty()) return List.of();
        return scope.syncScope(workspaceId, kind).stream()
                .flatMap(workspace -> scope.allowedMonitors(workspace).stream())
                .filter(monitor -> waitsForRead(monitor, kind, jobStartedAt))
                .flatMap(monitor -> SyncTargetFactory.create(monitor, sources).stream())
                .toList();
    }

    private static boolean waitsForRead(
            RepositoryToMonitor monitor, IntegrationKind kind, @Nullable Instant jobStartedAt) {
        Instant completion = monitor.getRepositorySyncedAt();
        String error = monitor.getRecentSyncError();
        if (jobStartedAt != null && completion != null && !completion.isBefore(jobStartedAt)) {
            // GitLab saves the project timestamp before it reads sub-issues and dependencies.
            return kind == IntegrationKind.GITLAB || error != null;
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
