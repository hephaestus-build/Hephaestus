package de.tum.cit.aet.hephaestus.work.integrations.github.sync;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier.rethrowIfStopped;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubTokenAccounts;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.work.activity.spi.ActivityLedgerRepair;
import de.tum.cit.aet.hephaestus.work.integrations.github.commit.CommitAuthorEnrichmentService;
import de.tum.cit.aet.hephaestus.work.integrations.github.commit.CommitMetadataEnrichmentService;
import de.tum.cit.aet.hephaestus.work.integrations.github.commit.GitHubCommitBackfillService;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier.Category;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.GitHubIssueSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuedependency.GitHubIssueDependencySyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuetype.GitHubIssueTypeSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.label.GitHubLabelSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.milestone.GitHubMilestoneSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.organization.GitHubOrganizationSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.GitHubPullRequestCommitSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.GitHubPullRequestSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.GitHubRepositorySyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.RepositoryIdentityMismatchException;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.collaborator.GitHubCollaboratorSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.collaborator.GitHubCollaboratorSyncService.CollaboratorListing;
import de.tum.cit.aet.hephaestus.work.integrations.github.subissue.GitHubSubIssueSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.team.GitHubTeamSyncService;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.exception.RepositoryNotFoundOnGitProviderException;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.exception.StaleRepositoryMetadataException;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitFetchError;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryFetchException;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter.OrganizationSyncedEvent;
import de.tum.cit.aet.hephaestus.work.spi.RecentRepositoryReads;
import de.tum.cit.aet.hephaestus.work.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReaderListing;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReadersRead;
import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncMetadata;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncType;
import de.tum.cit.aet.hephaestus.work.sync.RecentWindows;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProofReason;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * GraphQL-based data synchronization service.
 *
 * <h2>Purpose</h2>
 * Orchestrates synchronization of all GitHub data using typed GraphQL models.
 * Uses the {@link SyncTargetProvider} SPI to decouple from consuming module entities.
 *
 * <h2>Thread Safety</h2>
 * This class is thread-safe. All methods can be called from multiple threads:
 * <ul>
 *   <li>{@code syncSyncTarget()} is safe for concurrent calls (each operates on independent data)</li>
 *   <li>{@code syncAllRepositories()} synchronizes on scope level (one call per scope)</li>
 * </ul>
 * Note: Underlying sync services must also be thread-safe.
 *
 * <h2>Configuration</h2>
 * <ul>
 *   <li>{@code monitoring.sync-cooldown-in-minutes} - Minimum interval between syncs for the same target</li>
 * </ul>
 *
 * @see SyncTargetProvider
 * @see GitHubScopeSync
 */
