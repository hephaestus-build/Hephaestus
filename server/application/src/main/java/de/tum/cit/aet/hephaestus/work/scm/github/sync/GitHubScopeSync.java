package de.tum.cit.aet.hephaestus.work.scm.github.sync;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.github.check.GitHubHeadCheckRunsReread;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.issuedependency.GitHubIssueDependencySyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.issuetype.GitHubIssueTypeSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.subissue.GitHubSubIssueSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.team.GitHubTeamSyncService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import java.time.Instant;
import java.util.OptionalInt;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Runs one GitHub scope's full sync: the comparison with the App installation, the organization's issue types, then
 * each repository with progress, rate-limit waits and a cooperative cancel between repositories, then the head
 * check-run reread, teams, sub-issues and issue dependencies, and, on a {@code RECONCILIATION}, the deletion sweep.
 * Scheduled and manual reads use the same job body. When the token is replaced during a step, that step runs again and the
 * sync goes on.
 *
 * @see GitHubDataSyncService
 */
@Component
public class GitHubScopeSync {

    private static final Logger log = LoggerFactory.getLogger(GitHubScopeSync.class);

    private final SyncTargetProvider syncTargetProvider;
    private final SyncContextProvider syncContextProvider;
    private final WorkspaceRepositoryMonitorService repositoryMonitors;
    private final GitHubDataSyncService dataSyncService;
    private final GitHubDeletionSweepService deletionSweepService;
    private final GitHubSubIssueSyncService subIssueSyncService;
    private final GitHubIssueTypeSyncService issueTypeSyncService;
    private final GitHubIssueDependencySyncService issueDependencySyncService;
    private final GitHubTeamSyncService teamSyncService;
    private final GitHubGraphQlClientProvider graphQlClientProvider;
    private final GitHubHeadCheckRunsReread headCheckRunsReread;
    private final SourceWrites sourceWrites;

    public GitHubScopeSync(
            SyncTargetProvider syncTargetProvider,
            SyncContextProvider syncContextProvider,
            WorkspaceRepositoryMonitorService repositoryMonitors,
            GitHubDataSyncService dataSyncService,
            GitHubDeletionSweepService deletionSweepService,
            GitHubSubIssueSyncService subIssueSyncService,
            GitHubIssueTypeSyncService issueTypeSyncService,
            GitHubIssueDependencySyncService issueDependencySyncService,
            GitHubTeamSyncService teamSyncService,
            GitHubGraphQlClientProvider graphQlClientProvider,
            GitHubHeadCheckRunsReread headCheckRunsReread,
            SourceWrites sourceWrites) {
        this.sourceWrites = sourceWrites;
        this.headCheckRunsReread = headCheckRunsReread;
        this.syncTargetProvider = syncTargetProvider;
        this.syncContextProvider = syncContextProvider;
        this.repositoryMonitors = repositoryMonitors;
        this.dataSyncService = dataSyncService;
        this.deletionSweepService = deletionSweepService;
        this.subIssueSyncService = subIssueSyncService;
        this.issueTypeSyncService = issueTypeSyncService;
        this.issueDependencySyncService = issueDependencySyncService;
        this.teamSyncService = teamSyncService;
        this.graphQlClientProvider = graphQlClientProvider;
    }

    /** A first read of an installation discovers its monitors before it reads the repositories. */
    public void syncNewConnection(long workspaceId, SyncExecutionHandle handle) {
        var installationId = session(workspaceId).installationId();
        boolean discovered = installationId == null || comparedWithInstallation(workspaceId, installationId);
        if (Thread.interrupted()) {
            handle.reportCancelled();
            return;
        }
        if (handle.stopsHere()) return;
        if (!discovered) {
            handle.reportWarnings(SyncProgress.of(SyncPhase.REPOSITORIES, "Repository discovery did not finish."));
            return;
        }
        dataSyncService.syncAllRepositories(workspaceId, handle);
    }

    public void syncWorkspaceNow(long workspaceId, SyncExecutionHandle handle, SyncJobType type) {
        run(session(workspaceId), handle, type);
    }

