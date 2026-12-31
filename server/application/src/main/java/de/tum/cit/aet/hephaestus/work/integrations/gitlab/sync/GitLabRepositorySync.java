package de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.work.activity.spi.ActivityLedgerRepair;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.commit.GitLabCommitBackfillService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.commit.GitLabCommitMergeRequestLinker;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.commit.GitLabCommitSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabWatermarks;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuedependency.GitLabIssueDependencySyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.label.GitLabLabelSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.milestone.GitLabMilestoneSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectMemberSync;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectVisibility;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.repository.GitLabProjectSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.subissue.GitLabSubIssueSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabReadProgress;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmReadTarget;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.exception.RepositoryNotFoundOnGitProviderException;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.exception.StaleRepositoryMetadataException;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitFetchError;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryFetchException;
import de.tum.cit.aet.hephaestus.work.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.sync.RecentWindows;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.RecentWindow;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.SyncType;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Runs the repository phases of one GitLab scope's sync under project admission: the group milestone fan-out, then
 * each monitored repository's metadata, labels, milestones, issues, merge requests, collaborators and commits, then
 * the commit-to-merge-request link pass and the activity ledger repair, and, after the repository phase, the
 * sub-issues and issue dependencies. Each entity has its own sync service; a {@code null} one skips its step.
 * {@link GitLabScopeSync} calls these phases in its order.
 *
 * <p>GitLab's counterpart of {@code GitHubDataSyncService}.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabRepositorySync {

    private static final Logger log = LoggerFactory.getLogger(GitLabRepositorySync.class);

    /** Longer than a proof of readers counts, so any proof that this bound calls current still has to age out. */
    private static final Duration PROOF_AGES_OUT_WITHIN = Duration.ofDays(30);

    private final ActivityLedgerRepair activityLedgerRepair;
    private final SyncTargetProvider syncTargetProvider;
    private final ProjectRepository projects;
    private final ConnectedProjectRepository connected;
    private final GitLabGraphQlClientProvider graphQl;
    private final RepositorySources repositorySources;
    private final GitLabProjectSyncService projectSyncService;
    private final GitLabProjectAdmission admission;
    private final GitLabReadProgress progress;
    private final @Nullable GitLabLabelSyncService labelSync;
    private final @Nullable GitLabMilestoneSyncService milestoneSync;
    private final @Nullable GitLabIssueSyncService issueSync;
    private final @Nullable GitLabMergeRequestSyncService mrSync;
    private final @Nullable ProjectMemberSync memberSync;
    private final @Nullable GitLabCommitSyncService commitSync;
    private final @Nullable GitLabCommitBackfillService commitBackfill;
    private final @Nullable GitLabCommitMergeRequestLinker commitMrLinker;
    private final @Nullable GitLabSubIssueSyncService subIssueSync;
    private final @Nullable GitLabIssueDependencySyncService issueDependencySync;

    public GitLabRepositorySync(
            SyncTargetProvider syncTargetProvider,
            ProjectRepository projects,
            ConnectedProjectRepository connected,
            GitLabGraphQlClientProvider graphQl,
            RepositorySources repositorySources,
            GitLabProjectSyncService projectSyncService,
            ActivityLedgerRepair activityLedgerRepair,
            GitLabProjectAdmission admission,
            GitLabReadProgress progress,
            @Nullable GitLabLabelSyncService labelSync,
            @Nullable GitLabMilestoneSyncService milestoneSync,
            @Nullable GitLabIssueSyncService issueSync,
            @Nullable GitLabMergeRequestSyncService mrSync,
            @Nullable ProjectMemberSync memberSync,
            @Nullable GitLabCommitSyncService commitSync,
            @Nullable GitLabCommitBackfillService commitBackfill,
            @Nullable GitLabCommitMergeRequestLinker commitMrLinker,
            @Nullable GitLabSubIssueSyncService subIssueSync,
            @Nullable GitLabIssueDependencySyncService issueDependencySync) {
        this.syncTargetProvider = syncTargetProvider;
        this.projects = projects;
        this.connected = connected;
        this.graphQl = graphQl;
        this.repositorySources = repositorySources;
        this.projectSyncService = projectSyncService;
        this.activityLedgerRepair = activityLedgerRepair;
        this.admission = admission;
        this.progress = progress;
        this.labelSync = labelSync;
        this.milestoneSync = milestoneSync;
        this.issueSync = issueSync;
        this.mrSync = mrSync;
        this.memberSync = memberSync;
        this.commitSync = commitSync;
        this.commitBackfill = commitBackfill;
        this.commitMrLinker = commitMrLinker;
        this.subIssueSync = subIssueSync;
        this.issueDependencySync = issueDependencySync;
    }

    /**
     * Heals monitors whose {@code name_with_owner} went stale after an upstream rename/transfer.
     * <p>
     * The group-project sync (which runs earlier in the cycle) stores the {@link Project} by GitLab's id, so a
     * renamed project already carries the new path while the connected project still holds the old one, and the two
     * no longer meet. For each sync target this finds the project by GitLab's id and hands the present path to the
     * SPI, which corrects the connected project and refreshes the consumer.
     * Best-effort: a per-target failure never aborts the sync.
     */
    private void reconcileMonitorIdentities(SyncSession session, @Nullable Set<Long> waiting) {
        Long providerId = getGitLabProviderId(session.scopeId());
        if (providerId == null) {
            return;
        }
        for (SyncTarget target : session.syncTargets()) {
            if (waiting != null && !waiting.contains(target.id())) continue;
            try {
                Project repo = projects.findByProviderIdAndNativeId(providerId, target.nativeId())
                        .orElse(null);
                if (repo != null) {
                    syncTargetProvider.reconcileSyncTargetIdentity(
                            target.id(), repo.getNativeId(), repo.getPathWithNamespace());
                }
            } catch (SyncRunLostException lost) {
                throw lost;
            } catch (Exception e) {
                log.debug(
                        "Skipped monitor identity reconcile: syncTargetId={}, error={}",
                        target.id(),
                        e.getClass().getSimpleName());
            }
        }
    }

    /**
     * Syncs the milestones that the groups of the connection hold. The listing of a project does not name them all.
     */
    void syncGroupMilestones(SyncSession session, @Nullable SyncExecutionHandle handle) {
        if (milestoneSync == null) return;

        if (session.accountLogin() == null || session.accountLogin().isBlank()) {
            return;
        }

        try {
            SyncResult result = milestoneSync.syncGroupMilestones(session.scopeId());
            log.info("GitLab group milestone sync: scopeId={}, written={}", session.scopeId(), result.count());
            GitLabSyncReports.warn(
                    handle, result.status(), SyncPhase.ISSUES, "Group milestone sync", session.accountLogin());
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (Exception e) {
            log.error("Failed GitLab group milestone sync: scopeId={}", session.scopeId(), e);
            GitLabSyncReports.warn(
                    handle,
                    SyncResult.Status.ABORTED_ERROR,
                    SyncPhase.ISSUES,
                    "Group milestone sync",
                    session.accountLogin());
        }
    }

    private static final String PROJECT_NEEDS_DISCOVERY = "Project could not be read before discovery.";

    private static void needsDiscovery(Map<Long, String> errors, long id, @Nullable SyncExecutionHandle handle) {
        errors.put(id, PROJECT_NEEDS_DISCOVERY);
        GitLabSyncReports.warn(
                handle, SyncResult.Status.ABORTED_ERROR, SyncPhase.REPOSITORIES, "Project discovery", null);
    }

    private boolean current(GitLabProjectAdmission.ProjectRead read) throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        return admission.current(read);
    }

    List<Project> syncRepositories(
            SyncSession session,
            GitLabSyncReports.Cancellation cancellation,
            Map<Long, String> resourceErrors,
            Map<Long, GitLabProjectAdmission.ProjectRead> reads,
            SyncJobType type,
            @Nullable Set<Long> waiting)
            throws InterruptedException {
        var handle = cancellation.handle();
        // Re-key any monitor whose name_with_owner went stale after an upstream rename/transfer BEFORE
        // the name-keyed join below, so a renamed project re-enters the sync set and its provider inbox filter is
        // rebuilt in the same cycle instead of silently dropping out. The group-project sync has already
        // stored the new path of the project, which it finds by GitLab's id.
        reconcileMonitorIdentities(session, waiting);

        // Include subgroup projects on this connection.
        List<Project> repos = connected.findProjects(session.scopeId(), session.connectionId());

        // Use current monitor identities after reconciliation so each phase can write
        // its per-repo watermark via the SPI without reaching into workspace internals.
        Map<Long, SyncTarget> targetsById =
                syncTargetProvider.getSyncTargetsForScope(session.scopeId(), IntegrationKind.GITLAB).stream()
                        .filter(target -> waiting == null || waiting.contains(target.id()))
                        .collect(Collectors.toMap(SyncTarget::nativeId, target -> target));
        if (waiting != null) {
            var withoutRepository = new HashSet<>(waiting);
            repos = repos.stream()
                    .filter(repo -> targetsById.containsKey(repo.getNativeId()))
                    .toList();
            for (var repo : repos) {
                withoutRepository.remove(Objects.requireNonNull(targetsById.get(repo.getNativeId()))
                        .id());
            }
            if (!cancellation.stopsHere()) {
                withoutRepository.forEach(id -> needsDiscovery(resourceErrors, id, handle));
            }
        }
        if (repos.isEmpty()) {
            log.debug("No repositories to sync for GitLab workspace: scopeId={}", session.scopeId());
            return List.of();
        }

        Instant startedAt = handle == null ? null : handle.startedAt();

        List<Project> availableRepos = new ArrayList<>();
        Map<Long, Long> availableTargetIds = new HashMap<>();
        // Each completed repository's watermark write, held until the link pass that reads the watermark has finished.
        Map<Long, Runnable> heldWatermarks = new LinkedHashMap<>();
        int totalLabels = 0,
                totalMilestones = 0,
                totalIssues = 0,
                totalMRs = 0,
                totalCollaborators = 0,
                totalCommits = 0;
        int reposProcessed = 0;
        int totalRepos = repos.size();
        var providers = admission.providersFor(
                repos.stream().map(Project::getProviderId).collect(Collectors.toSet()));

        for (Project repo : repos) {
            // Cooperative cancel checkpoint between repositories (matches the manual runner): a cancelled
            // job stops before the next repo rather than mid-repository.
            if (cancellation.stopsHere()) {
                log.info(
                        "GitLab scheduled sync cancelled between repositories: scopeId={}, reposProcessed={},"
                                + " reposRemaining={}",
                        session.scopeId(),
                        reposProcessed,
                        totalRepos - reposProcessed);
                break;
            }
            // A credential refused during this run ends it: every remaining repository would repeat the refusal.
            if (!syncTargetProvider.isScopeActiveForSync(session.scopeId(), IntegrationKind.GITLAB)) {
                log.info(
                        "GitLab sync stopped between repositories: reason=scopeNotEligible, scopeId={},"
                                + " reposProcessed={}, reposRemaining={}",
                        session.scopeId(),
                        reposProcessed,
                        totalRepos - reposProcessed);
                break;
            }

            // Look up the sync-target id from the session so each phase can write its
            // per-repo watermark via the SPI. Not all repositories have an entry in the
            // refreshed targets (edge case); without a monitor, do not fetch the row.
            SyncTarget target = targetsById.get(repo.getNativeId());
            if (target == null) continue;
            Long rtmId = target.id();
            graphQl.waitIfRateLimitLow(session.scopeId());
            // After the wait, because the token can be renewed during it.
            var read = admission
                    .capture(session.scopeId(), repo.getId(), providers)
                    .filter(captured -> captured.connection().connectionId() == session.connectionId()
                            && captured.monitorId() == rtmId)
                    .orElse(null);
            if (read == null) {
                if (waiting != null) needsDiscovery(resourceErrors, rtmId, handle);
                continue;
            }
            reads.put(repo.getId(), read);
            // A previous holder of this job finished the repository. Its cross-project links may still be pending.
            Instant fullRead = target.lastFullSyncAt();
            if (startedAt != null && fullRead != null && !fullRead.isBefore(startedAt)) {
                availableRepos.add(repo);
                availableTargetIds.put(repo.getId(), rtmId);
                reposProcessed++;
                continue;
            }
            var deferred = admission.write(
                    read, () -> syncTargetProvider.deferUnavailableRepository(session.scopeId(), rtmId));
            if (deferred.isEmpty()) {
                if (waiting != null) needsDiscovery(resourceErrors, rtmId, handle);
                continue;
            }
            if (deferred.get()) {
                if (waiting != null) needsDiscovery(resourceErrors, rtmId, handle);
                else
                    GitLabSyncReports.warn(
                            handle,
                            SyncResult.Status.ABORTED_ERROR,
                            SyncPhase.REPOSITORIES,
                            "Repository sync",
                            repo.getPathWithNamespace());
                continue;
            }

            // Capture updatedAfter ONCE per repo before any sync phase
            OffsetDateTime updatedAfter = null;
            if (repo.getLastSyncAt() != null) {
                Instant buffered = repo.getLastSyncAt().minus(Duration.ofMinutes(5));
                updatedAfter = buffered.atOffset(ZoneOffset.UTC);
            }

            var metadataRead = syncTargetProvider.beginReadersProof(
                    session.scopeId(), rtmId, read.nativeId(), read.connection().providerId());
            boolean unavailable = syncTargetProvider.isRepositoryUnavailable(session.scopeId(), rtmId);
            try {
                var metadata = projectSyncService.fetchProjectById(session.scopeId(), repo.getNativeId());
                if (!current(read)) continue;
                if (metadata.isEmpty()) {
                    admission.runWrite(read, () -> syncTargetProvider.recordRepositoryLoss(metadataRead));
                    if (unavailable) projectSyncService.recheckPublicAccess(read, metadataRead);
                    GitLabSyncReports.warn(
                            handle,
                            SyncResult.Status.ABORTED_ERROR,
                            SyncPhase.REPOSITORIES,
                            "Repository metadata sync",
                            repo.getPathWithNamespace());
                    continue;
                }
                var refreshed = admission.write(
                        read,
                        () -> projectSyncService
                                .persistProject(
                                        metadata.get(), read.connection().providerId(), metadataRead)
                                .orElse(null));
                if (!current(read)) continue;
                if (refreshed.isEmpty()) {
                    syncTargetProvider.retryUnavailableRepository(session.scopeId(), rtmId);
                    resourceErrors.put(rtmId, "Repository metadata sync failed");
                    GitLabSyncReports.warn(
                            handle,
                            SyncResult.Status.ABORTED_ERROR,
                            SyncPhase.REPOSITORIES,
                            "Repository metadata sync",
                            repo.getPathWithNamespace());
                    continue;
                }
                repo = refreshed.get();
                syncTargetProvider.reconcileSyncTargetIdentity(rtmId, repo.getNativeId(), repo.getPathWithNamespace());
                // A project's visibility does not cover its repository, issues and merge requests, and an internal
                // project has readers that no listing names, so only a private project's proof waits for a listing.
                if (repo.getVisibility() != ProjectVisibility.PRIVATE) {
                    admission.runWrite(
                            read,
                            () -> syncTargetProvider.recordRepositoryReaders(
                                    metadataRead, new ReaderListing.NotListable()));
                }
                availableRepos.add(repo);
                availableTargetIds.put(repo.getId(), rtmId);
            } catch (StaleRepositoryMetadataException e) {
                continue;
            } catch (SyncRunLostException lost) {
                throw lost;
            } catch (Exception e) {
                if (!current(read)) continue;
                if (e instanceof RepositoryNotFoundOnGitProviderException) {
                    admission.runWrite(read, () -> syncTargetProvider.recordRepositoryLoss(metadataRead));
                    if (unavailable) projectSyncService.recheckPublicAccess(read, metadataRead);
                    GitLabSyncReports.warn(
                            handle,
                            SyncResult.Status.ABORTED_ERROR,
                            SyncPhase.REPOSITORIES,
                            "Repository metadata sync",
                            repo.getPathWithNamespace());
                    continue;
                }
                // A refused credential, rate limit, partial response or transport failure is not absence.
                syncTargetProvider.retryUnavailableRepository(session.scopeId(), rtmId);
                resourceErrors.put(rtmId, "Repository metadata sync failed");
                GitLabSyncReports.warn(
                        handle,
                        SyncResult.Status.ABORTED_ERROR,
                        SyncPhase.REPOSITORIES,
                        "Repository metadata sync",
                        repo.getPathWithNamespace());
                continue;
            }

            // Job starts and the proof use the database clock. A fast server must not mark the next job as read.
            Instant passStart = metadataRead.requestedAt();

            String error = null;
            boolean issuesDone = false;
            boolean mrsDone = false;

            // Labels
            if (labelSync != null) {
                try {
                    SyncResult r = labelSync.syncLabels(session.scopeId(), repo, read);
                    if (!current(read)) continue;
                    totalLabels += r.count();
                    if (r.status() != SyncResult.Status.COMPLETED) {
                        if (error == null) {
                            error = "Label sync: " + r.status();
                        }
                        GitLabSyncReports.warn(
                                handle, r.status(), SyncPhase.REPOSITORIES, "Label sync", repo.getPathWithNamespace());
                    }
                    if (rtmId != null && r.isCompleted()) {
                        admission.runWrite(
                                read, () -> syncTargetProvider.updateSyncTimestamp(rtmId, SyncType.LABELS, passStart));
                    }
                } catch (SyncRunLostException lost) {
                    throw lost;
                } catch (Exception e) {
                    if (!current(read)) continue;
                    if (error == null) {
                        error = "Label sync failed (" + e.getClass().getSimpleName() + ")";
                    }
                    log.warn(
                            "Failed label sync: scopeId={}, repo={}",
                            session.scopeId(),
                            repo.getPathWithNamespace(),
                            e);
                    GitLabSyncReports.warn(
                            handle,
                            SyncResult.Status.ABORTED_ERROR,
                            SyncPhase.REPOSITORIES,
                            "Label sync",
                            repo.getPathWithNamespace());
                }
            }

            // The milestones, issues, merge requests and collaborators are listings of their own. Each starts with the
            // token of now, also if the token was renewed during an earlier one. What it proves is written with that
            // token.

            // Milestones
            if (milestoneSync != null) {
                try {
                    var listing = admission.renewed(read);
                    SyncResult r = milestoneSync.syncMilestones(session.scopeId(), repo, listing);
                    if (!current(read)) continue;
                    totalMilestones += r.count();
                    if (r.status() != SyncResult.Status.COMPLETED) {
                        if (error == null) {
                            error = "Milestone sync: " + r.status();
                        }
                        GitLabSyncReports.warn(
                                handle, r.status(), SyncPhase.ISSUES, "Milestone sync", repo.getPathWithNamespace());
                    }
                    if (rtmId != null && r.isCompleted()) {
                        admission.runWrite(
                                listing,
                                () -> syncTargetProvider.updateSyncTimestamp(rtmId, SyncType.MILESTONES, passStart));
                    }
                } catch (SyncRunLostException lost) {
                    throw lost;
                } catch (Exception e) {
                    if (!current(read)) continue;
                    if (error == null) {
                        error = "Milestone sync failed (" + e.getClass().getSimpleName() + ")";
                    }
                    log.warn(
                            "Failed milestone sync: scopeId={}, repo={}",
                            session.scopeId(),
                            repo.getPathWithNamespace(),
                            e);
                    GitLabSyncReports.warn(
                            handle,
                            SyncResult.Status.ABORTED_ERROR,
                            SyncPhase.ISSUES,
                            "Milestone sync",
                            repo.getPathWithNamespace());
                }
            }

            // Each kind resumes its own open window. The repository's watermark moves only when both are read, and
            // never past the start of a window (RecentWindows).
            SyncTarget recent = syncTargetProvider.findSyncTargetById(rtmId).orElse(null);
            RecentWindow issueWindow = recent == null ? null : recent.issueRecentWindow();
            RecentWindow mrWindow = recent == null ? null : recent.pullRequestRecentWindow();
            OffsetDateTime issuesAfter = GitLabWatermarks.updatedAfter(
                    recent == null ? null : recent.lastIssuesSyncedAt(), repo.getLastSyncAt());
            OffsetDateTime mrsAfter = GitLabWatermarks.updatedAfter(
                    recent == null ? null : recent.lastPullRequestsSyncedAt(), repo.getLastSyncAt());
            Instant issueMark = null;
            Instant mrMark = null;

            // Issues
            if (issueSync != null) {
                try {
                    var listing = admission.renewed(read);
                    RecentSyncResult issuePass =
                            issueSync.syncIssues(session.scopeId(), repo, issuesAfter, issueWindow, listing);
                    SyncResult r = issuePass.result();
                    if (!current(read)) continue;
                    totalIssues += r.count();
                    if (error == null && r.status() != SyncResult.Status.COMPLETED) {
                        error = RecentWindows.describe("Issue sync", issuePass);
                    }
                    issueMark = admission
                            .write(
                                    listing,
                                    () -> RecentWindows.record(
                                            syncTargetProvider,
                                            rtmId,
                                            SyncCursorKind.ISSUE,
                                            issueWindow != null
                                                    ? issueWindow
                                                    : syncTargetProvider
                                                            .findSyncTargetById(rtmId)
                                                            .map(SyncTarget::issueRecentWindow)
                                                            .orElse(null),
                                            passStart,
                                            issuePass))
                            .orElse(null);
                    issuesDone = issueMark != null;
                    if (r.status() != SyncResult.Status.COMPLETED) {
                        GitLabSyncReports.warn(
                                handle, r.status(), SyncPhase.ISSUES, "Issue sync", repo.getPathWithNamespace());
                    }
                } catch (SyncRunLostException lost) {
                    throw lost;
                } catch (Exception e) {
                    if (!current(read)) continue;
                    if (error == null) {
                        error = "Issue sync failed (" + e.getClass().getSimpleName() + ")";
                    }
                    log.warn(
                            "Failed issue sync: scopeId={}, repo={}",
                            session.scopeId(),
                            repo.getPathWithNamespace(),
                            e);
                    GitLabSyncReports.warn(
                            handle,
                            SyncResult.Status.ABORTED_ERROR,
                            SyncPhase.ISSUES,
                            "Issue sync",
                            repo.getPathWithNamespace());
                }
            }

            // Merge Requests
            if (mrSync != null) {
                try {
                    var listing = admission.renewed(read);
                    RecentSyncResult mrPass =
                            mrSync.syncMergeRequests(session.scopeId(), repo, mrsAfter, mrWindow, listing);
                    SyncResult r = mrPass.result();
                    if (!current(read)) continue;
                    totalMRs += r.count();
                    if (error == null && r.status() != SyncResult.Status.COMPLETED) {
                        error = RecentWindows.describe("Merge request sync", mrPass);
                    }
                    mrMark = admission
                            .write(
                                    listing,
                                    () -> RecentWindows.record(
                                            syncTargetProvider,
                                            rtmId,
                                            SyncCursorKind.PULL_REQUEST,
                                            mrWindow != null
                                                    ? mrWindow
                                                    : syncTargetProvider
                                                            .findSyncTargetById(rtmId)
                                                            .map(SyncTarget::pullRequestRecentWindow)
                                                            .orElse(null),
                                            passStart,
                                            mrPass))
                            .orElse(null);
                    mrsDone = mrMark != null;
                    if (r.status() != SyncResult.Status.COMPLETED) {
                        GitLabSyncReports.warn(
                                handle,
                                r.status(),
                                SyncPhase.PULL_REQUESTS,
                                "Merge request sync",
                                repo.getPathWithNamespace());
                    }
                } catch (SyncRunLostException lost) {
                    throw lost;
                } catch (Exception e) {
                    if (!current(read)) continue;
                    if (error == null) {
                        error = "Merge request sync failed (" + e.getClass().getSimpleName() + ")";
                    }
                    log.warn("Failed MR sync: scopeId={}, repo={}", session.scopeId(), repo.getPathWithNamespace(), e);
                    GitLabSyncReports.warn(
                            handle,
                            SyncResult.Status.ABORTED_ERROR,
                            SyncPhase.PULL_REQUESTS,
                            "Merge request sync",
                            repo.getPathWithNamespace());
                }
            }

            // Collaborators
            if (memberSync != null) {
                try {
                    var listing = admission.renewed(read);
                    SyncResult r = memberSync.sync(session.scopeId(), repo, listing);
                    if (!current(read)) continue;
                    totalCollaborators += r.count();
                    if (r.status() != SyncResult.Status.COMPLETED) {
                        if (error == null) {
                            error = "Collaborator sync: " + r.status();
                        }
                        GitLabSyncReports.warn(
                                handle,
                                r.status(),
                                SyncPhase.REPOSITORIES,
                                "Collaborator sync",
                                repo.getPathWithNamespace());
                    }
                    if (rtmId != null && r.isCompleted()) {
                        admission.runWrite(
                                listing,
                                () -> syncTargetProvider.updateSyncTimestamp(rtmId, SyncType.COLLABORATORS, passStart));
                    }
                } catch (SyncRunLostException lost) {
                    throw lost;
                } catch (Exception e) {
                    if (!current(read)) continue;
                    if (error == null) {
                        error = "Collaborator sync failed (" + e.getClass().getSimpleName() + ")";
                    }
                    log.warn(
                            "Failed collaborator sync: scopeId={}, repo={}",
                            session.scopeId(),
                            repo.getPathWithNamespace(),
                            e);
                    GitLabSyncReports.warn(
                            handle,
                            SyncResult.Status.ABORTED_ERROR,
                            SyncPhase.REPOSITORIES,
                            "Collaborator sync",
                            repo.getPathWithNamespace());
                }
            }

            // After the collaborators: a removal in the mirror moves every monitor's proof generation on.
            if (repo.getVisibility() == ProjectVisibility.PRIVATE) {
                listReaders(session.scopeId(), rtmId, repo, read);
                if (!current(read)) continue;
            }
            syncFeatureAccess(session.scopeId(), repo, read);
            if (!current(read)) continue;

            // Commits — the JGit backfill provides diff stats and file changes; the REST sync
            // runs only when no backfill bean exists.
            if (commitBackfill != null) {
                try {
                    SyncResult r = commitBackfill.backfillCommits(session.scopeId(), repo, admission.renewed(read));
                    if (!current(read)) continue;
                    totalCommits += r.count();
                    if (r.status() != SyncResult.Status.COMPLETED) {
                        if (error == null) {
                            error = "Commit sync: " + r.status();
                        }
                        GitLabSyncReports.warn(
                                handle,
                                r.status(),
                                SyncPhase.REPOSITORIES,
                                "Commit backfill",
                                repo.getPathWithNamespace());
                    }
                } catch (RepositoryFetchException e) {
                    if (!current(read)) continue;
                    // First, because no later sync gets past a missing access.
                    if (error == null || GitFetchError.needsAttention(e)) {
                        error = GitFetchError.text(
                                e, "GitLab", "the scope \"read_repository\" and the role of the token in the project");
                    }
                    log.warn(
                            "Failed commit fetch: scopeId={}, repo={}",
                            session.scopeId(),
                            repo.getPathWithNamespace(),
                            e);
                    GitLabSyncReports.warn(
                            handle,
                            SyncResult.Status.ABORTED_ERROR,
                            SyncPhase.REPOSITORIES,
                            "Commit backfill",
                            repo.getPathWithNamespace());
                } catch (SyncRunLostException lost) {
                    throw lost;
                } catch (Exception e) {
                    if (!current(read)) continue;
                    if (error == null) {
                        error = "Commit backfill sync failed (" + e.getClass().getSimpleName() + ")";
                    }
                    log.warn(
                            "Failed commit backfill: scopeId={}, repo={}",
                            session.scopeId(),
                            repo.getPathWithNamespace(),
                            e);
                    GitLabSyncReports.warn(
                            handle,
                            SyncResult.Status.ABORTED_ERROR,
                            SyncPhase.REPOSITORIES,
                            "Commit backfill",
                            repo.getPathWithNamespace());
                }
            } else if (commitSync != null) {
                try {
                    SyncResult r = commitSync.syncCommitsForRepository(session.scopeId(), repo, updatedAfter, read);
                    if (!current(read)) continue;
                    totalCommits += r.count();
                    if (r.status() != SyncResult.Status.COMPLETED) {
                        if (error == null) {
                            error = "Commit sync: " + r.status();
                        }
                        GitLabSyncReports.warn(
                                handle, r.status(), SyncPhase.REPOSITORIES, "Commit sync", repo.getPathWithNamespace());
                    }
                } catch (SyncRunLostException lost) {
                    throw lost;
                } catch (Exception e) {
                    if (!current(read)) continue;
                    if (error == null) {
                        error = "Commit sync failed (" + e.getClass().getSimpleName() + ")";
                    }
                    log.warn(
                            "Failed commit sync: scopeId={}, repo={}",
                            session.scopeId(),
                            repo.getPathWithNamespace(),
                            e);
                    GitLabSyncReports.warn(
                            handle,
                            SyncResult.Status.ABORTED_ERROR,
                            SyncPhase.REPOSITORIES,
                            "Commit sync",
                            repo.getPathWithNamespace());
                }
            }

            boolean attempted = labelSync != null
                    || milestoneSync != null
                    || issueSync != null
                    || mrSync != null
                    || memberSync != null
                    || commitBackfill != null
                    || commitSync != null;
            // A repository with no active sync service has not passed a health check.
            boolean allDone =
                    attempted && error == null && (issueSync == null || issuesDone) && (mrSync == null || mrsDone);
            if (allDone) {
                // With the read of the start: the links of commits have no place of their own. A page of them that a
                // renewal refused is then read again.
                Instant completedAt = GitLabWatermarks.earliest(passStart, issueMark, mrMark);
                heldWatermarks.put(
                        repo.getId(),
                        () -> admission.runWrite(read, () -> {
                            projects.updateLastSyncAt(read.repositoryId(), completedAt);
                            syncTargetProvider.updateSyncTimestamp(rtmId, SyncType.FULL_REPOSITORY, completedAt);
                        }));
            }
            if (rtmId != null && attempted) {
                resourceErrors.put(rtmId, error);
            }

            reposProcessed++;
            if (handle != null) {
                handle.progress(
                        reposProcessed,
                        totalRepos,
                        // Just the repository — "N of M" is already the progress bar's own reading
                        // (unitsCompleted/unitsTotal travel on the same record).
                        SyncProgress.ofResource(
                                SyncPhase.REPOSITORIES,
                                "Syncing " + repo.getPathWithNamespace(),
                                repo.getPathWithNamespace(),
                                reposProcessed,
                                totalRepos));
            }
        }

        // Second pass: link commits to MRs. Must run after every repo has finished syncing so
        // a commit whose SHA appears on an MR in a sibling repo can still be linked (the target MR
        // repo may not have synced its MRs when this repo's commits were fetched).
        Set<Long> unlinked = new HashSet<>();
        boolean linkPassDone = commitMrLinker == null;
        if (commitMrLinker != null
                && !cancellation.stopsHere()
                && syncTargetProvider.isScopeActiveForSync(session.scopeId(), IntegrationKind.GITLAB)) {
            linkPassDone = true;
            for (Project repo : availableRepos) {
                var read = reads.get(repo.getId());
                if (read == null || !current(read)) continue;
                // An INITIAL sync links every merge request. A commit stored after its merge request was last read
                // gets its link from this full sweep. Other runs read merge requests updated since the watermark. Then
                // they read those whose commits still need an author.
                OffsetDateTime repoUpdatedAfter = null;
                if (type != SyncJobType.INITIAL && repo.getLastSyncAt() != null) {
                    Instant buffered = repo.getLastSyncAt().minus(Duration.ofMinutes(5));
                    repoUpdatedAfter = buffered.atOffset(ZoneOffset.UTC);
                }
                try {
                    SyncResult result = commitMrLinker.linkCommits(session.scopeId(), repo, repoUpdatedAfter, read);
                    if (result.status() != SyncResult.Status.COMPLETED) unlinked.add(repo.getId());
                    // The next run selects a merge request that this read skips again, without the watermark.
                    if (repoUpdatedAfter != null && result.isCompleted())
                        result = SyncResult.merge(
                                result,
                                commitMrLinker.linkUnlinkedAuthors(session.scopeId(), repo, repoUpdatedAfter, read));
                    if (!current(read)) continue;
                    if (result.status() != SyncResult.Status.COMPLETED) {
                        GitLabSyncReports.warn(
                                handle,
                                result.status(),
                                SyncPhase.REPOSITORIES,
                                "Commit linking",
                                repo.getPathWithNamespace());
                    }
                    Long targetId = availableTargetIds.get(repo.getId());
                    if (targetId != null) {
                        resourceErrors.putIfAbsent(
                                targetId,
                                result.status() == SyncResult.Status.COMPLETED
                                        ? null
                                        : "Commit linking: " + result.status());
                    }
                } catch (SyncRunLostException lost) {
                    throw lost;
                } catch (Exception e) {
                    if (!current(read)) continue;
                    unlinked.add(repo.getId());
                    Long targetId = availableTargetIds.get(repo.getId());
                    if (targetId != null) {
                        resourceErrors.putIfAbsent(
                                targetId,
                                "Commit linking failed (" + e.getClass().getSimpleName() + ")");
                    }
                    log.warn(
                            "Failed commit→MR linking (second pass): scopeId={}, repo={}",
                            session.scopeId(),
                            repo.getPathWithNamespace(),
                            e);
                    GitLabSyncReports.warn(
                            handle,
                            SyncResult.Status.ABORTED_ERROR,
                            SyncPhase.REPOSITORIES,
                            "Commit linking",
                            repo.getPathWithNamespace());
                }
            }
        }

        // A skipped or failed link pass holds the watermark, so the next run reads the same merge requests again.
        if (linkPassDone) {
            heldWatermarks.forEach((repositoryId, write) -> {
                if (!unlinked.contains(repositoryId)) write.run();
            });
        }

        for (Project repo : availableRepos) {
            var read = reads.get(repo.getId());
            if (read == null || !current(read)) continue;
            try {
                admission.runWrite(
                        admission.renewed(read),
                        () -> activityLedgerRepair.reconcileRepository(session.scopeId(), repo.getId()));
            } catch (SyncRunLostException lost) {
                throw lost;
            } catch (RuntimeException e) {
                if (!current(read)) continue;
                log.warn(
                        "Activity ledger repair failed: workspaceId={}, repositoryId={}",
                        session.scopeId(),
                        repo.getId(),
                        e);
                GitLabSyncReports.warn(
                        handle,
                        SyncResult.Status.ABORTED_ERROR,
                        SyncPhase.REPOSITORIES,
                        "Activity repair",
                        repo.getPathWithNamespace());
            }
        }

        log.info(
                "GitLab repo sync complete: scopeId={}, repos={}, labels={}, milestones={}, issues={}, mrs={},"
                        + " collaborators={}, commits={}",
                session.scopeId(),
                repos.size(),
                totalLabels,
                totalMilestones,
                totalIssues,
                totalMRs,
                totalCollaborators,
                totalCommits);
        if (handle != null) {
            long waitingCount = progress.waitingItems(session.scopeId());
            if (waitingCount > 0) {
                handle.reportWarnings(SyncProgress.of(
                        SyncPhase.REPOSITORIES,
                        "GitLab items that the next sync must read again: " + waitingCount + "."));
            }
        }
        return availableRepos;
    }

    /**
     * Lists who reads a private project and records the answer as the monitor's proof. A listing that stops ends no
     * proof that stands: that proof ages out unless a later sync renews it. A refusal ends it at once. The rest of
     * the project's sync goes on.
     */
    private void listReaders(Long scopeId, Long monitorId, Project project, GitLabProjectAdmission.ProjectRead start)
            throws InterruptedException {
        if (memberSync == null) return;
        try {
            var read = admission.renewed(start);
            var readersRead = syncTargetProvider.beginReadersProof(
                    scopeId, monitorId, read.nativeId(), read.connection().providerId());
            ReaderListing listing = memberSync.listReaders(scopeId, project.getPathWithNamespace(), read.nativeId());
            if (listing instanceof ReaderListing.Stopped stopped
                    && !syncTargetProvider.readersListingDue(
                            scopeId, monitorId, Instant.now(), PROOF_AGES_OUT_WITHIN)) {
                log.warn(
                        "Kept the last reader listing: reason={}, scopeId={}, repo={}",
                        stopped.reason(),
                        scopeId,
                        project.getPathWithNamespace());
                return;
            }
            admission.runWrite(read, () -> syncTargetProvider.recordRepositoryReaders(readersRead, listing));
        } catch (InterruptedException | SyncRunLostException stop) {
            throw stop;
        } catch (Exception e) {
            log.warn("Failed reader listing: scopeId={}, repo={}", scopeId, project.getPathWithNamespace(), e);
        }
    }

    /** The rest of the project's sync goes on without it. */
    private void syncFeatureAccess(Long scopeId, Project project, GitLabProjectAdmission.ProjectRead start) {
        try {
            projectSyncService.syncFeatureAccess(scopeId, admission.renewed(start));
        } catch (SyncRunLostException stop) {
            throw stop;
        } catch (RuntimeException e) {
            log.warn("Failed feature access sync: scopeId={}, repo={}", scopeId, project.getPathWithNamespace(), e);
        }
    }

    void syncPostRepo(
            SyncSession session,
            @Nullable SyncExecutionHandle handle,
            Map<Long, String> resourceErrors,
            List<Project> repos,
            Map<Long, GitLabProjectAdmission.ProjectRead> reads)
            throws InterruptedException {
        if (subIssueSync == null && issueDependencySync == null) return;

        int totalSubIssues = 0, totalDeps = 0;

        for (Project repo : repos) {
            var read = reads.get(repo.getId());
            if (read == null || !current(read)) continue;
            long syncTargetId = read.monitorId();
            if (syncTargetProvider.isRepositoryUnavailable(session.scopeId(), syncTargetId)) {
                continue;
            }
            resourceErrors.putIfAbsent(syncTargetId, null);
            if (subIssueSync != null) {
                try {
                    SyncResult r =
                            subIssueSync.syncSubIssuesForRepository(session.scopeId(), repo, admission.renewed(read));
                    if (!current(read)) continue;
                    totalSubIssues += r.count();
                    if (r.status() != SyncResult.Status.COMPLETED) {
                        resourceErrors.putIfAbsent(syncTargetId, "Sub-issue sync: " + r.status());
                        GitLabSyncReports.warn(
                                handle, r.status(), SyncPhase.ISSUES, "Sub-issue sync", repo.getPathWithNamespace());
                    }
                } catch (SyncRunLostException lost) {
                    throw lost;
                } catch (Exception e) {
                    if (!current(read)) continue;
                    resourceErrors.putIfAbsent(
                            syncTargetId,
                            "Sub-issue sync failed (" + e.getClass().getSimpleName() + ")");
                    log.warn(
                            "Failed sub-issue sync: scopeId={}, repo={}",
                            session.scopeId(),
                            repo.getPathWithNamespace(),
                            e);
                    GitLabSyncReports.warn(
                            handle,
                            SyncResult.Status.ABORTED_ERROR,
                            SyncPhase.ISSUES,
                            "Sub-issue sync",
                            repo.getPathWithNamespace());
                }
            }
            if (issueDependencySync != null) {
                try {
                    SyncResult r = issueDependencySync.syncDependenciesForRepository(session.scopeId(), repo, read);
                    if (!current(read)) continue;
                    totalDeps += r.count();
                    if (r.status() != SyncResult.Status.COMPLETED) {
                        resourceErrors.putIfAbsent(syncTargetId, "Dependency sync: " + r.status());
                        GitLabSyncReports.warn(
                                handle,
                                r.status(),
                                SyncPhase.ISSUES,
                                "Issue dependency sync",
                                repo.getPathWithNamespace());
                    }
                } catch (SyncRunLostException lost) {
                    throw lost;
                } catch (Exception e) {
                    if (!current(read)) continue;
                    resourceErrors.putIfAbsent(
                            syncTargetId,
                            "Dependency sync failed (" + e.getClass().getSimpleName() + ")");
                    log.warn(
                            "Failed dependency sync: scopeId={}, repo={}",
                            session.scopeId(),
                            repo.getPathWithNamespace(),
                            e);
                    GitLabSyncReports.warn(
                            handle,
                            SyncResult.Status.ABORTED_ERROR,
                            SyncPhase.ISSUES,
                            "Issue dependency sync",
                            repo.getPathWithNamespace());
                }
            }
        }

        if (totalSubIssues > 0 || totalDeps > 0) {
            log.info(
                    "GitLab post-repo sync: scopeId={}, subIssues={}, dependencies={}",
                    session.scopeId(),
                    totalSubIssues,
                    totalDeps);
        }
    }

    /** The instance the scope's active connection is on; the same group path can exist on another one. */
    private @Nullable Long getGitLabProviderId(Long scopeId) {
        return ScmReadTarget.providerId(repositorySources, scopeId, IntegrationKind.GITLAB)
                .orElse(null);
    }
}
