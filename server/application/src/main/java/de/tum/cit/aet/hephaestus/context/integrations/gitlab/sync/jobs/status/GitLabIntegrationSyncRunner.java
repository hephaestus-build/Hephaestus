package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.status;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.IntegrationSync;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentRepositoryReads;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabInitializationService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.GitLabScopeSync;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.backfill.GitLabHistoricalBackfillService;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Runs stored GitLab jobs for a connection or its newly followed projects. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
public class GitLabIntegrationSyncRunner implements IntegrationSync<Void, Void> {

    private static final Logger log = LoggerFactory.getLogger(GitLabIntegrationSyncRunner.class);

    private final SyncSchedulerProperties schedule;
    private final GitLabInitializationService firstRead;
    private final GitLabScopeSync scopeSync;
    private final RecentRepositoryReads recentReads;
    private final GitLabHistoricalBackfillService backfillService;

    public GitLabIntegrationSyncRunner(
            GitLabInitializationService firstRead,
            GitLabScopeSync scopeSync,
            RecentRepositoryReads recentReads,
            GitLabHistoricalBackfillService backfillService,
            SyncSchedulerProperties schedule) {
        this.schedule = schedule;
        this.firstRead = firstRead;
        this.scopeSync = scopeSync;
        this.recentReads = recentReads;
        this.backfillService = backfillService;
    }

    @Override
    public void sync(SyncRun<Void, Void> run) {
        var owner = run.client().principal();
        if (!IntegrationKind.GITLAB.path().equals(owner.integration()))
            throw new SecurityException("Wrong sync provider");
        var source =
                new WorkspaceConnectionRef(IntegrationKind.GITLAB, owner.workspace(), owner.team(), owner.connection());
        SyncRunFence.requireTarget(source.workspaceId(), source.connectionId());
        switch (run.pass()) {
            case FULL -> reconcile(source, run.handle());
            case WAITING -> readWaiting(source, run.handle());
            case BACKFILL -> backfill(source, run.handle());
        }
    }

    @Override
    public String schedule() {
        return schedule.cron();
    }

    @Override
    public boolean sourcesWait(Receiver receiver) {
        long workspaceId = receiver.workspaceId();
        long connectionId = receiver.connectionId();
        return !waitingProjects(workspaceId, connectionId, null).isEmpty();
    }

    public void readWaiting(WorkspaceConnectionRef ref, SyncExecutionHandle handle) {
        SyncRunFence.requireTarget(ref.workspaceId(), ref.connectionId());
        scopeSync.readWaiting(
                ref.workspaceId(), waitingProjects(ref.workspaceId(), ref.connectionId(), handle), handle);
    }

    private Set<Long> waitingProjects(long workspaceId, long connectionId, @Nullable SyncExecutionHandle handle) {
        var startedAt = handle == null ? null : handle.startedAt();
        return recentReads.waitingRepositories(workspaceId, connectionId, IntegrationKind.GITLAB, startedAt).stream()
                .filter(target -> target.lastIssuesSyncedAt() == null
                        || target.lastPullRequestsSyncedAt() == null
                        || (handle != null && target.lastFullSyncAt() == null)
                        || target.readSince(startedAt))
                .map(SyncTarget::id)
                .collect(Collectors.toUnmodifiableSet());
    }

    public void reconcile(WorkspaceConnectionRef ref, SyncExecutionHandle handle) {
        SyncRunFence.requireTarget(ref.workspaceId(), ref.connectionId());
        // The scope sync reports a cancel where a checkpoint consumed it; one that arrived after the last stopped
        // nothing.
        if (handle.firstRead()) firstRead.syncNewConnection(ref.workspaceId(), handle);
        else scopeSync.syncWorkspaceNow(ref.workspaceId(), handle, SyncJobType.RECONCILIATION);
    }

    /**
     * Manual backfill is always offered: {@code hephaestus.sync.backfill.enabled} gates the scheduled
     * backfill cycle, not the vendor's ability to backfill on request. {@link
     * GitLabHistoricalBackfillService#runBackfillPass} honors that distinction, so gating the
     * capability here would make an administratively paused cycle also un-resumable by hand — the
     * exact situation manual backfill exists for.
     */
    @Override
    public boolean supportsBackfill() {
        return true;
    }

    /**
     * Drives historical backfill pass-by-pass across the workspace until no pass advances a repository or
     * cancellation is requested — the same drive-to-completion shape {@link
     * de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.status.GitHubIntegrationSyncRunner#backfill}
     * has, so the two identical-looking "Run backfill" buttons mean the same thing. Each pass is the same
     * per-repository step (cooldown and initial-sync gates included) the 60s scheduler tick performs, but
     * scoped to one connection and under this job's own progress reporting and cooperative cancellation.
     *
     * <p>The loop drains because {@link GitLabHistoricalBackfillService} applies its five-minute success
     * cooldown only to the scheduler's 60s tick, not to a pass a job owns: that cooldown is tick-spacing,
     * and the administrator who clicked the button is the pacing signal. Error backoff still applies to
     * everybody, and rate limiting is enforced inside the sync services regardless of caller, so a manual
     * run cannot outrun the vendor.
     *
     * <p>The no-progress warning is therefore raised only when <em>nothing</em> advanced across the whole
     * job, not merely on the pass that ends the loop: a backfill that moved two repositories and then hit
     * the cooldown is a clean success, and reporting it as SUCCEEDED_WITH_WARNINGS would be the same
     * misreading in the opposite direction.
     */
    public void backfill(WorkspaceConnectionRef ref, SyncExecutionHandle handle) {
        long workspaceId = ref.workspaceId();
        var originalPending = backfillService.pendingTargetIds(workspaceId);
        backfillService.repairCompletedRepositories(workspaceId, handle);
        int totalProcessed = 0;

        while (!handle.isCancellationRequested()) {
            int processed = backfillService.runBackfillPass(workspaceId, handle);
            totalProcessed += processed;
            if (processed == 0) {
                // Nothing advanced this pass: backfill is complete, or every pending repository is gated
                // (cooldown / rate limit). Indistinguishable from here — and either way another pass could
                // only repeat the skip, so stop rather than spin.
                if (totalProcessed == 0 && backfillService.hasPendingTargets(workspaceId, originalPending)) {
                    // The whole job moved nothing. Surface it as a warning rather than a clean success —
                    // matching GitHubIntegrationSyncRunner.
                    handle.reportWarnings();
                    log.info("Manual GitLab backfill advanced no repository: workspaceId={}", workspaceId);
                }
                break;
            }
        }

        // The loop exits with the flag still set only when it aborted on a cancel checkpoint (the
        // no-progress break leaves it clear); declare it so the job finalizes CANCELLED rather than
        // SUCCEEDED. runBackfillPass itself returns early on its own between-repository checkpoint.
        if (handle.isCancellationRequested()) {
            handle.reportCancelled();
        }
    }
}