    private SyncSession session(long workspaceId) {
        return syncTargetProvider
                .getSyncSession(workspaceId, IntegrationKind.GITHUB)
                .orElseThrow(() -> new IllegalStateException("No GitHub sync scope for workspace "
                        + workspaceId
                        + ": it is not active, or its provider refused its credential"));
    }

    private void run(SyncSession scope, SyncExecutionHandle handle, SyncJobType type) {
        try {
            syncContextProvider.setContext(scope.syncContext());

            log.info("Starting scope sync: scopeId={}", scope.scopeId());

            SyncSession session = followInstallation(scope, handle);

            Runnable syncTask = syncContextProvider.wrapWithContext(() -> {
                // Report every phase boundary, not just the repository loop. A reconcile spends real
                // time in these org-level phases, and without a report the UI shows the previous phase's
                // last tick for their whole duration — the multi-phase sync reads as a stall.
                int totalRepos = session.syncTargets().size();
                reportPhase(handle, SyncPhase.ORGANIZATION, "Syncing organization issue types", 0, totalRepos);

                // Issue types are organization-level entities that issues reference, so they must
                // exist before repository sync processes issues.
                syncIssueTypes(session, handle);

                int reposProcessed = 0;
                for (SyncTarget target : session.syncTargets()) {
                    // Cooperative cancel checkpoint between repositories (matches the manual runner):
                    // a job cancelled mid-run stops before the next repo rather than mid-repository.
                    if (handle.stopsHere()) {
                        log.info(
                                "Scheduled sync cancelled between repositories: scopeId={}, reposProcessed={}, reposRemaining={}",
                                session.scopeId(),
                                reposProcessed,
                                totalRepos - reposProcessed);
                        break;
                    }
                    if (target.readSince(handle.startedAt())) {
                        if (target.recentSyncError() != null) handle.reportWarnings();
                        reposProcessed++;
                        continue;
                    }
                    // Wait for rate limit reset instead of aborting — ensures all repos
                    // get synced even when rate limit is exhausted mid-loop. Without this,
                    // skipped repos would have stale/NULL sync timestamps and miss both
                    // incremental updates and historical backfill eligibility.
                    if (graphQlClientProvider.isRateLimitCritical(session.scopeId())) {
                        log.info(
                                "Rate limit critical during scheduled sync, waiting for reset: scopeId={}, remaining={}, totalRepos={}, reposProcessed={}, reposRemaining={}",
                                session.scopeId(),
                                graphQlClientProvider.getRateLimitRemaining(session.scopeId()),
                                session.syncTargets().size(),
                                reposProcessed,
                                session.syncTargets().size() - reposProcessed);
                        try {
                            dataSyncService.waitForRateLimitReset(session.scopeId(), handle::isCancellationRequested);
                        } catch (InterruptedException e) {
                            log.info(
                                    "Scheduled sync interrupted while waiting for rate limit: scopeId={}, reposProcessed={}, reposRemaining={}",
                                    session.scopeId(),
                                    reposProcessed,
                                    session.syncTargets().size() - reposProcessed);
                            handle.reportCancelled();
                            return;
                        }
                        // The wait returns early on a cancel, so the repository it was waiting for is skipped.
                        if (handle.stopsHere()) {
                            break;
                        }
                    }
                    if (!again(session, () -> dataSyncService.syncSyncTarget(target))) {
                        if (Thread.interrupted()) {
                            handle.reportCancelled();
                            return;
                        }
                        handle.reportWarnings();
                    }
                    reposProcessed++;
                    handle.progress(
                            reposProcessed,
                            totalRepos,
                            // Just the repository — the "N of M" is already the progress bar's own
                            // reading (unitsCompleted/unitsTotal travel on the same record), so
                            // repeating it in the step text renders the same fact twice.
                            SyncProgress.ofResource(
                                    SyncPhase.REPOSITORIES,
                                    "Syncing " + target.repositoryNameWithOwner(),
                                    target.repositoryNameWithOwner(),
                                    reposProcessed,
                                    totalRepos));
                }

                // A cancel observed during the repo loop skips the remaining (cheaper) org-level phases —
                // cooperative best-effort, consistent with stopping between repositories above.
                if (handle.stopsHere()) {
                    return;
                }

                // A read of check runs that lagged its hook is made up here: only a later suite or status of the
                // head would read them again.
                if (!graphQlClientProvider.isRateLimitCritical(session.scopeId())) {
                    for (SyncTarget target : session.syncTargets()) {
                        headCheckRunsReread.reread(session.scopeId(), target.repositoryNameWithOwner());
                    }
                }

                // Sync teams AFTER repositories exist (team repo permissions need repos).
                reportPhase(handle, SyncPhase.TEAMS, "Syncing teams and memberships", reposProcessed, totalRepos);
                syncTeams(session, handle);

                if (handle.stopsHere()) {
                    return;
                }

                // Sub-issues and dependencies are scope-level relationships that need issues/PRs to
                // already exist; skip when rate limit is critically low to avoid wasting calls.
                if (!graphQlClientProvider.isRateLimitCritical(session.scopeId())) {
                    reportPhase(
                            handle,
                            SyncPhase.ISSUES,
                            "Linking sub-issues and issue dependencies",
                            reposProcessed,
                            totalRepos);
                    syncSubIssues(session, handle);
                    syncIssueDependencies(session, handle);
                } else {
                    log.warn(
                            "Skipped sub-issue and dependency sync: reason=rateLimitCritical, scopeId={}, remaining={}",
                            session.scopeId(),
                            graphQlClientProvider.getRateLimitRemaining(session.scopeId()));
                    handle.reportWarnings();
                }

                // Deletion sweep — RECONCILIATION only, and the one thing that makes RECONCILIATION
                // different from INITIAL. Everything above this line only ever upserts, so an issue or
                // pull request deleted upstream would otherwise survive here forever and keep inflating
                // the per-repository counts (webhooks are not redeliverable, and GitHub has no
                // pull_request.deleted event at all).
                //
                // Not on INITIAL: a mirror still being populated has nothing stale in it, and every row
                // not fetched yet would read as an upstream deletion.
                //
                // Last, deliberately: the sweep's set difference is only meaningful against a mirror
                // that has already had this run's upserts applied. Sweeping first would race the fetch
                // and tombstone rows that were about to arrive.
                // The sweep stops at its own checkpoints, between repositories and between listing pages.
                if (type == SyncJobType.RECONCILIATION) {
                    var sweep = again(session, () -> deletionSweepService.sweepScope(session.scopeId(), handle));
                    if (sweep.skipped()) {
                        // At least one repository's upstream listing could not be proven complete, so
                        // its deletions are still outstanding. Surface it rather than reporting a clean
                        // reconciliation that did not fully reconcile.
                        handle.reportWarnings();
                    }
                }
            });

            // Only a checkpoint that skipped work reports a cancel, so a request that arrives after the last
            // one leaves the finished run as it is.
            syncTask.run();
        } catch (InstallationNotFoundException e) {
            log.warn(
                    "Aborting scope sync: reason=installationDeleted, scopeId={}, installationId={}",
                    scope.scopeId(),
                    e.getInstallationId());
            throw e;
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (ConnectionEndedException e) {
            log.info("Stopped scope sync: reason=connectionEnded, scopeId={}", scope.scopeId());
            handle.reportCancelled();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to sync GitHub scope " + scope.scopeId(), e);
        } finally {
            syncContextProvider.clearContext();
        }
    }

    /**
     * Reports a phase boundary.
     *
     * <p>{@code reposProcessed}/{@code totalRepos} stay the job-global pair even for org-level phases,
     * which have no items of their own. Two reasons: inventing a second unit would make the bar jump
     * between scales as the sync moves between phases, and passing null here would blank a count the
     * repository loop already established — turning a determinate bar indeterminate mid-job. The phase
     * itself is the narrative; the bar keeps one meaning start to finish.
     */
    private static void reportPhase(
            SyncExecutionHandle handle, SyncPhase phase, String currentStep, int reposProcessed, int totalRepos) {
        handle.progress(reposProcessed, totalRepos, SyncProgress.of(phase, currentStep));
    }

    private void syncSubIssues(SyncSession session, SyncExecutionHandle handle) {
        try {
            log.debug("Starting sub-issues sync: scopeId={}", session.scopeId());
            again(session, () -> subIssueSyncService.syncSubIssuesForScope(session.scopeId()));
        } catch (InstallationNotFoundException | ConnectionEndedException | SyncRunLostException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to sync sub-issues: scopeId={}", session.scopeId(), e);
            handle.reportWarnings();
        }
    }

    private void syncTeams(SyncSession session, SyncExecutionHandle handle) {
        String accountLogin = session.accountLogin();
        if (accountLogin == null || accountLogin.isBlank()) {
            log.debug("Skipped team sync: reason=noAccountLogin, scopeId={}", session.scopeId());
            return;
        }

        // Skip if rate limit is critically low to avoid wasting API calls
        if (graphQlClientProvider.isRateLimitCritical(session.scopeId())) {
            log.warn(
                    "Skipped team sync: reason=rateLimitCritical, scopeId={}, remaining={}",
                    session.scopeId(),
                    graphQlClientProvider.getRateLimitRemaining(session.scopeId()));
            handle.reportWarnings();
            return;
        }

        try {
            log.debug("Starting team sync: scopeId={}", session.scopeId());
            OptionalInt teams =
                    again(session, () -> teamSyncService.syncTeamsForOrganization(session.scopeId(), accountLogin));
            if (teams.isPresent()) syncTargetProvider.updateTeamsSyncTimestamp(session.scopeId(), Instant.now());
            log.debug("Completed team sync: scopeId={}, teams={}", session.scopeId(), teams);
        } catch (InstallationNotFoundException | ConnectionEndedException | SyncRunLostException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to sync teams: scopeId={}", session.scopeId(), e);
            handle.reportWarnings();
        }
    }

    private void syncIssueTypes(SyncSession session, SyncExecutionHandle handle) {
        try {
            log.debug("Starting issue types sync: scopeId={}", session.scopeId());
            again(session, () -> issueTypeSyncService.syncIssueTypesForScope(session.scopeId()));
        } catch (InstallationNotFoundException | ConnectionEndedException | SyncRunLostException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to sync issue types: scopeId={}", session.scopeId(), e);
            handle.reportWarnings();
        }
    }

    private void syncIssueDependencies(SyncSession session, SyncExecutionHandle handle) {
        try {
            log.debug("Starting issue dependencies sync: scopeId={}", session.scopeId());
            again(session, () -> issueDependencySyncService.syncDependenciesForScope(session.scopeId()));
        } catch (InstallationNotFoundException | ConnectionEndedException | SyncRunLostException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to sync issue dependencies: scopeId={}", session.scopeId(), e);
            handle.reportWarnings();
        }
    }

    private <T> T again(SyncSession session, Supplier<T> step) {
        return sourceWrites.againAfterRenewal(session.scopeId(), IntegrationKind.GITHUB, step);
    }

    /**
     * The scope after its monitors followed the GitHub App installation, because an event about a repository that the
     * app gained or lost can be missed. A comparison that fails leaves the monitors as they are.
     */
    private SyncSession followInstallation(SyncSession scope, SyncExecutionHandle handle) {
        Long installationId = scope.installationId();
        if (installationId == null) return scope;
        if (!comparedWithInstallation(scope.scopeId(), installationId)) {
            handle.reportWarnings(SyncProgress.of(SyncPhase.REPOSITORIES, "Repository discovery did not finish."));
        }
        // A scope that ended in the meantime keeps its old targets: the sync of each one stops by itself.
        return syncTargetProvider
                .getSyncSession(scope.scopeId(), IntegrationKind.GITHUB)
                .orElse(scope);
    }

    private boolean comparedWithInstallation(Long scopeId, long installationId) {
        try {
            return repositoryMonitors.ensureAllInstallationRepositoriesCovered(installationId, null, true);
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (Exception e) {
            log.warn("Failed to compare repositories with the installation: scopeId={}", scopeId, e);
            return false;
        }
    }
}