@Service
public class GitHubDataSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitHubDataSyncService.class);

    private static final String GITHUB_SERVER_URL = "https://github.com";

    private final ActivityLedgerRepair activityLedgerRepair;
    private final GitHubIssueCommentSyncService commentSyncService;
    private final SyncSchedulerProperties syncSchedulerProperties;

    private final IdentityProviderLookup identityProviders;
    private final SyncTargetProvider syncTargetProvider;
    private final RecentRepositoryReads recentReads;
    private final WorkspaceOrganizationMembershipAdapter organizationMembershipListener;
    private final RepositoryRepository repositoryRepository;

    private final GitHubLabelSyncService labelSyncService;
    private final GitHubMilestoneSyncService milestoneSyncService;
    private final GitHubIssueSyncService issueSyncService;
    private final GitHubIssueDependencySyncService issueDependencySyncService;
    private final GitHubIssueTypeSyncService issueTypeSyncService;
    private final GitHubSubIssueSyncService subIssueSyncService;
    private final GitHubPullRequestSyncService pullRequestSyncService;
    private final GitHubPullRequestCommitSyncService pullRequestCommitSyncService;
    private final GitHubTeamSyncService teamSyncService;
    private final GitHubOrganizationSyncService organizationSyncService;
    private final GitHubRepositorySyncService repositorySyncService;
    private final GitHubCollaboratorSyncService collaboratorSyncService;
    private final GitHubCommitBackfillService commitBackfillService;
    private final CommitAuthorEnrichmentService commitAuthorEnrichmentService;
    private final CommitMetadataEnrichmentService commitMetadataEnrichmentService;
    private final GitHubExceptionClassifier exceptionClassifier;
    private final GitHubTokenAccounts tokenAccounts;
    private final GitHubGraphQlClientProvider graphQlClientProvider;
    private final SourceWrites sourceWrites;

    public GitHubDataSyncService(
            SyncSchedulerProperties syncSchedulerProperties,
            IdentityProviderLookup identityProviders,
            SyncTargetProvider syncTargetProvider,
            RecentRepositoryReads recentReads,
            WorkspaceOrganizationMembershipAdapter organizationMembershipListener,
            RepositoryRepository repositoryRepository,
            GitHubLabelSyncService labelSyncService,
            GitHubMilestoneSyncService milestoneSyncService,
            GitHubIssueSyncService issueSyncService,
            GitHubIssueDependencySyncService issueDependencySyncService,
            GitHubIssueTypeSyncService issueTypeSyncService,
            GitHubSubIssueSyncService subIssueSyncService,
            GitHubPullRequestSyncService pullRequestSyncService,
            GitHubPullRequestCommitSyncService pullRequestCommitSyncService,
            GitHubTeamSyncService teamSyncService,
            GitHubOrganizationSyncService organizationSyncService,
            GitHubRepositorySyncService repositorySyncService,
            GitHubCollaboratorSyncService collaboratorSyncService,
            GitHubCommitBackfillService commitBackfillService,
            CommitAuthorEnrichmentService commitAuthorEnrichmentService,
            CommitMetadataEnrichmentService commitMetadataEnrichmentService,
            GitHubExceptionClassifier exceptionClassifier,
            GitHubTokenAccounts tokenAccounts,
            GitHubGraphQlClientProvider graphQlClientProvider,
            ActivityLedgerRepair activityLedgerRepair,
            GitHubIssueCommentSyncService commentSyncService,
            SourceWrites sourceWrites) {
        this.syncSchedulerProperties = syncSchedulerProperties;
        this.identityProviders = identityProviders;
        this.syncTargetProvider = syncTargetProvider;
        this.recentReads = recentReads;
        this.organizationMembershipListener = organizationMembershipListener;
        this.repositoryRepository = repositoryRepository;
        this.labelSyncService = labelSyncService;
        this.milestoneSyncService = milestoneSyncService;
        this.issueSyncService = issueSyncService;
        this.issueDependencySyncService = issueDependencySyncService;
        this.issueTypeSyncService = issueTypeSyncService;
        this.subIssueSyncService = subIssueSyncService;
        this.pullRequestSyncService = pullRequestSyncService;
        this.pullRequestCommitSyncService = pullRequestCommitSyncService;
        this.teamSyncService = teamSyncService;
        this.organizationSyncService = organizationSyncService;
        this.repositorySyncService = repositorySyncService;
        this.collaboratorSyncService = collaboratorSyncService;
        this.commitBackfillService = commitBackfillService;
        this.commitAuthorEnrichmentService = commitAuthorEnrichmentService;
        this.commitMetadataEnrichmentService = commitMetadataEnrichmentService;
        this.exceptionClassifier = exceptionClassifier;
        this.tokenAccounts = tokenAccounts;
        this.graphQlClientProvider = graphQlClientProvider;
        this.activityLedgerRepair = activityLedgerRepair;
        this.commentSyncService = commentSyncService;
        this.sourceWrites = sourceWrites;
    }

    /** Only the repository whose pass was open has a readers proof for this loss. */
    private void stopRepositoryIfNeeded(Exception failure, ReadersRead readersRead) {
        try {
            rethrowIfStopped(failure);
        } catch (InstallationNotFoundException missing) {
            syncTargetProvider.recordRepositoryLoss(readersRead);
            throw missing;
        } catch (InstallationRefusedException refused) {
            syncTargetProvider.retryUnavailableRepository(
                    readersRead.scopeId(), Objects.requireNonNull(readersRead.syncTargetId()));
            throw refused;
        }
    }

    private Optional<Repository> fetchRepositoryMetadata(SyncTarget target, long providerId, ReadersRead read) {
        if (syncTargetProvider.isRepositoryUnavailable(target.scopeId(), target.id())) {
            return fetchRepositoryMetadataById(providerId, read);
        }
        try {
            return repositorySyncService.syncRepository(
                    read.scopeId(), target.repositoryNameWithOwner(), providerId, read.repositoryNativeId(), read);
        } catch (RepositoryNotFoundOnGitProviderException | RepositoryIdentityMismatchException e) {
            return fetchRepositoryMetadataById(providerId, read);
        }
    }

    private Optional<Repository> fetchRepositoryMetadataById(long providerId, ReadersRead read) {
        String currentName = repositorySyncService.resolveRepositoryNameById(read.scopeId(), read.repositoryNativeId());
        try {
            return repositorySyncService.syncRepository(
                    read.scopeId(), currentName, providerId, read.repositoryNativeId(), read);
        } catch (RepositoryIdentityMismatchException e) {
            // A rename between the two requests is incomplete metadata, not proof of absence.
            return Optional.empty();
        }
    }

    /** As {@link #syncSyncTarget}, and once more when the token of the connection was replaced while it ran. */
    public boolean syncAddedTarget(SyncTarget target) {
        return again(target.scopeId(), () -> syncSyncTarget(target));
    }

    private <T extends @Nullable Object> T again(long scopeId, Supplier<T> step) {
        return sourceWrites.againAfterRenewal(scopeId, IntegrationKind.GITHUB, step);
    }

    /**
     * Syncs a single repository's metadata, issues, PRs, and related data via GraphQL.
     *
     * @return true if the sync succeeded; false if the target was skipped or failed
     */
    public boolean syncSyncTarget(SyncTarget syncTarget) {
        Long scopeId = syncTarget.scopeId();
        String nameWithOwner = syncTarget.repositoryNameWithOwner();
        String safeNameWithOwner = Objects.requireNonNullElse(sanitizeForLog(nameWithOwner), "null");

        if (!syncTargetProvider.isScopeActiveForSync(scopeId, IntegrationKind.GITHUB)) {
            log.debug("Skipped sync: reason=scopeNotActive, scopeId={}, repoName={}", scopeId, safeNameWithOwner);
            return false;
        }

        long providerId = identityProviders
                .findId(IdentityProviderType.GITHUB, GITHUB_SERVER_URL)
                .orElseThrow(() -> new IllegalStateException(
                        "IdentityProvider not found for type=GITHUB, serverUrl=" + GITHUB_SERVER_URL));

        Repository repository = repositoryRepository
                .findByNativeIdAndProviderId(syncTarget.nativeId(), providerId)
                .orElse(null);
        String storedNameWithOwner = repository == null ? null : repository.getNameWithOwner();
        if (repository != null && !Objects.equals(nameWithOwner, storedNameWithOwner)) {
            syncTargetProvider.reconcileSyncTargetIdentity(
                    syncTarget.id(), repository.getNativeId(), storedNameWithOwner);
        }
        if (syncTargetProvider.deferUnavailableRepository(scopeId, syncTarget.id())) {
            return false;
        }
        ReadersRead readersRead =
                syncTargetProvider.beginReadersProof(scopeId, syncTarget.id(), syncTarget.nativeId(), providerId);
        boolean repositoryCreatedDuringSync = false;

        // PAT workspaces start with only a RepositoryToMonitor entry — fetch and create the
        // repository from GitHub on first sync.
        if (repository == null) {
            log.debug(
                    "Repository not found locally, fetching from GitHub: scopeId={}, repoName={}",
                    scopeId,
                    safeNameWithOwner);
            Optional<Repository> syncedRepository;
            try {
                syncedRepository = fetchRepositoryMetadata(syncTarget, providerId, readersRead);
            } catch (StaleRepositoryMetadataException e) {
                return false;
            } catch (ConnectionEndedException | SyncRunLostException e) {
                throw e;
            } catch (RepositoryNotFoundOnGitProviderException e) {
                exceptionClassifier.recordFailure(Category.NOT_FOUND);
                // A takeover must see the warning even though the unavailable monitor no longer waits for a read.
                sourceWrites.writeLocal(() -> {
                    syncTargetProvider.recordRepositoryLoss(readersRead);
                    recentReads.finishRecentRead(
                            syncTarget.id(), readersRead.requestedAt(), "Repository not found or not accessible");
                    return null;
                });
                return false;
            } catch (Exception e) {
                stopRepositoryIfNeeded(e, readersRead);
                if (Thread.currentThread().isInterrupted()) return false;
                exceptionClassifier.recordFailure(e);
                syncTargetProvider.retryUnavailableRepository(scopeId, syncTarget.id());
                recentReads.finishRecentRead(
                        syncTarget.id(), readersRead.requestedAt(), "Repository metadata sync failed");
                return false;
            }
            if (syncedRepository.isEmpty()) {
                if (Thread.currentThread().isInterrupted()) return false;
                syncTargetProvider.retryUnavailableRepository(scopeId, syncTarget.id());
                // Transient failure (auth, transport, rate limit, classification). Leave the
                // RTM in place so the next cycle retries. See ADR-0012.
                log.debug(
                        "Skipped sync (transient): reason=syncReturnedEmpty, scopeId={}, repoName={}",
                        scopeId,
                        safeNameWithOwner);
                recentReads.finishRecentRead(
                        syncTarget.id(), readersRead.requestedAt(), "Repository metadata sync failed");
                return false;
            }
            repository = syncedRepository.get();
            repositoryCreatedDuringSync = true;
        }

        Long repositoryId = repository.getId();

        log.info(
                "Starting repository sync: scopeId={}, repoId={}, repoName={}",
                scopeId,
                repositoryId,
                safeNameWithOwner);

        try {
            if (!repositoryCreatedDuringSync) {
                var syncedRepository = fetchRepositoryMetadata(syncTarget, providerId, readersRead);
                if (syncedRepository.isPresent()) {
                    repository = syncedRepository.get();
                    log.debug("Synced repository metadata: scopeId={}, repoId={}", scopeId, repositoryId);
                } else {
                    if (Thread.currentThread().isInterrupted()) return false;
                    syncTargetProvider.retryUnavailableRepository(scopeId, syncTarget.id());
                    recentReads.finishRecentRead(
                            syncTarget.id(), readersRead.requestedAt(), "Repository metadata sync failed");
                    return false;
                }
            }

            repositoryId = repository.getId();
            syncTargetProvider.reconcileSyncTargetIdentity(
                    syncTarget.id(), repository.getNativeId(), repository.getNameWithOwner());
            // The metadata read stored its answer; a public repository's readers need no listing.
            boolean repositoryPublic = repository.isPublicOnProvider();

            // Backfill commits from local git clone. Uses local git, not the GitHub API, so
            // there is no rate limit concern. The backfill service has its own short-circuit
            // (HEAD SHA == latest known SHA → fast return).
            int commitsBackfilled = -1;
            String commitBackfillError = null;
            String gitAccessError = null;
            try {
                commitsBackfilled = commitBackfillService.backfillCommits(syncTarget, repository, scopeId);
            } catch (ConnectionEndedException | SyncRunLostException e) {
                throw e;
            } catch (RepositoryFetchException e) {
                rethrowIfStopped(e);
                commitBackfillError = GitFetchError.text(e, "GitHub", "the permission \"Contents: read\"");
                if (GitFetchError.needsAttention(e)) gitAccessError = commitBackfillError;
                log.warn("Commit fetch failed: scopeId={}, repoId={}", scopeId, repositoryId, e);
            } catch (RuntimeException e) {
                rethrowIfStopped(e);
                commitBackfillError = "Commit backfill failed (" + e.getClass().getSimpleName() + ")";
                log.warn("Commit backfill failed: scopeId={}, repoId={}", scopeId, repositoryId, e);
            }

            // Do not gate the sub-syncs below on repository.updatedAt — GitHub does not reliably
            // bump it on issue/PR/comment activity, so such a gate cannot see new PRs. Each sub-sync
            // is independently cost-bounded (cooldowns; ~1-point count/latest-update probes).

            // Sync collaborators (with cooldown)
            int collaboratorsCount =
                    syncCollaboratorsIfNeeded(syncTarget, scopeId, repositoryId, repositoryPublic, providerId);

            // Sync labels (with cooldown — labels rarely change)
            int labelsCount = syncLabelsIfNeeded(syncTarget, scopeId, repositoryId);

            // Sync milestones (with cooldown — milestones rarely change)
            int milestonesCount = syncMilestonesIfNeeded(syncTarget, scopeId, repositoryId);

            // Issues and pull requests page newest-first from the buffered watermark. A window with more changes than
            // one run may read stops at the page cap; the next run resumes that window where it stopped instead of
            // reading its newest pages again. The backfill's issue_sync_cursor / pull_request_sync_cursor columns
            // page CREATED_AT and are a different list, so the window keeps its own cursor.
            // Comments are synced inline with issues, and review threads and comments with pull requests.
            // The database dates both the job and this repository read. Comparing server clocks after a
            // restart could skip a repository that the previous job read or repeat one that this job finished.
            Instant passStart = readersRead.requestedAt();
            RecentSyncResult issuePass = issueSyncService.syncForRepository(
                    scopeId,
                    repositoryId,
                    RecentWindows.resumeCursor(syncTarget.issueRecentWindow()),
                    syncTarget.lastIssuesSyncedAt());
            if (Thread.currentThread().isInterrupted()) return false;
            RecentWindows.record(
                    syncTargetProvider,
                    syncTarget.id(),
                    SyncCursorKind.ISSUE,
                    syncTarget.issueRecentWindow(),
                    passStart,
                    issuePass);
            RecentSyncResult prPass = pullRequestSyncService.syncForRepository(
                    scopeId,
                    repositoryId,
                    RecentWindows.resumeCursor(syncTarget.pullRequestRecentWindow()),
                    syncTarget.lastPullRequestsSyncedAt());
            if (Thread.currentThread().isInterrupted()) return false;
            RecentWindows.record(
                    syncTargetProvider,
                    syncTarget.id(),
                    SyncCursorKind.PULL_REQUEST,
                    syncTarget.pullRequestRecentWindow(),
                    passStart,
                    prPass);
            SyncResult issueResult = issuePass.result();
            SyncResult prResult = prPass.result();
            if (prResult.isCompleted()) {
                pullRequestSyncService.rereadPullRequests(scopeId, repository);
                // Before the two enrichments below, which bring the people and the text of each new commit.
                readPullRequestCommits(syncTarget, repository);
            }
            if (!issueResult.isCompleted() || !prResult.isCompleted()) {
                log.info(
                        "Kept a watermark of an incomplete sync: scopeId={}, repoId={}, issueStatus={}, prStatus={}",
                        scopeId,
                        repositoryId,
                        issueResult.status(),
                        prResult.status());
            }

            // Enrich unresolved commit authors via stored emails + GitHub GraphQL API. Runs AFTER
            // collaborator/PR/issue sync so that users imported as a side effect of those syncs are
            // available for email → user_id resolution on the first cycle. Bounded by unique emails,
            // not commit count.
            int commitsEnriched = enrichCommitAuthors(syncTarget, repository, providerId);

            // Enrich commits with multi-author contributor data and associated PR links.
            // Runs AFTER commit author enrichment so that users are already resolved.
            int commitsMetadataEnriched = enrichCommitMetadata(syncTarget, repository);

            log.info(
                    "Completed repository sync: scopeId={}, repoId={}, commitsBackfilled={}, commitsEnriched={},"
                            + " commitsMetadataEnriched={}, collaborators={}, labels={}, milestones={}, issues={}, prs={},"
                            + " issueStatus={}, prStatus={}",
                    scopeId,
                    repositoryId,
                    commitsBackfilled >= 0 ? commitsBackfilled : "skipped",
                    commitsEnriched >= 0 ? commitsEnriched : "skipped",
                    commitsMetadataEnriched >= 0 ? commitsMetadataEnriched : "skipped",
                    collaboratorsCount >= 0 ? collaboratorsCount : "skipped",
                    labelsCount >= 0 ? labelsCount : "skipped",
                    milestonesCount >= 0 ? milestonesCount : "skipped",
                    issueResult.count(),
                    prResult.count(),
                    issueResult.status(),
                    prResult.status());
            // First, because no later sync gets past it.
            String error = gitAccessError;
            if (error == null && issueResult.status() != SyncResult.Status.COMPLETED) {
                error = RecentWindows.describe("Issue sync", issuePass);
            }
            if (error == null && prResult.status() != SyncResult.Status.COMPLETED) {
                error = RecentWindows.describe("Pull request sync", prPass);
            }
            if (error == null && commitsEnriched < 0) {
                error = "Commit author enrichment failed";
            }
            if (error == null && commitsMetadataEnriched < 0) {
                error = "Commit metadata enrichment failed";
            }
            if (error == null) {
                error = commitBackfillError;
            }
            // Comment parents before the ledger: the activity read groups a comment by its stored parent.
            try {
                commentSyncService.repairCanonicalParents(repositoryId);
            } catch (ConnectionEndedException | SyncRunLostException e) {
                throw e;
            } catch (RuntimeException e) {
                log.warn("Comment parent repair failed: workspaceId={}, repositoryId={}", scopeId, repositoryId, e);
                if (error == null) error = "Comment parent repair failed";
            }
            try {
                activityLedgerRepair.reconcileRepository(scopeId, repositoryId);
            } catch (ConnectionEndedException | SyncRunLostException e) {
                throw e;
            } catch (RuntimeException e) {
                log.warn("Activity ledger repair failed: workspaceId={}, repositoryId={}", scopeId, repositoryId, e);
                if (error == null) error = "Activity ledger repair failed";
            }
            if (Thread.currentThread().isInterrupted()) return false;
            recentReads.finishRecentRead(syncTarget.id(), readersRead.requestedAt(), error);
            return error == null;
        } catch (StaleRepositoryMetadataException e) {
            return false;
        } catch (ConnectionEndedException | SyncRunLostException e) {
            // The answer was not stored, so it says nothing about the repository.
            throw e;
        } catch (Exception e) {
            stopRepositoryIfNeeded(e, readersRead);
            if (Thread.currentThread().isInterrupted()) return false;
            ClassificationResult classification = e instanceof RepositoryNotFoundOnGitProviderException
                    ? ClassificationResult.of(Category.NOT_FOUND, "Repository not found or not accessible")
                    : exceptionClassifier.classifyWithDetails(e);
            Category category = classification.category();
            exceptionClassifier.recordFailure(category);

            if (category != Category.NOT_FOUND) {
                syncTargetProvider.retryUnavailableRepository(scopeId, syncTarget.id());
            }
            switch (category) {
                case NOT_FOUND -> {
                    if (e instanceof RepositoryNotFoundOnGitProviderException) {
                        syncTargetProvider.recordRepositoryLoss(readersRead);
                    } else {
                        // A missing child resource is not evidence that its repository is unavailable.
                        syncTargetProvider.retryUnavailableRepository(scopeId, syncTarget.id());
                    }
                }
                case AUTH_ERROR, FORBIDDEN ->
                    log.error(
                            "Repository sync failed - authentication error: scopeId={}, repoId={}, error={}",
                            scopeId,
                            repositoryId,
                            classification.message());
                case RATE_LIMITED -> {
                    log.warn(
                            "Repository sync failed - rate limited: scopeId={}, repoId={}, error={}",
                            scopeId,
                            repositoryId,
                            classification.message());
                    Duration waitTime = classification.suggestedWait();
                    if (waitTime != null
                            && GitHubGraphQlSyncCoordinator.canWaitForThrottle(classification)
                            && !waitTime.isZero()) {
                        log.info(
                                "Pausing sync for rate limit: scopeId={}, waitSeconds={}",
                                scopeId,
                                waitTime.toSeconds());
                        try {
                            Thread.sleep(waitTime.toMillis());
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            return false;
                        }
                    }
                }
                case RETRYABLE, UNAVAILABLE ->
                    log.warn(
                            "Repository sync failed - transient error: scopeId={}, repoId={}, error={}",
                            scopeId,
                            repositoryId,
                            classification.message());
                default ->
                    log.error(
                            "Failed to sync repository: scopeId={}, repoId={}, error={}",
                            scopeId,
                            repositoryId,
                            classification.message(),
                            e);
            }
            recentReads.finishRecentRead(
                    syncTarget.id(), readersRead.requestedAt(), "Repository sync failed: " + category);
            return false;
        }
    }

    /**
     * Syncs all repositories for a scope using GraphQL.
     * <p>
     * This method orchestrates the sync in the correct order:
     * <ol>
     *   <li>Organization + memberships (users must exist first)</li>
     *   <li>Issue types (organization-level, must exist before issues are synced)</li>
     *   <li>Per-repository syncs (creates repository records, syncs issues/PRs)</li>
     *   <li>Teams + team repository permissions (requires repos to exist)</li>
     *   <li>Issue dependencies (requires issues to exist)</li>
     *   <li>Sub-issues (requires issues to exist)</li>
     * </ol>
     *
     * The job checks for cancellation between repositories and while it waits for the rate limit to reset.
     */
    public void syncAllRepositories(Long scopeId, SyncExecutionHandle handle) {
        if (!syncTargetProvider.isScopeActiveForSync(scopeId, IntegrationKind.GITHUB)) {
            log.debug("Skipped scope sync: reason=scopeNotActive, scopeId={}", scopeId);
            return;
        }

        var syncTargets = new ArrayList<>(syncTargetProvider.getSyncTargetsForScope(scopeId, IntegrationKind.GITHUB));
        if (syncTargets.isEmpty()) {
            // DEBUG level: empty sync targets is expected for newly created or PAT workspaces
            // without repositories configured yet. Not an error condition.
            log.debug("Skipped scope sync: reason=noSyncTargets, scopeId={}", scopeId);
            return;
        }

        // Prioritize repos by staleness: never-synced first, then oldest sync timestamp.
        // When rate limit budget runs out mid-sync, the most stale repos have already been handled.
        syncTargets.sort(Comparator.comparing((SyncTarget t) -> {
            Instant issues = t.lastIssuesSyncedAt();
            Instant prs = t.lastPullRequestsSyncedAt();
            if (issues == null || prs == null) {
                return Instant.MIN; // never-synced repos go first
            }
            // Use the older of the two timestamps (the more stale dimension)
            return issues.isBefore(prs) ? issues : prs;
        }));

        log.info("Starting scope sync: scopeId={}, repoCount={}", scopeId, syncTargets.size());

        try {
            syncOrganizationAndMemberships(scopeId);

            // Issue types are organization-level and must exist before issues are synced so they can
            // be linked immediately.
            syncIssueTypes(scopeId);

            int reposProcessed = 0;
            for (SyncTarget target : syncTargets) {
                // Cooperative cancellation is best-effort, checked between repositories.
                if (handle.isCancellationRequested()) {
                    log.info(
                            "Aborting remaining syncs: reason=cancellationRequested, scopeId={}, reposProcessed={},"
                                    + " reposRemaining={}",
                            scopeId,
                            reposProcessed,
                            syncTargets.size() - reposProcessed);
                    handle.reportCancelled();
                    break;
                }
                if (target.readSince(handle.startedAt())) {
                    if (target.recentSyncError() != null) reportIncomplete(target, handle);
                    reposProcessed++;
                    continue;
                }
                // It stops when GitHub suspends the installation or refuses the token, and when an admin suspends the
                // workspace, whichever server learns it.
                if (!syncTargetProvider.isScopeActiveForSync(scopeId, IntegrationKind.GITHUB)) {
                    log.info("Aborting remaining syncs: reason=scopeNotActive, scopeId={}", scopeId);
                    if (syncTargets.stream().skip(reposProcessed).anyMatch(this::shouldSync))
                        reportIncomplete(target, handle);
                    break;
                }
                // Wait for rate limit reset instead of aborting — ensures all repos
                // get their initial sync even when rate limit is exhausted mid-loop.
                // Without this, repos skipped here would have NULL issues_synced_at/
                // pull_requests_synced_at and be ineligible for historical backfill
                // until the next daily cron run.
                if (graphQlClientProvider.isRateLimitCritical(scopeId)) {
                    log.info(
                            "Rate limit critical during initial sync, waiting for reset: scopeId={}, remaining={},"
                                    + " totalRepos={}, reposProcessed={}, reposRemaining={}",
                            scopeId,
                            graphQlClientProvider.getRateLimitRemaining(scopeId),
                            syncTargets.size(),
                            reposProcessed,
                            syncTargets.size() - reposProcessed);
                    try {
                        waitForRateLimitReset(scopeId, handle::isCancellationRequested);
                    } catch (InterruptedException e) {
                        log.info(
                                "Startup sync interrupted while waiting for rate limit: scopeId={}, reposProcessed={},"
                                        + " reposRemaining={}",
                                scopeId,
                                reposProcessed,
                                syncTargets.size() - reposProcessed);
                        handle.reportCancelled();
                        return;
                    }
                    if (handle.isCancellationRequested()) {
                        log.info(
                                "Aborting remaining syncs: reason=cancellationRequestedDuringRateLimitWait,"
                                        + " scopeId={}, reposProcessed={}, reposRemaining={}",
                                scopeId,
                                reposProcessed,
                                syncTargets.size() - reposProcessed);
                        handle.reportCancelled();
                        break;
                    }
                }
                if (shouldSync(target) && !again(scopeId, () -> syncSyncTarget(target))) {
                    if (Thread.interrupted()) {
                        handle.reportCancelled();
                        return;
                    }
                    reportIncomplete(target, handle);
                }
                reposProcessed++;
                handle.progress(
                        reposProcessed,
                        syncTargets.size(),
                        // Just the repository — "N of M" is already the progress bar's own reading
                        // (unitsCompleted/unitsTotal travel on the same record).
                        SyncProgress.ofResource(
                                SyncPhase.REPOSITORIES,
                                "Syncing " + sanitizeForLog(target.repositoryNameWithOwner()),
                                sanitizeForLog(target.repositoryNameWithOwner()),
                                reposProcessed,
                                syncTargets.size()));
            }

            if (handle.stopsHere()) return;

            // Teams sync after repositories exist (team repo permissions need repos to exist).
            syncTeams(scopeId);
            if (Thread.interrupted()) {
                handle.reportCancelled();
                return;
            }

            syncScopeLevelRelationships(scopeId);
            if (Thread.interrupted()) handle.reportCancelled();
        } catch (ConnectionEndedException e) {
            log.info("Stopped scope sync: reason=connectionEnded, scopeId={}", scopeId);
            handle.reportCancelled();
        }
    }

    private static void reportIncomplete(SyncTarget target, SyncExecutionHandle handle) {
        handle.reportWarnings(SyncProgress.ofResource(
                SyncPhase.REPOSITORIES,
                "Repository refresh did not complete.",
                target.repositoryNameWithOwner(),
                null,
                null));
    }

    /**
     * Syncs organization information and memberships for a scope.
     * <p>
     * This must run BEFORE repositories are synced so users exist for later syncs.
     * Teams are synced separately via {@link #syncTeams(Long)} AFTER repositories
     * exist, because team repository permissions need repository records.
     *
     * @param scopeId the scope ID
     */
    private void syncOrganizationAndMemberships(Long scopeId) {
        var source = syncTargetProvider.beginListing(scopeId, IntegrationKind.GITHUB);
        Optional<SyncMetadata> metadataOpt = syncTargetProvider.getSyncMetadata(scopeId, source);
        if (metadataOpt.isEmpty()) {
            log.debug("Skipped organization sync: reason=noMetadata, scopeId={}", scopeId);
            return;
        }

        SyncMetadata metadata = metadataOpt.get();
        String organizationLogin = metadata.organizationLogin();

        if (organizationLogin == null || organizationLogin.isBlank()) {
            log.debug("Skipped organization sync: reason=noOrgLogin, scopeId={}", scopeId);
            return;
        }

        try {
            var synced = again(scopeId, () -> organizationSyncService.syncOrganization(scopeId, organizationLogin));
            if (synced != null) {
                log.debug("Synced organization: scopeId={}", scopeId);
                organizationMembershipListener.onOrganizationMembershipsSynced(new OrganizationSyncedEvent(
                        synced.grant().connection(),
                        synced.organization().getId(),
                        organizationLogin,
                        synced.rosterComplete(),
                        synced.listedUserIds()));
                // Last, so that a failure here loses no member that GitHub listed.
                sourceWrites.writeSettings(
                        synced.grant(),
                        () -> tokenAccounts.recordAccount(
                                scopeId,
                                synced.grant().connection().connectionId(),
                                synced.organization().getNativeId(),
                                synced.organization().getLogin()));
            }
        } catch (Exception e) {
            rethrowIfStopped(e);
            ClassificationResult classification = exceptionClassifier.recordFailure(e);
            switch (classification.category()) {
                case AUTH_ERROR, FORBIDDEN ->
                    log.error(
                            "Organization sync failed - auth error: scopeId={}, error={}",
                            scopeId,
                            classification.message());
                case RATE_LIMITED ->
                    log.warn(
                            "Organization sync failed - rate limited: scopeId={}, error={}",
                            scopeId,
                            classification.message());
                default ->
                    log.error(
                            "Failed to sync organization: scopeId={}, error={}", scopeId, classification.message(), e);
            }
        }
    }

    /**
     * Syncs issue types for a scope from its GitHub organization.
     * <p>
     * This must run AFTER organization is synced (organization must exist) but
     * BEFORE repositories are synced (so issue types exist when issues are processed).
     * Issue types are organization-level entities that issues reference.
     *
     * @param scopeId the scope ID
     */
    private void syncIssueTypes(Long scopeId) {
        try {
            int issueTypesCount = again(scopeId, () -> issueTypeSyncService.syncIssueTypesForScope(scopeId));
            if (issueTypesCount >= 0) {
                log.debug("Synced issue types: scopeId={}, issueTypeCount={}", scopeId, issueTypesCount);
            } else {
                log.debug("Skipped issue types sync: reason=cooldownActive, scopeId={}", scopeId);
            }
        } catch (Exception e) {
            rethrowIfStopped(e);
            ClassificationResult classification = exceptionClassifier.recordFailure(e);
            log.error(
                    "Failed to sync issue types: scopeId={}, category={}, error={}",
                    scopeId,
                    classification.category(),
                    classification.message(),
                    e);
        }
    }

    /**
     * Syncs teams, team memberships, and team repository permissions for a scope.
     * <p>
     * This must run AFTER repositories are synced because team repository
     * permissions require repository records to exist in the database.
     *
     * @param scopeId the scope ID
     */
    private void syncTeams(Long scopeId) {
        var source = syncTargetProvider.beginListing(scopeId, IntegrationKind.GITHUB);
        Optional<SyncMetadata> metadataOpt = syncTargetProvider.getSyncMetadata(scopeId, source);
        if (metadataOpt.isEmpty()) {
            log.debug("Skipped team sync: reason=noMetadata, scopeId={}", scopeId);
            return;
        }

        SyncMetadata metadata = metadataOpt.get();
        String organizationLogin = metadata.organizationLogin();

        if (organizationLogin == null || organizationLogin.isBlank()) {
            log.debug("Skipped team sync: reason=noOrgLogin, scopeId={}", scopeId);
            return;
        }

        try {
            OptionalInt teams =
                    again(scopeId, () -> teamSyncService.syncTeamsForOrganization(scopeId, organizationLogin));
            log.debug("Synced teams: scopeId={}, teams={}", scopeId, teams);
            if (teams.isPresent() && !Thread.currentThread().isInterrupted())
                syncTargetProvider.updateTeamsSyncTimestamp(scopeId, source, Instant.now());
        } catch (Exception e) {
            rethrowIfStopped(e);
            ClassificationResult classification = exceptionClassifier.recordFailure(e);
            switch (classification.category()) {
                case AUTH_ERROR, FORBIDDEN ->
                    log.error("Team sync failed - auth error: scopeId={}, error={}", scopeId, classification.message());
                case RATE_LIMITED ->
                    log.warn(
                            "Team sync failed - rate limited: scopeId={}, error={}", scopeId, classification.message());
                default ->
                    log.error("Failed to sync teams: scopeId={}, error={}", scopeId, classification.message(), e);
            }
        }
    }

    /**
     * Syncs scope-level relationships that require issues and PRs to exist first.
     * <p>
     * This includes:
     * <ul>
     *   <li>Issue dependencies (blocked_by relationships)</li>
     *   <li>Sub-issues (parent-child relationships)</li>
     * </ul>
     * <p>
     * Note: Issue types are synced earlier via {@link #syncIssueTypes(Long)} because
     * they must exist BEFORE issues are synced so issues can link to them.
     * <p>
     * These sync operations have their own cooldown mechanisms.
     *
     * @param scopeId the scope ID
     */
    private void syncScopeLevelRelationships(Long scopeId) {
        // Skip if rate limit is critically low to avoid wasting API calls
        // that will all fail with rate limit errors
        if (graphQlClientProvider.isRateLimitCritical(scopeId)) {
            log.warn(
                    "Skipped scope-level relationship sync: reason=rateLimitCritical, scopeId={}, remaining={}",
                    scopeId,
                    graphQlClientProvider.getRateLimitRemaining(scopeId));
            return;
        }

        try {
            int dependenciesCount = again(scopeId, () -> issueDependencySyncService.syncDependenciesForScope(scopeId));
            if (dependenciesCount >= 0) {
                log.debug("Synced issue dependencies: scopeId={}, dependencyCount={}", scopeId, dependenciesCount);
            } else {
                log.debug("Skipped issue dependencies sync: reason=cooldownActive, scopeId={}", scopeId);
            }
        } catch (Exception e) {
            rethrowIfStopped(e);
            ClassificationResult classification = exceptionClassifier.recordFailure(e);
            log.error(
                    "Failed to sync issue dependencies: scopeId={}, category={}, error={}",
                    scopeId,
                    classification.category(),
                    classification.message(),
                    e);
        }

        try {
            int subIssuesCount = again(scopeId, () -> subIssueSyncService.syncSubIssuesForScope(scopeId));
            if (subIssuesCount >= 0) {
                log.debug("Synced sub-issues: scopeId={}, subIssueCount={}", scopeId, subIssuesCount);
            } else {
                log.debug("Skipped sub-issues sync: reason=cooldownActive, scopeId={}", scopeId);
            }
        } catch (Exception e) {
            rethrowIfStopped(e);
            ClassificationResult classification = exceptionClassifier.recordFailure(e);
            log.error(
                    "Failed to sync sub-issues: scopeId={}, category={}, error={}",
                    scopeId,
                    classification.category(),
                    classification.message(),
                    e);
        }
    }

    /**
     * Lists a repository's collaborators if the mirror's cooldown has expired, or if the monitor's readers wait for a
     * listing. For a private repository the same listing proves the monitor's readers, which are recorded before the
     * shared mirror changes: a removal in the mirror moves every monitor's proof generation on.
     *
     * @param syncTarget the sync target containing cooldown timestamps
     * @param scopeId the scope ID
     * @param repositoryId the mirror repository that this sync's metadata read stored
     * @param repositoryPublic whether this sync's metadata read showed the repository public
     * @param providerId the provider the metadata read asked
     * @return number of collaborators synced, or -1 if skipped due to cooldown
     */
    private int syncCollaboratorsIfNeeded(
            SyncTarget syncTarget, Long scopeId, Long repositoryId, boolean repositoryPublic, long providerId) {
        Instant now = Instant.now();
        Duration cooldown = Duration.ofMinutes(syncSchedulerProperties.cooldownMinutes());
        boolean mirrorDue = syncTarget.lastCollaboratorsSyncedAt() == null
                || syncTarget.lastCollaboratorsSyncedAt().isBefore(now.minus(cooldown));
        // The monitor as committed now, not the snapshot this sync began with: an answer may have narrowed it since.
        boolean readersDue =
                !repositoryPublic && syncTargetProvider.readersListingDue(scopeId, syncTarget.id(), now, cooldown);

        if (!mirrorDue && !readersDue) {
            log.debug(
                    "Skipped collaborator sync: reason=cooldownActive, repoId={}, lastSyncedAt={}",
                    repositoryId,
                    syncTarget.lastCollaboratorsSyncedAt());
            return -1;
        }

        // Captured after the metadata read's answer, with the workspace's credential. A monitor whose identity changed
        // since this snapshot names another repository, so a listing of the old one does not apply to it.
        long repositoryNativeId = syncTarget.nativeId();
        ReadersRead readersRead =
                syncTargetProvider.beginReadersProof(scopeId, syncTarget.id(), repositoryNativeId, providerId);

        var grant = sourceWrites.begin(scopeId, IntegrationKind.GITHUB);
        CollaboratorListing listing;
        try {
            listing = collaboratorSyncService.listCollaborators(scopeId, repositoryId, repositoryNativeId);
        } catch (InstallationNotFoundException | InstallationRefusedException stop) {
            if (readersDue)
                syncTargetProvider.recordRepositoryReaders(
                        readersRead, new ReaderListing.Stopped(ProofReason.LISTING_INCOMPLETE));
            try {
                collaboratorSyncService.clearReadersListing(grant, repositoryId);
            } catch (RuntimeException failure) {
                rethrowIfStopped(failure);
                stop.addSuppressed(failure);
            }
            throw stop;
        }

        if (readersDue) {
            switch (listing.outcome()) {
                case COMPLETE ->
                    syncTargetProvider.recordRepositoryReaders(
                            readersRead,
                            new ReaderListing.Listed(listing.collaborators().stream()
                                    .map(collaborator -> Objects.requireNonNull(
                                            collaborator.user().databaseId()))
                                    .collect(Collectors.toSet())));
                case RATE_LIMITED ->
                    syncTargetProvider.recordRepositoryReaders(
                            readersRead, new ReaderListing.Stopped(ProofReason.RATE_LIMITED));
                case INCOMPLETE ->
                    syncTargetProvider.recordRepositoryReaders(
                            readersRead, new ReaderListing.Stopped(ProofReason.LISTING_INCOMPLETE));
                case NOT_LISTABLE ->
                    syncTargetProvider.recordRepositoryReaders(readersRead, new ReaderListing.NotListable());
                case REPOSITORY_MISSING -> syncTargetProvider.recordRepositoryLoss(readersRead);
            }
        }

        int count = collaboratorSyncService.storeCollaborators(repositoryId, listing);

        if (listing.outcome() == CollaboratorListing.Outcome.COMPLETE
                || listing.outcome() == CollaboratorListing.Outcome.NOT_LISTABLE)
            syncTargetProvider.updateSyncTimestamp(syncTarget.id(), SyncType.COLLABORATORS, Instant.now());

        return count;
    }

    /**
     * Syncs labels for a repository if the cooldown has expired.
     *
     * @param syncTarget   the sync target containing cooldown timestamps
     * @param scopeId      the scope ID
     * @param repositoryId the repository ID
     * @return number of labels synced, or -1 if skipped due to cooldown
     */
    private int syncLabelsIfNeeded(SyncTarget syncTarget, Long scopeId, Long repositoryId) {
        Instant cooldownThreshold = Instant.now().minusSeconds(syncSchedulerProperties.cooldownMinutes() * 60L);
        boolean shouldSync = syncTarget.lastLabelsSyncedAt() == null
                || syncTarget.lastLabelsSyncedAt().isBefore(cooldownThreshold);

        if (!shouldSync) {
            log.debug(
                    "Skipped label sync: reason=cooldownActive, repoId={}, lastSyncedAt={}",
                    repositoryId,
                    syncTarget.lastLabelsSyncedAt());
            return -1;
        }

        int count = labelSyncService.syncLabelsForRepository(scopeId, repositoryId);

        if (!Thread.currentThread().isInterrupted())
            syncTargetProvider.updateSyncTimestamp(syncTarget.id(), SyncType.LABELS, Instant.now());

        return count;
    }

    /**
     * Syncs milestones for a repository if the cooldown has expired.
     *
     * @param syncTarget   the sync target containing cooldown timestamps
     * @param scopeId      the scope ID
     * @param repositoryId the repository ID
     * @return number of milestones synced, or -1 if skipped due to cooldown
     */
    private int syncMilestonesIfNeeded(SyncTarget syncTarget, Long scopeId, Long repositoryId) {
        Instant cooldownThreshold = Instant.now().minusSeconds(syncSchedulerProperties.cooldownMinutes() * 60L);
        boolean shouldSync = syncTarget.lastMilestonesSyncedAt() == null
                || syncTarget.lastMilestonesSyncedAt().isBefore(cooldownThreshold);

        if (!shouldSync) {
            log.debug(
                    "Skipped milestone sync: reason=cooldownActive, repoId={}, lastSyncedAt={}",
                    repositoryId,
                    syncTarget.lastMilestonesSyncedAt());
            return -1;
        }

        int count = milestoneSyncService.syncMilestonesForRepository(scopeId, repositoryId);

        if (!Thread.currentThread().isInterrupted())
            syncTargetProvider.updateSyncTimestamp(syncTarget.id(), SyncType.MILESTONES, Instant.now());

        return count;
    }

    private boolean shouldSync(SyncTarget target) {
        Instant staleThreshold = Instant.now().minusSeconds(syncSchedulerProperties.cooldownMinutes() * 60L);
        boolean issuesStale = target.lastIssuesSyncedAt() == null
                || target.lastIssuesSyncedAt().isBefore(staleThreshold);
        boolean prsStale = target.lastPullRequestsSyncedAt() == null
                || target.lastPullRequestsSyncedAt().isBefore(staleThreshold);
        return target.hasUnfinishedRecentRead() || issuesStale || prsStale;
    }

    /**
     * Enriches unresolved commit authors/committers for a repository.
     * <p>
     * Delegates to {@link CommitAuthorEnrichmentService} with the sync target's scope ID
     * for GraphQL authentication. Catches all exceptions to avoid failing the entire
     * sync if enrichment fails.
     *
     * @param syncTarget the sync target with auth info
     * @param repository the repository entity
     * @param providerId the provider that supplied the repository metadata
     * @return number of commits enriched, or -1 on error
     */
    private int enrichCommitAuthors(SyncTarget syncTarget, Repository repository, long providerId) {
        try {
            return commitAuthorEnrichmentService.enrichCommitAuthors(
                    repository.getId(), repository.getNameWithOwner(), syncTarget.scopeId(), providerId);
        } catch (Exception e) {
            rethrowIfStopped(e);
            log.warn(
                    "Commit author enrichment failed: repoId={}, error={}",
                    repository.getId(),
                    e.getClass().getSimpleName());
            return -1;
        }
    }

    /**
     * Enriches commits with multi-author contributor data and associated PR links.
     * <p>
     * Delegates to {@link CommitMetadataEnrichmentService} with the sync target's scope ID
     * for GraphQL authentication. Catches all exceptions to avoid failing the entire
     * sync if enrichment fails.
     *
     * @param syncTarget the sync target with auth info
     * @param repository the repository entity
     * @return number of commits enriched, or -1 on error
     */
    private int enrichCommitMetadata(SyncTarget syncTarget, Repository repository) {
        try {
            return commitMetadataEnrichmentService.enrichCommitMetadata(
                    repository.getId(), repository.getNameWithOwner(), syncTarget.scopeId());
        } catch (Exception e) {
            rethrowIfStopped(e);
            log.warn(
                    "Commit metadata enrichment failed: repoId={}, error={}",
                    repository.getId(),
                    e.getClass().getSimpleName());
            return -1;
        }
    }

    /** A failure leaves the commits of some pull requests for a later sync, so it is no failure of this one. */
    private void readPullRequestCommits(SyncTarget syncTarget, Repository repository) {
        try {
            pullRequestCommitSyncService.readCommits(
                    syncTarget.scopeId(), repository, syncTarget.lastPullRequestsSyncedAt());
        } catch (RuntimeException e) {
            rethrowIfStopped(e);
            log.warn(
                    "Failed to read the commits of pull requests: repoId={}, error={}",
                    repository.getId(),
                    e.getClass().getSimpleName());
        }
    }

    // Allow a full hour for GitHub to reset the limit and 15 minutes for a delayed reset.
    private static final Duration MAX_RATE_LIMIT_WAIT = Duration.ofMinutes(75);
    private static final Duration MAX_CANCELLABLE_WAIT_SLICE = Duration.ofSeconds(30);

    /** Check for cancellation between waits, even when GitHub gives a reset time far in the future. */
    void waitForRateLimitReset(Long scopeId, BooleanSupplier cancelRequested) throws InterruptedException {
        Instant deadline = Instant.now().plus(MAX_RATE_LIMIT_WAIT);
        while (Instant.now().isBefore(deadline)) {
            if (cancelRequested.getAsBoolean()) {
                log.info(
                        "Rate limit wait cancelled: scopeId={}, remaining={}",
                        scopeId,
                        graphQlClientProvider.getRateLimitRemaining(scopeId));
                return;
            }
            if (!graphQlClientProvider.isRateLimitCritical(scopeId)) {
                log.info(
                        "Rate limit recovered, resuming sync: scopeId={}, remaining={}",
                        scopeId,
                        graphQlClientProvider.getRateLimitRemaining(scopeId));
                return;
            }
            Instant resetAt = graphQlClientProvider.getRateLimitResetAt(scopeId);
            Duration untilReset =
                    resetAt == null ? MAX_CANCELLABLE_WAIT_SLICE : Duration.between(Instant.now(), resetAt);
            Duration sleepFor =
                    untilReset.compareTo(MAX_CANCELLABLE_WAIT_SLICE) > 0 ? MAX_CANCELLABLE_WAIT_SLICE : untilReset;
            if (sleepFor.isNegative() || sleepFor.isZero()) {
                sleepFor = Duration.ofSeconds(1);
            }
            Thread.sleep(sleepFor.toMillis());
        }
        log.warn(
                "Rate limit wait deadline exhausted, proceeding anyway: scopeId={}, remaining={}",
                scopeId,
                graphQlClientProvider.getRateLimitRemaining(scopeId));
    }
}
