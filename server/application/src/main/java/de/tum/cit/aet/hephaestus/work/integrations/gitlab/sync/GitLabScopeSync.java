package de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuetype.GitLabIssueTypeSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.organization.GitLabGroupMemberSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.organization.GitLabGroupSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.organization.GitLabSelectedMembershipProjection;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.organization.GitLabSyncResult;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.team.GitLabTeamSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.SyncPass;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Runs one GitLab scope's full sync in its phase order: the group's projects, its
 * memberships and issue types, the repository phases of {@link GitLabRepositorySync}, the teams, the members of
 * selected projects, and, on a {@code RECONCILIATION}, the deletion sweep. Each group phase calls its own entity sync
 * service; a {@code null} one skips its phase.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabScopeSync {

    private static final Logger log = LoggerFactory.getLogger(GitLabScopeSync.class);

    private final SyncTargetProvider syncTargetProvider;
    private final SyncContextProvider syncContextProvider;
    private final GitLabDeletionSweepService deletionSweepService;
    private final GitLabOrganizationLinkService organizationLinkService;
    private final GitLabRepositoryMonitors repositoryMonitors;
    private final WorkspaceLookup workspaceLookup;
    private final GitLabRepositorySync repositorySync;
    private final @Nullable GitLabGroupSyncService groupSync;
    private final @Nullable GitLabGroupMemberSyncService groupMemberSync;
    private final @Nullable GitLabIssueTypeSyncService issueTypeSync;
    private final @Nullable GitLabTeamSyncService teamSync;
    private final @Nullable GitLabSelectedMembershipProjection selectedMembershipProjection;

    public GitLabScopeSync(
            SyncTargetProvider syncTargetProvider,
            SyncContextProvider syncContextProvider,
            GitLabDeletionSweepService deletionSweepService,
            GitLabOrganizationLinkService organizationLinkService,
            GitLabRepositoryMonitors repositoryMonitors,
            WorkspaceLookup workspaceLookup,
            GitLabRepositorySync repositorySync,
            @Nullable GitLabGroupSyncService groupSync,
            @Nullable GitLabGroupMemberSyncService groupMemberSync,
            @Nullable GitLabIssueTypeSyncService issueTypeSync,
            @Nullable GitLabTeamSyncService teamSync,
            @Nullable GitLabSelectedMembershipProjection selectedMembershipProjection) {
        this.syncTargetProvider = syncTargetProvider;
        this.syncContextProvider = syncContextProvider;
        this.deletionSweepService = deletionSweepService;
        this.organizationLinkService = organizationLinkService;
        this.repositoryMonitors = repositoryMonitors;
        this.workspaceLookup = workspaceLookup;
        this.repositorySync = repositorySync;
        this.groupSync = groupSync;
        this.groupMemberSync = groupMemberSync;
        this.issueTypeSync = issueTypeSync;
        this.teamSync = teamSync;
        this.selectedMembershipProjection = selectedMembershipProjection;
    }

    /**
     * Run the same warning-aware body used by the scheduled path for one manual job.
     *
     * <p>{@code type} is forwarded rather than dropped. It decides the only two differences between an
     * {@code INITIAL} and a {@code RECONCILIATION} run: a {@code RECONCILIATION} ends with the deletion sweep, and
     * an {@code INITIAL} links commits to every merge request instead of only to those updated since the
     * repository's watermark.
     */
    public void syncWorkspaceNow(long workspaceId, SyncExecutionHandle handle, SyncJobType type) {
        if (!run(workspaceId, handle, type, true, null))
            throw new IllegalStateException("No GitLab sync scope for workspace "
                    + workspaceId
                    + ": it is not active, or its provider refused its credential");
    }

    /** The first read has already discovered the projects and made their monitors. */
    public boolean afterDiscovery(long workspaceId, SyncExecutionHandle handle) {
        return run(workspaceId, handle, SyncJobType.INITIAL, false, null);
    }

    /** A page or a completed read in this job proves that discovery already ran. */
    public boolean reachedProjects(long workspaceId, SyncExecutionHandle handle) {
        return reachedProjects(
                syncTargetProvider.getSyncTargetsForScope(workspaceId, IntegrationKind.GITLAB), handle.startedAt());
    }

    private static boolean reachedProjects(List<SyncTarget> targets, @Nullable Instant start) {
        if (start == null) return false;
        for (var target : targets) {
            var issues = target.issueRecentWindow();
            var requests = target.pullRequestRecentWindow();
            if (since(start, target.lastIssuesSyncedAt())
                    || since(start, target.lastPullRequestsSyncedAt())
                    || (issues != null && since(start, issues.startedAt()))
                    || (requests != null && since(start, requests.startedAt()))) return true;
        }
        return false;
    }

    private static boolean since(Instant start, @Nullable Instant read) {
        return read != null && !read.isBefore(start);
    }

    public void readWaiting(long workspaceId, Set<Long> waiting, SyncExecutionHandle handle) {
        if (!waiting.isEmpty() && !run(workspaceId, handle, SyncJobType.INITIAL, false, waiting)) {
            GitLabSyncReports.warn(
                    handle, SyncResult.Status.ABORTED_ERROR, SyncPhase.CONNECTION, "Sync eligibility check", null);
        }
    }

    private boolean run(
            long workspaceId,
            SyncExecutionHandle handle,
            SyncJobType type,
            boolean discover,
            @Nullable Set<Long> waiting) {
        var session = syncTargetProvider.getSyncSession(workspaceId, IntegrationKind.GITLAB);
        session.ifPresent(active -> read(active, handle, type, discover, waiting));
        return session.isPresent();
    }

    @SuppressWarnings(
            "InterruptedInCatchBlock") // Clear the flag so the job service can release the job in the database.
    private void read(
            SyncSession started,
            SyncExecutionHandle handle,
            SyncJobType type,
            boolean discover,
            @Nullable Set<Long> waiting) {
        Long scopeId = started.scopeId();
        syncContextProvider.setContext(started.syncContext());
        try {
            log.info("Starting GitLab workspace sync: scopeId={}", scopeId);

            SyncSession session = waiting == null ? atPresentGroupPath(started, handle) : started;
            if (session == null) {
                log.info("Stopped GitLab workspace sync: reason=scopeNotEligible, scopeId={}", scopeId);
                GitLabSyncReports.warn(
                        handle,
                        SyncResult.Status.ABORTED_ERROR,
                        SyncPhase.CONNECTION,
                        "Sync eligibility check",
                        started.accountLogin());
                return;
            }

            if (session.accountLogin() == null || session.accountLogin().isBlank()) {
                log.warn("No accountLogin for GitLab workspace, skipping: scopeId={}", scopeId);
                GitLabSyncReports.warn(
                        handle, SyncResult.Status.ABORTED_ERROR, SyncPhase.CONNECTION, "Connected group check", null);
                return;
            }

            if (waiting == null && !reachedProjects(session.syncTargets(), handle.startedAt())) {
                if (discover) syncGroupProjects(session, handle);
                syncGroupMembers(session, handle);
                syncIssueTypes(session, handle);
                // Group milestones must exist before a project can link its issues to them.
                repositorySync.syncGroupMilestones(session, handle);
            }

            // Phase 3: Per-repository sync (labels, milestones, issues, MRs, collaborators) —
            // the dominant-cost phase, where cancel/progress are threaded through the handle.
            Map<Long, String> resourceErrors = new HashMap<>();
            Map<Long, GitLabProjectAdmission.ProjectRead> reads = new HashMap<>();
            var cancellation = new GitLabSyncReports.Cancellation(handle);
            List<Repository> availableRepos =
                    repositorySync.syncRepositories(session, cancellation, resourceErrors, reads, type, waiting);
            if (!syncTargetProvider.isScopeActiveForSync(scopeId, IntegrationKind.GITLAB)) {
                log.info("Stopped GitLab workspace sync: reason=scopeNotEligible, scopeId={}", scopeId);
                GitLabSyncReports.warn(
                        handle,
                        SyncResult.Status.ABORTED_ERROR,
                        SyncPhase.CONNECTION,
                        "Sync eligibility check",
                        session.accountLogin());
                return;
            }

            // A cancel observed during the repo phase skips the remaining phases (cooperative best-effort).
            if (!cancellation.stopsHere()) {
                // Phase 4: Post-repo sync (sub-issues, dependencies — needs issues to exist)
                repositorySync.syncPostRepo(session, handle, resourceErrors, availableRepos, reads);
            }

            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            resourceErrors.forEach((targetId, error) -> {
                if (error != null || !handle.isCancellationRequested()) {
                    syncTargetProvider.updateSyncError(targetId, SyncPass.RECENT, error);
                }
            });

            if (waiting == null && !cancellation.stopsHere()) {
                // Phase 5: Sync teams (subgroups)
                syncTeams(session, handle);

                // Phase 5.5: A workspace that selected its projects takes its members from what they grant
                projectSelectedMembers(session, handle, cancellation);

                // Phase 6: Deletion sweep — RECONCILIATION only (syncWorkspaceNow lists how the two types
                // differ). Every phase above only ever upserts, so an
                // issue or merge request deleted upstream would otherwise survive here forever and keep
                // inflating the per-project counts — and GitLab emits no issue/MR-deletion webhook at
                // all, so there is not even a missed event that could heal it.
                //
                // Not on INITIAL: a mirror still being populated has nothing stale in it, and every row
                // not fetched yet would read as an upstream deletion to a set difference.
                //
                // Last, deliberately: the sweep's set difference is only meaningful against a mirror that
                // has already had this run's upserts applied. Sweeping first would race the fetch and
                // tombstone rows that were about to arrive.
                // A cancel that the member projection consumed skips the sweep without a second report.
                if (type == SyncJobType.RECONCILIATION && !cancellation.stopsHere()) {
                    GitLabDeletionSweepService.SweepOutcome sweep = deletionSweepService.sweepScope(scopeId, handle);
                    if (sweep.skipped()) {
                        // At least one project's upstream listing could not be proven complete, so its
                        // deletions are still outstanding. Surface it rather than reporting a clean
                        // reconciliation that did not fully reconcile.
                        GitLabSyncReports.warn(
                                handle,
                                SyncResult.Status.ABORTED_ERROR,
                                SyncPhase.SWEEP,
                                "Deletion sweep",
                                session.accountLogin());
                    }
                }
            }

            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            log.info("Completed GitLab workspace sync: scopeId={}", scopeId);
        } catch (InterruptedException stopped) {
            Thread.interrupted();
            handle.reportCancelled();
        } finally {
            syncContextProvider.clearContext();
        }
    }

    /**
     * The session with the path that the connected group has now, because each phase asks for the group by its path.
     * When GitLab does not answer, the stored path stays: each phase compares the ID in its answer. {@code null} when
     * the connection ended or its token was replaced during the read, or when the workspace does not sync under the new
     * path.
     */
    private @Nullable SyncSession atPresentGroupPath(SyncSession session, @Nullable SyncExecutionHandle handle) {
        if (teamSync == null) return session;
        try {
            if (!teamSync.refreshGroupPath(session.scopeId())) return session;
        } catch (ConnectionEndedException e) {
            return null;
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (RuntimeException e) {
            log.warn("Failed to read the connected GitLab group: scopeId={}", session.scopeId(), e);
            GitLabSyncReports.warn(
                    handle,
                    SyncResult.Status.ABORTED_ERROR,
                    SyncPhase.CONNECTION,
                    "Connected group check",
                    session.accountLogin());
            return session;
        }
        log.info("Stored the new path of a GitLab group: scopeId={}", session.scopeId());
        return syncTargetProvider
                .getSyncSession(session.scopeId(), IntegrationKind.GITLAB)
                .filter(current -> current.connectionId() == session.connectionId())
                .orElse(null);
    }

    private void syncGroupProjects(SyncSession session, @Nullable SyncExecutionHandle handle) {
        if (groupSync == null) return;

        try {
            GitLabSyncResult result =
                    groupSync.syncGroupProjects(session.scopeId(), session.accountLogin(), session.serverUrl());
            log.info(
                    "GitLab group project sync: scopeId={}, status={}, synced={}, pages={}",
                    session.scopeId(),
                    result.status(),
                    result.synced().size(),
                    result.pagesCompleted());

            // This also monitors projects created since the workspace was set up, and links the organization that an
            // earlier discovery did not find. A partial listing proves the projects that it holds, and a project that
            // it misses keeps its monitor and its work.
            if (!result.synced().isEmpty()) {
                workspaceLookup.find(session.scopeId()).ifPresent(workspace -> {
                    organizationLinkService.link(workspace);
                    repositoryMonitors.monitorAllowed(workspace, session.connectionId(), result.synced());
                });
            }
            GitLabSyncReports.warn(
                    handle,
                    switch (result.status()) {
                        case COMPLETED -> SyncResult.Status.COMPLETED;
                        case COMPLETED_WITH_ERRORS -> SyncResult.Status.COMPLETED_WITH_WARNINGS;
                        case ABORTED_RATE_LIMIT -> SyncResult.Status.ABORTED_RATE_LIMIT;
                        case ABORTED_ERROR -> SyncResult.Status.ABORTED_ERROR;
                    },
                    SyncPhase.REPOSITORIES,
                    "Project discovery",
                    session.accountLogin());
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (Exception e) {
            log.error("Failed GitLab group project sync: scopeId={}", session.scopeId(), e);
            GitLabSyncReports.warn(
                    handle,
                    SyncResult.Status.ABORTED_ERROR,
                    SyncPhase.REPOSITORIES,
                    "Project discovery",
                    session.accountLogin());
        }
    }

    private void syncGroupMembers(SyncSession session, @Nullable SyncExecutionHandle handle) {
        if (groupMemberSync == null) return;

        try {
            groupMemberSync
                    .connectedOrganization(session.scopeId(), session.accountLogin())
                    .ifPresent(org -> {
                        int count =
                                groupMemberSync.syncGroupMemberships(session.scopeId(), session.accountLogin(), org);
                        log.info("GitLab membership sync: scopeId={}, membersSynced={}", session.scopeId(), count);
                        if (count < 0) {
                            GitLabSyncReports.warn(
                                    handle,
                                    SyncResult.Status.ABORTED_ERROR,
                                    SyncPhase.ORGANIZATION,
                                    "Group membership sync",
                                    session.accountLogin());
                        }
                    });
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (Exception e) {
            log.error("Failed GitLab membership sync: scopeId={}", session.scopeId(), e);
            GitLabSyncReports.warn(
                    handle,
                    SyncResult.Status.ABORTED_ERROR,
                    SyncPhase.ORGANIZATION,
                    "Group membership sync",
                    session.accountLogin());
        }
    }

    private void syncIssueTypes(SyncSession session, @Nullable SyncExecutionHandle handle) {
        if (issueTypeSync == null) return;

        try {
            int count = issueTypeSync.syncIssueTypesForGroup(session.scopeId(), session.accountLogin());
            log.info("GitLab issue type sync: scopeId={}, types={}", session.scopeId(), count);
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (Exception e) {
            log.error("Failed GitLab issue type sync: scopeId={}", session.scopeId(), e);
            GitLabSyncReports.warn(
                    handle,
                    SyncResult.Status.ABORTED_ERROR,
                    SyncPhase.ISSUES,
                    "Issue type sync",
                    session.accountLogin());
        }
    }

    private void syncTeams(SyncSession session, @Nullable SyncExecutionHandle handle) {
        if (teamSync == null) return;

        try {
            var source = syncTargetProvider.beginListing(session.scopeId(), IntegrationKind.GITLAB);
            GitLabTeamSyncService.Result result = teamSync.syncTeamsForGroup(session.scopeId(), session.accountLogin());
            log.info(
                    "GitLab team sync: scopeId={}, teams={}, complete={}",
                    session.scopeId(),
                    result.teams(),
                    result.complete());
            // An incomplete listing keeps the stored graph and leaves the watermark behind, so the next run retries.
            if (result.complete() && !Thread.currentThread().isInterrupted()) {
                syncTargetProvider.updateScopeSyncTimestamp(
                        session.scopeId(), source, WorkspaceSyncStates.Part.TEAMS, Instant.now());
            } else {
                GitLabSyncReports.warn(
                        handle, SyncResult.Status.ABORTED_ERROR, SyncPhase.TEAMS, "Team sync", session.accountLogin());
            }
        } catch (ConnectionEndedException e) {
            log.info("Stopped GitLab team sync: reason=connectionEnded, scopeId={}", session.scopeId());
            GitLabSyncReports.warn(
                    handle, SyncResult.Status.ABORTED_ERROR, SyncPhase.TEAMS, "Team sync", session.accountLogin());
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (Exception e) {
            log.error("Failed GitLab team sync: scopeId={}", session.scopeId(), e);
            GitLabSyncReports.warn(
                    handle, SyncResult.Status.ABORTED_ERROR, SyncPhase.TEAMS, "Team sync", session.accountLogin());
        }
    }

    private void projectSelectedMembers(
            SyncSession session, @Nullable SyncExecutionHandle handle, GitLabSyncReports.Cancellation cancellation) {
        // A cancel may arrive during the team phase, after the outer check.
        if (selectedMembershipProjection == null || cancellation.stopsHere()) return;

        try {
            GitLabSelectedMembershipProjection.Outcome outcome =
                    selectedMembershipProjection.project(session.scopeId());
            log.info("GitLab selected membership projection: scopeId={}, outcome={}", session.scopeId(), outcome);
            // Nothing changed; the next sync reads again.
            if (outcome == GitLabSelectedMembershipProjection.Outcome.UNKNOWN
                    || outcome == GitLabSelectedMembershipProjection.Outcome.STALE) {
                GitLabSyncReports.warn(
                        handle,
                        SyncResult.Status.ABORTED_ERROR,
                        SyncPhase.ORGANIZATION,
                        "Member projection",
                        session.accountLogin());
            }
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (Exception e) {
            log.error("Failed GitLab selected membership projection: scopeId={}", session.scopeId(), e);
            GitLabSyncReports.warn(
                    handle,
                    SyncResult.Status.ABORTED_ERROR,
                    SyncPhase.ORGANIZATION,
                    "Member projection",
                    session.accountLogin());
        }
    }
}
