package de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync.backfill;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.work.activity.spi.ActivityLedgerRepair;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmReadTarget;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.sync.status.BackfillTally;
import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.SyncPass;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Historical backfill service for GitLab repositories.
 * <p>
 * Mirrors the GitHub {@link de.tum.cit.aet.hephaestus.work.integrations.github.sync.backfill.GitHubHistoricalBackfillService} but uses GitLab-specific
 * sync services with {@code CREATED_DESC} ordering to fetch historical data
 * that predates the initial incremental sync window.
 * <p>
 * Backfill state is tracked via the {@link SyncTargetProvider} SPI using the same
 * fields as GitHub backfill (highWaterMark, checkpoint, backfillLastRunAt).
 * <p>
 * Each cycle processes one batch per repository, respecting cooldowns between runs.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabHistoricalBackfillService {

    private static final Logger log = LoggerFactory.getLogger(GitLabHistoricalBackfillService.class);
    private static final Duration COOLDOWN_NORMAL = Duration.ofMinutes(5);
    private static final Duration COOLDOWN_ERROR = Duration.ofMinutes(15);

    private final ActivityLedgerRepair activityLedgerRepair;
    private final PullRequestRepository pullRequests;
    private final IssueRepository issues;
    private final GitLabProjectAdmission admission;
    private final SyncTargetProvider syncTargetProvider;
    private final RepositoryRepository repositoryRepository;
    private final RepositorySources repositorySources;
    private final @Nullable GitLabIssueSyncService issueSync;
    private final @Nullable GitLabMergeRequestSyncService mrSync;
    private final SyncSchedulerProperties syncSchedulerProperties;

    // Per-repository cooldown tracking for error backoff
    private final Map<Long, Cooldown> repositoryCooldowns = new ConcurrentHashMap<>();

    // Where a history pass goes on after it skipped an item. The saved cursor stays at the page of the
    // first skipped item, so that page is read again before history completes, also after a restart.
    // This continuation only lets the rest of history go on meanwhile; losing it costs a re-read.
    private final Map<HistoryKey, Continuation> continuations = new ConcurrentHashMap<>();

    public GitLabHistoricalBackfillService(
            SyncTargetProvider syncTargetProvider,
            RepositoryRepository repositoryRepository,
            RepositorySources repositorySources,
            @Nullable GitLabIssueSyncService issueSync,
            @Nullable GitLabMergeRequestSyncService mrSync,
            SyncSchedulerProperties syncSchedulerProperties,
            ActivityLedgerRepair activityLedgerRepair,
            PullRequestRepository pullRequests,
            IssueRepository issues,
            GitLabProjectAdmission admission) {
        this.syncTargetProvider = syncTargetProvider;
        this.repositoryRepository = repositoryRepository;
        this.repositorySources = repositorySources;
        this.issueSync = issueSync;
        this.mrSync = mrSync;
        this.syncSchedulerProperties = syncSchedulerProperties;
        this.activityLedgerRepair = activityLedgerRepair;
        this.pullRequests = pullRequests;
        this.issues = issues;
        this.admission = admission;
    }

    /**
     * Runs one backfill cycle across all active GitLab workspaces.
     * Processes one batch per repository that needs backfill.
     *
     * @return number of repositories processed
     */
    public int runBackfillCycle() {
        return runBackfillPass(null, null);
    }

    /** The explicit admin action rechecks completed history and repairs already stored activity. */
    public void repairCompletedRepositories(long workspaceId, SyncExecutionHandle handle) {
        var session = syncTargetProvider.getSyncSession(workspaceId, IntegrationKind.GITLAB);
        if (session.isEmpty()) return;
        Long providerId = getGitLabProviderId(workspaceId);
        if (providerId == null) {
            handle.reportWarnings();
            return;
        }
        var providers = admission.providersFor(Set.of(providerId));
        for (SyncTarget target : session.get().syncTargets()) {
            if (handle.isCancellationRequested()) return;
            try {
                if (syncTargetProvider.isRepositoryUnavailable(workspaceId, target.id())) continue;
                var repo = repositoryRepository
                        .findByNativeIdAndProviderId(target.nativeId(), providerId)
                        .orElseThrow(() -> new IllegalStateException("Stored repository not found"));
                var read = admission
                        .capture(workspaceId, repo, providers)
                        .filter(captured -> captured.connection().connectionId()
                                        == session.get().connectionId()
                                && captured.monitorId() == target.id())
                        .orElse(null);
                if (read == null) continue;
                admission.runWrite(read, () -> activityLedgerRepair.reconcileRepository(workspaceId, repo.getId()));
                if (!target.isPullRequestBackfillComplete()) continue;
                if (mrSync == null) continue;
                int total = mrSync.countMergeRequests(workspaceId, target.repositoryNameWithOwner());
                long stored = pullRequests.countStoredByRepositoryId(repo.getId());
                boolean incompleteCoverage = pullRequests.existsUnfinishedDiscussionRead(repo.getId())
                        || issues.existsUnknownCommentCount(workspaceId, repo.getId());
                if (!SyncTargetProvider.hasMaterialGap(stored, total) && !incompleteCoverage) continue;
                var restarted = admission.write(
                        read,
                        () -> syncTargetProvider
                                .restartCompletedBackfill(workspaceId, target.id(), total, stored, incompleteCoverage)
                                .orElse(null));
                if (restarted.isEmpty()) handle.reportWarnings();
            } catch (SyncRunLostException lost) {
                throw lost;
            } catch (RuntimeException e) {
                log.warn(
                        "Repository history repair failed: workspaceId={}, syncTargetId={}",
                        workspaceId,
                        target.id(),
                        e);
                handle.reportWarnings();
            }
        }
    }

    /**
     * One backfill pass, optionally threading the job's {@link SyncExecutionHandle} so a manually
     * triggered {@code BACKFILL} job reports per-repository progress and can be cancelled between
     * repositories — the per-connection entry point behind {@code GitLabIntegrationSyncRunner}.
     * Performs exactly the same per-repository step (cooldown and initial-sync gates included)
     * regardless of caller, under the handle's progress reporting instead of the scheduler's cadence.
     *
     * <p>Deliberately ignores {@link SyncSchedulerProperties.BackfillProperties#enabled()} — that flag
     * gates the scheduled cycle's tick ({@link #runBackfillCycle}'s caller), and a manually triggered
     * backfill is the point even when the scheduled cycle is administratively disabled.
     *
     * @param scopeFilter restrict to this workspace, or {@code null} for the whole fleet (the
     *                    scheduled cycle)
     * @param handle      the job handle to report progress on and poll for cancellation, or
     *                    {@code null} when no job owns this pass
     * @return number of repositories that made progress this pass
     */
    public int runBackfillPass(@Nullable Long scopeFilter, @Nullable SyncExecutionHandle handle) {
        if (issueSync == null && mrSync == null) return 0;

        List<SyncSession> sessions = scopeFilter == null
                ? syncTargetProvider.getSyncSessions(IntegrationKind.GITLAB)
                : syncTargetProvider.getSyncSession(scopeFilter, IntegrationKind.GITLAB).stream()
                        .toList();
        if (sessions.isEmpty()) return 0;

        int batchSize = syncSchedulerProperties.backfill().batchSize();
        int processed = 0;

        for (SyncSession session : sessions) {
            Long providerId = getGitLabProviderId(session.scopeId());
            if (providerId == null) {
                log.warn("Historical scan has no connected provider: workspaceId={}", session.scopeId());
                if (handle != null) handle.reportWarnings();
                continue;
            }

            // Determinate progress from the already-persisted high-water-mark / checkpoint columns.
            // Built over every target of the scope rather than only the pending ones, so the
            // denominator holds still as repositories complete instead of shrinking under the bar.
            //
            // Scoped per session because that is the grain the refresh below can re-read cheaply. Only
            // the handle-driven path reports at all, and it always filters to exactly one session.
            BackfillTally tally = new BackfillTally(session.syncTargets());
            int reposTotal = (int) session.syncTargets().stream()
                    .filter(t -> !t.isBackfillComplete())
                    .count();
            int reposDone = 0;

            var providers = admission.providersFor(Set.of(providerId));
            for (SyncTarget target : session.syncTargets()) {
                if (syncTargetProvider.isRepositoryUnavailable(session.scopeId(), target.id())) {
                    continue;
                }
                if (handle != null && handle.isCancellationRequested()) {
                    return processed;
                }
                if (target.isBackfillComplete()) continue;
                if (isOnCooldown(target.id(), handle != null)) continue;

                // Only backfill repos that have completed initial sync
                if (target.lastIssuesSyncedAt() == null && target.lastPullRequestsSyncedAt() == null) {
                    continue;
                }

                Optional<Repository> repoOpt =
                        repositoryRepository.findByNativeIdAndProviderId(target.nativeId(), providerId);

                if (repoOpt.isEmpty()) continue;
                Repository repo = repoOpt.get();

                var read = admission
                        .capture(session.scopeId(), repo, providers)
                        .filter(captured -> captured.connection().connectionId() == session.connectionId()
                                && captured.monitorId() == target.id())
                        .orElse(null);
                if (read == null) continue;
                boolean worked;
                try {
                    worked = backfillRepository(session.scopeId(), repo, target, issueSync, mrSync, batchSize, read);
                } catch (ConnectionEndedException ended) {
                    continue;
                }
                if (!admission.current(read)) continue;

                if (worked) {
                    processed++;
                }
                reposDone++;
                if (handle != null) {
                    // Re-read the checkpoint columns the batch just wrote, then report. A per-repository
                    // tick is already the right grain here, unlike GitHub's per-page reporting: a GitLab
                    // batch is bounded by ITEM count (batch-size = 25 items), not page count, so one
                    // repository's batch is a page or two of vendor I/O — seconds, not the minutes a
                    // 25-page GitHub batch takes.
                    tally.refresh(syncTargetProvider.getSyncTargetsForScope(session.scopeId(), IntegrationKind.GITLAB));
                    handle.progress(
                            tally.itemsProcessed(),
                            tally.itemsTotal(),
                            SyncProgress.ofResource(
                                    SyncPhase.REPOSITORIES,
                                    "Checked history for " + target.repositoryNameWithOwner() + ": " + reposDone
                                            + " of " + reposTotal,
                                    target.repositoryNameWithOwner(),
                                    reposDone,
                                    reposTotal));
                }
            }
        }

        return processed;
    }

    public Set<Long> pendingTargetIds(long workspaceId) {
        return syncTargetProvider.getSyncSession(workspaceId, IntegrationKind.GITLAB).stream()
                .flatMap(session -> session.syncTargets().stream())
                .filter(target -> !target.isBackfillComplete())
                .map(SyncTarget::id)
                .collect(Collectors.toUnmodifiableSet());
    }

    public boolean hasPendingTargets(long workspaceId, Set<Long> originalIds) {
        return pendingTargetIds(workspaceId).stream().anyMatch(originalIds::contains);
    }

    private boolean backfillRepository(
            Long scopeId,
            Repository repo,
            SyncTarget target,
            @Nullable GitLabIssueSyncService issueSync,
            @Nullable GitLabMergeRequestSyncService mrSync,
            int batchSize,
            GitLabProjectAdmission.ProjectRead start) {
        if (!admission.current(start)) return false;
        String safeName = sanitizeForLog(repo.getNameWithOwner());
        boolean didWork = false;
        boolean attempted = false;
        boolean retrying = false;
        boolean rereading = false;

        // Backfill issues
        if (issueSync != null && !target.isIssueBackfillComplete()) {
            attempted = true;
            var key = new HistoryKey(target.id(), SyncCursorKind.ISSUE);
            Continuation held = heldContinuation(key, target.issueSyncCursor());
            retrying = held != null;
            try {
                BackfillBatchResult result = issueSync.backfillIssues(
                        scopeId, repo, held != null ? held.nextCursor() : target.issueSyncCursor(), batchSize, start);

                if (!admission.current(start)) return didWork;
                if (result.aborted()) {
                    admission.runWrite(
                            start,
                            () -> syncTargetProvider.updateSyncError(
                                    target.id(), SyncPass.HISTORICAL_BACKFILL, "Historical issue backfill aborted"));
                    repositoryCooldowns.put(target.id(), Cooldown.afterError(COOLDOWN_ERROR));
                    return false;
                }

                if (madeProgress(result)) {
                    didWork = true;
                    PassState state = applyBatch(target, key, held, result, start);
                    retrying |= state != PassState.CLEAN;
                    rereading |= state == PassState.REREAD;
                }
            } catch (SyncRunLostException lost) {
                throw lost;
            } catch (Exception e) {
                if (!admission.current(start)) return didWork;
                admission.runWrite(
                        start,
                        () -> syncTargetProvider.updateSyncError(
                                target.id(),
                                SyncPass.HISTORICAL_BACKFILL,
                                "Historical issue backfill failed ("
                                        + e.getClass().getSimpleName() + ")"));
                log.warn("Issue backfill failed: repo={}", safeName, e);
                repositoryCooldowns.put(target.id(), Cooldown.afterError(COOLDOWN_ERROR));
                return didWork;
            }
        }

        // Backfill merge requests
        if (mrSync != null && !target.isPullRequestBackfillComplete()) {
            attempted = true;
            // Each history is a listing of its own: a token that was renewed during the issues authorizes this one.
            var read = admission.renewed(start);
            var key = new HistoryKey(target.id(), SyncCursorKind.PULL_REQUEST);
            Continuation held = heldContinuation(key, target.pullRequestSyncCursor());
            retrying |= held != null;
            try {
                BackfillBatchResult result = mrSync.backfillMergeRequests(
                        scopeId,
                        repo,
                        held != null ? held.nextCursor() : target.pullRequestSyncCursor(),
                        batchSize,
                        read);

                if (!admission.current(read)) return didWork;
                if (result.aborted()) {
                    admission.runWrite(
                            read,
                            () -> syncTargetProvider.updateSyncError(
                                    target.id(),
                                    SyncPass.HISTORICAL_BACKFILL,
                                    "Historical merge request backfill aborted"));
                    repositoryCooldowns.put(target.id(), Cooldown.afterError(COOLDOWN_ERROR));
                    return didWork;
                }

                if (madeProgress(result)) {
                    didWork = true;
                    PassState state = applyBatch(target, key, held, result, read);
                    retrying |= state != PassState.CLEAN;
                    rereading |= state == PassState.REREAD;
                }
            } catch (SyncRunLostException lost) {
                throw lost;
            } catch (Exception e) {
                if (!admission.current(read)) return didWork;
                admission.runWrite(
                        read,
                        () -> syncTargetProvider.updateSyncError(
                                target.id(),
                                SyncPass.HISTORICAL_BACKFILL,
                                "Historical merge request backfill failed ("
                                        + e.getClass().getSimpleName() + ")"));
                log.warn("MR backfill failed: repo={}", safeName, e);
                repositoryCooldowns.put(target.id(), Cooldown.afterError(COOLDOWN_ERROR));
                return didWork;
            }
        }

        if (!admission.current(start)) return didWork;
        var read = admission.renewed(start);
        if (syncTargetProvider
                .findSyncTargetById(target.id())
                .filter(SyncTarget::isBackfillComplete)
                .isPresent()) {
            try {
                admission.runWrite(read, () -> activityLedgerRepair.reconcileRepository(scopeId, repo.getId()));
            } catch (SyncRunLostException lost) {
                throw lost;
            } catch (RuntimeException e) {
                log.warn("Activity ledger repair failed: workspaceId={}, repositoryId={}", scopeId, repo.getId(), e);
            }
        }

        if (didWork) {
            admission.runWrite(
                    read,
                    () -> syncTargetProvider.updateBackfillState(
                            target.id(), SyncCursorKind.ISSUE, null, null, Instant.now()));
            // A re-read of skipped items waits like an error, so an item that keeps failing is not read
            // again in a tight loop, also not by a manually started backfill.
            repositoryCooldowns.put(
                    target.id(),
                    rereading ? Cooldown.afterError(COOLDOWN_ERROR) : Cooldown.afterProgress(COOLDOWN_NORMAL));
        }

        if (attempted && !retrying) {
            admission.runWrite(
                    read, () -> syncTargetProvider.updateSyncError(target.id(), SyncPass.HISTORICAL_BACKFILL, null));
        }

        return didWork;
    }

    private static boolean madeProgress(BackfillBatchResult result) {
        return result.count() > 0 || result.complete() || result.nextCursor() != null || result.skipped() > 0;
    }

    /** The continuation recorded for this history, if the saved cursor still holds the skipped page. */
    private @Nullable Continuation heldContinuation(HistoryKey key, @Nullable String savedCursor) {
        Continuation held = continuations.get(key);
        if (held == null || Objects.equals(held.heldCursor(), savedCursor)) return held;
        continuations.remove(key, held);
        return null;
    }

    /**
     * Saves one batch of one history.
     *
     * <p>An item that could not be stored keeps the saved cursor at its page, and the rest of history goes
     * on from the continuation. When the final page is read while an item is owed, history does not
     * complete: the next batch reads again from the saved cursor. The sync error names the skip until a
     * pass reads every item.
     */
    private PassState applyBatch(
            SyncTarget target,
            HistoryKey key,
            @Nullable Continuation held,
            BackfillBatchResult result,
            GitLabProjectAdmission.ProjectRead read) {
        boolean issues = key.kind() == SyncCursorKind.ISSUE;
        boolean owesItems = held != null || result.skipped() > 0;
        boolean complete = result.complete() && !owesItems;
        boolean initialized = issues ? target.isIssueBackfillInitialized() : target.isPullRequestBackfillInitialized();

        // The high-water mark is captured on the first batch; 0 means a history without items.
        Integer highWaterMark = !initialized && (result.maxIid() > 0 || complete) ? Math.max(0, result.maxIid()) : null;
        // The checkpoint is the lowest IID read (backfill counts down); 0 marks history complete.
        Integer checkpoint = null;
        if (complete) {
            checkpoint = 0;
        } else if (result.minIid() > 0) {
            checkpoint = result.minIid();
        }
        Integer savedCheckpoint = checkpoint;
        String savedCursor = result.skipped() > 0 ? result.retryCursor() : result.nextCursor();

        boolean saved = admission.runWrite(read, () -> {
            if (issues) {
                syncTargetProvider.updateBackfillState(
                        target.id(), SyncCursorKind.ISSUE, highWaterMark, savedCheckpoint, null);
            } else {
                syncTargetProvider.updateBackfillState(
                        target.id(), SyncCursorKind.PULL_REQUEST, highWaterMark, savedCheckpoint, null);
            }
            if (held == null) syncTargetProvider.updateSyncCursor(target.id(), key.kind(), savedCursor);
            if (result.skipped() > 0) {
                syncTargetProvider.updateSyncError(
                        target.id(),
                        SyncPass.HISTORICAL_BACKFILL,
                        "Historical " + (issues ? "issue" : "merge request")
                                + " backfill could not store some items (" + result.skipped()
                                + " in the last batch). It reads them again before history completes.");
            }
        });

        // Mostly a token that was renewed during the batch. How far it came is then not recorded, and the next batch
        // reads the same pages again.
        if (!saved) return PassState.HOLDING;

        String next = result.nextCursor();
        if (!owesItems || result.complete()) {
            continuations.remove(key);
        } else if (next != null) {
            String heldCursor = held != null ? held.heldCursor() : result.retryCursor();
            continuations.put(key, new Continuation(heldCursor, next));
        }

        if (!owesItems) return PassState.CLEAN;
        return result.complete() ? PassState.REREAD : PassState.HOLDING;
    }

    /** One history of one repository: its issues or its merge requests. */
    private record HistoryKey(long syncTargetId, SyncCursorKind kind) {}

    /** The saved cursor at the first skipped item's page, and where the pass reads next. */
    private record Continuation(@Nullable String heldCursor, String nextCursor) {}

    /** Whether a history owes items after a batch, and whether it reads them again now. */
    private enum PassState {
        CLEAN,
        HOLDING,
        REREAD,
    }

    /**
     * Whether this repository is gated right now.
     *
     * <p>The two cooldowns answer different questions, so a job-driven pass treats them differently.
     * {@code COOLDOWN_ERROR} is backoff against a vendor that just failed and applies to everybody.
     * {@code COOLDOWN_NORMAL} is only tick-spacing: it stops the 60s scheduler from spending every tick
     * on the same repository. An administrator who clicked "Run backfill" is the pacing signal, and
     * honoring the success cooldown there would end their run after a single productive pass — the two
     * identical-looking buttons would then mean different things on GitHub and GitLab. Rate limiting is
     * enforced inside the sync services regardless of caller, so dropping the spacing cannot outrun the
     * vendor.
     *
     * @param jobDriven {@code true} when a {@link SyncExecutionHandle} owns this pass
     */
    private boolean isOnCooldown(Long syncTargetId, boolean jobDriven) {
        Cooldown cooldown = repositoryCooldowns.get(syncTargetId);
        if (cooldown == null || !Instant.now().isBefore(cooldown.until())) return false;
        return cooldown.afterError() || !jobDriven;
    }

    /** A repository's cooldown, tagged with why it was applied. */
    private record Cooldown(Instant until, boolean afterError) {
        static Cooldown afterError(Duration duration) {
            return new Cooldown(Instant.now().plus(duration), true);
        }

        static Cooldown afterProgress(Duration duration) {
            return new Cooldown(Instant.now().plus(duration), false);
        }
    }

    /** The provider of the active connection, including workspaces with no mirrored organization. */
    private @Nullable Long getGitLabProviderId(long workspaceId) {
        return ScmReadTarget.providerId(repositorySources, workspaceId, IntegrationKind.GITLAB)
                .orElse(null);
    }
}
