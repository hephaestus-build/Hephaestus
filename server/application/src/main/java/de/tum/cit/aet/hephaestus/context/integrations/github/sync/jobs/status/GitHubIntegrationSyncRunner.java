package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.status;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.IntegrationSync;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.sync.status.BackfillTally;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentRepositoryReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTarget;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.GitHubDataSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.GitHubScopeSync;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.backfill.GitHubHistoricalBackfillService;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.planning.GitHubPlanningSync;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Reads a GitHub connection or just the repositories added since its last read. */
@Component
@ConditionalOnServerRole
public class GitHubIntegrationSyncRunner implements IntegrationSync<Void, Void> {

    private static final Logger log = LoggerFactory.getLogger(GitHubIntegrationSyncRunner.class);

    private final GitHubDataSyncService dataSync;
    private final GitHubScopeSync scopeSync;
    private final SyncTargetProvider syncTargetProvider;
    private final RecentRepositoryReads recentReads;
    private final GitHubHistoricalBackfillService backfillService;
    private final SyncSchedulerProperties syncSchedulerProperties;
    private final GitHubPlanningSync planning;

    public GitHubIntegrationSyncRunner(
            GitHubDataSyncService dataSync,
            GitHubScopeSync scopeSync,
            SyncTargetProvider syncTargetProvider,
            RecentRepositoryReads recentReads,
            GitHubHistoricalBackfillService backfillService,
            SyncSchedulerProperties syncSchedulerProperties,
            GitHubPlanningSync planning) {
        this.dataSync = dataSync;
        this.scopeSync = scopeSync;
        this.syncTargetProvider = syncTargetProvider;
        this.recentReads = recentReads;
        this.backfillService = backfillService;
        this.syncSchedulerProperties = syncSchedulerProperties;
        this.planning = planning;
    }

    @Override
    public void sync(SyncRun<Void, Void> run) {
        var owner = run.client().principal();
        if (!IntegrationKind.GITHUB.path().equals(owner.integration()))
            throw new SecurityException("Wrong sync provider");
        var source =
                new WorkspaceConnectionRef(IntegrationKind.GITHUB, owner.workspace(), owner.team(), owner.connection());
        SyncRunFence.requireTarget(source.workspaceId(), source.connectionId());
        switch (run.pass()) {
            case FULL -> reconcile(source, run.handle());
            case WAITING -> readWaiting(source, run.handle());
            case BACKFILL -> backfill(source, run.handle());
        }
        if (run.pass() != SyncRun.Pass.BACKFILL)
            planning.sync(source.workspaceId(), source.connectionId(), run.handle());
    }

    @Override
    public boolean initialOnResume() {
        return true;
    }

    @Override
    public String schedule() {
        return syncSchedulerProperties.cron();
    }

    @Override
    public boolean sourcesWait(Receiver receiver) {
        long workspaceId = receiver.workspaceId();
        long connectionId = receiver.connectionId();
        return !recentReads
                .waitingRepositories(workspaceId, connectionId, IntegrationKind.GITHUB, null)
                .isEmpty();
    }

    public void readWaiting(WorkspaceConnectionRef ref, SyncExecutionHandle handle) {
        SyncRunFence.requireTarget(ref.workspaceId(), ref.connectionId());
        try {
            for (var target : recentReads.waitingRepositories(
                    ref.workspaceId(), ref.connectionId(), IntegrationKind.GITHUB, handle.startedAt())) {
                boolean completed = target.readSince(handle.startedAt());
                if (completed && target.recentSyncError() == null) continue;
                if (handle.stopsHere()) return;
                if (completed || !dataSync.syncAddedTarget(target)) {
                    if (Thread.interrupted()) {
                        handle.reportCancelled();
                        return;
                    }
                    handle.reportWarnings(SyncProgress.ofResource(
                            SyncPhase.REPOSITORIES,
                            "Repository refresh did not complete.",
                            target.repositoryNameWithOwner(),
                            null,
                            null));
                }
            }
        } catch (ConnectionEndedException ended) {
            handle.reportCancelled();
        }
    }

    public void reconcile(WorkspaceConnectionRef ref, SyncExecutionHandle handle) {
        SyncRunFence.requireTarget(ref.workspaceId(), ref.connectionId());
        if (handle.firstRead()) scopeSync.syncNewConnection(ref.workspaceId(), handle);
        else scopeSync.syncWorkspaceNow(ref.workspaceId(), handle, SyncJobType.RECONCILIATION);
    }

    /**
     * Manual backfill is always offered: {@code hephaestus.sync.backfill.enabled} gates the scheduled
     * backfill cycle, not the vendor's ability to backfill on request. {@link
     * GitHubHistoricalBackfillService#runBackfillBatch} deliberately ignores the flag for exactly this
     * reason, so gating the capability here would make an administratively paused cycle also
     * un-resumable by hand — the exact situation manual backfill exists for.
     */
    @Override
    public boolean supportsBackfill() {
        return true;
    }

    /**
     * Drives historical backfill batch-by-batch across every monitored repository in the connection
     * until all are complete or cancellation is requested — the same per-repository step ({@link
     * GitHubHistoricalBackfillService#runBackfillBatch}, cooldowns/rate-limit gate included) the 60s
     * scheduler tick performs, but under this job's own progress reporting and cooperative
     * cancellation instead of the scheduler's fire-and-forget cadence.
     */
    public void backfill(WorkspaceConnectionRef ref, SyncExecutionHandle handle) {
        long workspaceId = ref.workspaceId();
        backfillService.repairCompletedRepositories(workspaceId, handle);
        int batchSize = syncSchedulerProperties.backfill().batchSize();

        while (!handle.isCancellationRequested()) {
            // Every target in the scope, not just the pending ones: the pending set shrinks as
            // repositories finish, and computing the denominator from it would make the bar retreat
            // every time one completed. Completed targets contribute their full high-water mark to both
            // sides of the fraction, so the total holds still and the bar only fills.
            List<SyncTarget> allTargets =
                    syncTargetProvider.getSyncTargetsForScope(workspaceId, IntegrationKind.GITHUB);
            List<SyncTarget> pending = allTargets.stream()
                    .filter(target -> !target.isBackfillComplete())
                    .toList();
            if (pending.isEmpty()) {
                break;
            }

            BackfillTally tally = new BackfillTally(allTargets);

            boolean anyWork = false;
            int reposDone = 0;
            for (SyncTarget target : pending) {
                if (handle.isCancellationRequested()) {
                    break;
                }
                int reposDoneSoFar = reposDone;
                int reposTotal = pending.size();
                // Report per vendor page rather than per batch: the handle owns the write budget, and
                // under-calling it would leave a manual backfill looking frozen for long stretches
                // before jumping straight to done.
                boolean didWork = backfillService.runBackfillBatch(
                        target,
                        batchSize,
                        (syncTargetId, repositoryName, phase, lowestNumberSeen, itemsSyncedInBatch) -> {
                            tally.observe(syncTargetId, phase, lowestNumberSeen);
                            handle.progress(
                                    tally.itemsProcessed(),
                                    tally.itemsTotal(),
                                    SyncProgress.ofResource(
                                            phase,
                                            step(
                                                    repositoryName,
                                                    phase,
                                                    lowestNumberSeen,
                                                    tally.highWaterMarkFor(syncTargetId, phase)),
                                            repositoryName,
                                            reposDoneSoFar,
                                            reposTotal));
                        });
                anyWork = anyWork || didWork;
                reposDone++;
                // Batch boundary: the checkpoint columns have just been written, so re-read them. The
                // live tally tracked one repo's page-level minimum; this folds in whatever the batch
                // actually persisted (including a repo that finished, or one that did no work at all).
                tally.refresh(syncTargetProvider.getSyncTargetsForScope(workspaceId, IntegrationKind.GITHUB));
                handle.progress(
                        tally.itemsProcessed(),
                        tally.itemsTotal(),
                        // Just the repository — "N of M" is already the progress bar's own reading
                        // (unitsCompleted/unitsTotal travel on the same record).
                        SyncProgress.ofResource(
                                SyncPhase.REPOSITORIES,
                                "Backfilled " + target.repositoryNameWithOwner(),
                                target.repositoryNameWithOwner(),
                                reposDone,
                                pending.size()));
            }

            if (!anyWork) {
                handle.reportWarnings();
                // Every pending repo was skipped this pass (cooldown / rate limit) — avoid a tight
                // spin loop; the scheduled backfill cycle keeps making progress at its own cadence.
                log.info(
                        "Manual backfill paused: reason=noProgressThisPass, workspaceId={}, reposPending={}",
                        workspaceId,
                        pending.size());
                break;
            }
        }

        // The loop exits with the flag still set only when it aborted on a cancel checkpoint (the
        // empty-pending and no-progress breaks leave it clear); declare it so the job finalizes CANCELLED.
        if (handle.isCancellationRequested()) {
            handle.reportCancelled();
        }
    }

    /**
     * The one human sentence the UI renders for a backfill page, e.g.
     * {@code "Backfilling ls1intum/Artemis: issues #4812 → #3200"}.
     *
     * <p>Backfill walks issue/PR numbers down toward #1, so the range reads as a countdown: high-water
     * mark on the left, live position on the right — the repository's own numbering rather than an
     * abstract percent.
     */
    static String step(String repositoryName, SyncPhase phase, int lowestNumberSeen, @Nullable Integer highWaterMark) {
        String entity = phase == SyncPhase.ISSUES ? "issues" : "pull requests";
        String range = highWaterMark == null ? "#" + lowestNumberSeen : "#" + highWaterMark + " → #" + lowestNumberSeen;
        return "Backfilling " + repositoryName + ": " + entity + " " + range;
    }
}
