package de.tum.cit.aet.hephaestus.work.scm.github.sync;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubTokenAccounts;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.work.activity.spi.ActivityLedgerRepair;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.exception.RepositoryNotFoundOnGitProviderException;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.exception.StaleRepositoryMetadataException;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitFetchError;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryFetchException;
import de.tum.cit.aet.hephaestus.work.scm.github.commit.CommitAuthorEnrichmentService;
import de.tum.cit.aet.hephaestus.work.scm.github.commit.CommitMetadataEnrichmentService;
import de.tum.cit.aet.hephaestus.work.scm.github.commit.GitHubCommitBackfillService;
import de.tum.cit.aet.hephaestus.work.scm.github.common.ExponentialBackoff;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.Category;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.issue.GitHubIssueSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.issuedependency.GitHubIssueDependencySyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.issuetype.GitHubIssueTypeSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.label.GitHubLabelSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.milestone.GitHubMilestoneSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.organization.GitHubOrganizationSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.GitHubPullRequestCommitSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.GitHubPullRequestSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.GitHubRepositorySyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.RepositoryIdentityMismatchException;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.collaborator.GitHubCollaboratorSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.collaborator.GitHubCollaboratorSyncService.CollaboratorListing;
import de.tum.cit.aet.hephaestus.work.scm.github.subissue.GitHubSubIssueSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.sync.exception.SyncInterruptedException;
import de.tum.cit.aet.hephaestus.work.scm.github.sync.exception.SyncRetriesExhaustedException;
import de.tum.cit.aet.hephaestus.work.scm.github.team.GitHubTeamSyncService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter.OrganizationSyncedEvent;
import de.tum.cit.aet.hephaestus.work.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncMetadata;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncPass;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncType;
import de.tum.cit.aet.hephaestus.work.sync.RecentWindows;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProofReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryReadersProvider.ReaderListing;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryReadersProvider.ReadersRead;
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
import org.springframework.transaction.UnexpectedRollbackException;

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
 * @see GitHubDataSyncScheduler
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

        if (!syncTargetProvider.isScopeActiveForSync(scopeId)) {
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
            } catch (ConnectionEndedException e) {
                throw e;
            } catch (RepositoryNotFoundOnGitProviderException e) {
                syncTargetProvider.recordRepositoryLoss(readersRead);
                return false;
            } catch (InstallationNotFoundException e) {
                syncTargetProvider.recordRepositoryLoss(readersRead);
                throw e;
            } catch (Exception e) {
                syncTargetProvider.retryUnavailableRepository(scopeId, syncTarget.id());
                syncTargetProvider.updateSyncError(syncTarget.id(), SyncPass.RECENT, "Repository metadata sync failed");
                return false;
            }
            if (syncedRepository.isEmpty()) {
                syncTargetProvider.retryUnavailableRepository(scopeId, syncTarget.id());
                // Transient failure (auth, transport, rate limit, classification). Leave the
                // RTM in place so the next cycle retries. See ADR-0012.
                log.debug(
                        "Skipped sync (transient): reason=syncReturnedEmpty, scopeId={}, repoName={}",
                        scopeId,
                        safeNameWithOwner);
                syncTargetProvider.updateSyncError(syncTarget.id(), SyncPass.RECENT, "Repository metadata sync failed");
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
                    syncTargetProvider.retryUnavailableRepository(scopeId, syncTarget.id());
                    syncTargetProvider.updateSyncError(
                            syncTarget.id(), SyncPass.RECENT, "Repository metadata sync failed");
                    return false;
                }
            }

            repositoryId = repository.getId();
            syncTargetProvider.reconcileSyncTargetIdentity(
                    syncTarget.id(), repository.getNativeId(), repository.getNameWithOwner());
            // The metadata read stored its answer; a public repository's readers need no listing.
            boolean repositoryPublic = repository.isPublicOnProvider();
            syncTargetProvider.updateSyncTimestamp(syncTarget.id(), SyncType.FULL_REPOSITORY, Instant.now());

            // Backfill commits from local git clone. Uses local git, not the GitHub API, so
            // there is no rate limit concern. The backfill service has its own short-circuit
            // (HEAD SHA == latest known SHA → fast return).
            int commitsBackfilled = -1;
            String commitBackfillError = null;
            String gitAccessError = null;
            try {
                commitsBackfilled = commitBackfillService.backfillCommits(syncTarget, repository, scopeId);
            } catch (ConnectionEndedException e) {
                throw e;
            } catch (RepositoryFetchException e) {
                commitBackfillError = GitFetchError.text(e, "GitHub", "the permission \"Contents: read\"");
                if (GitFetchError.needsAttention(e)) gitAccessError = commitBackfillError;
                log.warn("Commit fetch failed: scopeId={}, repoId={}", scopeId, repositoryId, e);
            } catch (RuntimeException e) {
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
            Instant passStart = Instant.now();
            RecentSyncResult issuePass = issueSyncService.syncForRepository(
                    scopeId,
                    repositoryId,
                    RecentWindows.resumeCursor(syncTarget.issueRecentWindow()),
                    syncTarget.lastIssuesSyncedAt());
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
                pullRequestSyncService.readUnknownCounts(scopeId, repository);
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
            } catch (RuntimeException e) {
                log.warn("Comment parent repair failed: workspaceId={}, repositoryId={}", scopeId, repositoryId, e);
                if (error == null) error = "Comment parent repair failed";
            }
            try {
                activityLedgerRepair.reconcileRepository(scopeId, repositoryId);
            } catch (RuntimeException e) {
                log.warn("Activity ledger repair failed: workspaceId={}, repositoryId={}", scopeId, repositoryId, e);
                if (error == null) error = "Activity ledger repair failed";
            }
            syncTargetProvider.updateSyncError(syncTarget.id(), SyncPass.RECENT, error);
            return error == null;
        } catch (StaleRepositoryMetadataException e) {
            return false;
        } catch (ConnectionEndedException e) {
            // The answer was not stored, so it says nothing about the repository.
            throw e;
        } catch (InstallationNotFoundException e) {
            syncTargetProvider.recordRepositoryLoss(readersRead);
            throw e;
        } catch (Exception e) {
            ClassificationResult classification = e instanceof RepositoryNotFoundOnGitProviderException
                    ? ClassificationResult.of(Category.NOT_FOUND, "Repository not found or not accessible")
                    : exceptionClassifier.classifyWithDetails(e);
            Category category = classification.category();

            syncTargetProvider.updateSyncError(syncTarget.id(), SyncPass.RECENT, "Repository sync failed: " + category);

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
                            SyncInterruptedException interrupted =
                                    new SyncInterruptedException("Sync interrupted while waiting for rate limit", ie);
                            interrupted.addSuppressed(e);
                            throw interrupted;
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
     * @param scopeId the scope ID
     */
    public void syncAllRepositories(Long scopeId) {
        syncAllRepositories(scopeId, null);
    }

    /**
     * Same as {@link #syncAllRepositories(Long)}, additionally threading a {@link SyncExecutionHandle} for
     * tracked sync jobs: cooperative
     * cancellation is checked between repositories (and inside the rate-limit wait, in bounded
     * slices — see {@link #waitForRateLimitReset(Long, BooleanSupplier)}), and coarse
     * repos-done/repos-total progress is reported after each repository.
     *
     * @param scopeId the scope ID
     * @param handle  the tracked sync job's execution handle, or {@code null} for untracked callers
     */
    public void syncAllRepositories(Long scopeId, @Nullable SyncExecutionHandle handle) {
        if (!syncTargetProvider.isScopeActiveForSync(scopeId)) {
            log.debug("Skipped scope sync: reason=scopeNotActive, scopeId={}", scopeId);
            return;
        }

        var syncTargets = new ArrayList<>(syncTargetProvider.getSyncTargetsForScope(scopeId));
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
                if (handle != null && handle.isCancellationRequested()) {
                    log.info(
                            "Aborting remaining syncs: reason=cancellationRequested, scopeId={}, reposProcessed={},"
                                    + " reposRemaining={}",
                            scopeId,
                            reposProcessed,
                            syncTargets.size() - reposProcessed);
                    handle.reportCancelled();
                    break;
                }
                // The workspace pauses when GitHub suspends the installation, whichever server gets the event. It also
                // pauses when an admin suspends it or GitHub refuses its token.
                if (!syncTargetProvider.isScopeActiveForSync(scopeId)) {
                    log.info("Aborting remaining syncs: reason=scopeNotActive, scopeId={}", scopeId);
                    // The most stale repository comes first, so if this one is not due, no later one is.
                    if (shouldSync(target)) reportIncomplete(target, handle);
                    break;
                }
                // Wait for rate limit reset instead of aborting — ensures all repos
                // get their initial sync even when rate limit is exhausted mid-loop.
                // Without this, repos skipped here would have NULL issues_synced_at/
                // pull_requests_synced_at and be ineligible for historical backfill
                // until the next daily cron run.
                if (graphQlClientProvider.isRateLimitCritical(scopeId)) {
                    log.info(
                            "Rate limit critical during startup sync, waiting for reset: scopeId={}, remaining={},"
                                    + " totalRepos={}, reposProcessed={}, reposRemaining={}",
                            scopeId,
                            graphQlClientProvider.getRateLimitRemaining(scopeId),
                            syncTargets.size(),
                            reposProcessed,
                            syncTargets.size() - reposProcessed);
                    try {
                        waitForRateLimitReset(scopeId, handle == null ? null : handle::isCancellationRequested);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        log.info(
                                "Startup sync interrupted while waiting for rate limit: scopeId={}, reposProcessed={},"
                                        + " reposRemaining={}",
                                scopeId,
                                reposProcessed,
                                syncTargets.size() - reposProcessed);
                        break;
                    }
                    if (handle != null && handle.isCancellationRequested()) {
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
                if (shouldSync(target)) {
                    if (!again(scopeId, () -> syncSyncTarget(target))) reportIncomplete(target, handle);
                }
                reposProcessed++;
                if (handle != null) {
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
            }

            // Teams sync after repositories exist (team repo permissions need repos to exist).
            syncTeams(scopeId);

            syncScopeLevelRelationships(scopeId);
        } catch (InstallationNotFoundException e) {
            log.warn(
                    "Aborting scope sync: reason=installationDeleted, scopeId={}, installationId={}",
                    scopeId,
                    e.getInstallationId());
        } catch (ConnectionEndedException e) {
            log.info("Stopped scope sync: reason=connectionEnded, scopeId={}", scopeId);
            if (handle != null) handle.reportCancelled();
        }
    }

    private static void reportIncomplete(SyncTarget target, @Nullable SyncExecutionHandle handle) {
        if (handle == null) return;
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
        Optional<SyncMetadata> metadataOpt = syncTargetProvider.getSyncMetadata(scopeId);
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
                        synced.organization().getId(),
                        organizationLogin,
                        synced.rosterComplete(),
                        synced.listedUserIds()));
                syncTargetProvider.updateUsersSyncTimestamp(scopeId, Instant.now());
                // Last, so that a failure here loses no member that GitHub listed.
                tokenAccounts.recordAccount(scopeId, synced.organization().getNativeId());
            }
        } catch (InstallationNotFoundException | ConnectionEndedException e) {
            throw e;
        } catch (Exception e) {
            ClassificationResult classification = exceptionClassifier.classifyWithDetails(e);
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
            // Wrapped with retry: a deadlock rolls back the sync's write transaction, and only a fresh
            // invocation can write again.
            int issueTypesCount = retryOnTransientFailure(
                    () -> again(scopeId, () -> issueTypeSyncService.syncIssueTypesForScope(scopeId)),
                    "issue type sync for scopeId=" + scopeId);
            if (issueTypesCount >= 0) {
                log.debug("Synced issue types: scopeId={}, issueTypeCount={}", scopeId, issueTypesCount);
            } else {
                log.debug("Skipped issue types sync: reason=cooldownActive, scopeId={}", scopeId);
            }
        } catch (InstallationNotFoundException | ConnectionEndedException e) {
            throw e;
        } catch (Exception e) {
            ClassificationResult classification = exceptionClassifier.classifyWithDetails(e);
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
        Optional<SyncMetadata> metadataOpt = syncTargetProvider.getSyncMetadata(scopeId);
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
            OptionalInt teams = retryOnTransientFailure(
                    () -> again(scopeId, () -> teamSyncService.syncTeamsForOrganization(scopeId, organizationLogin)),
                    "team sync for scopeId=" + scopeId);
            log.debug("Synced teams: scopeId={}, teams={}", scopeId, teams);
            if (teams.isPresent()) syncTargetProvider.updateTeamsSyncTimestamp(scopeId, Instant.now());
        } catch (InstallationNotFoundException | ConnectionEndedException e) {
            throw e;
        } catch (Exception e) {
            ClassificationResult classification = exceptionClassifier.classifyWithDetails(e);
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
        } catch (InstallationNotFoundException | ConnectionEndedException e) {
            throw e;
        } catch (Exception e) {
            ClassificationResult classification = exceptionClassifier.classifyWithDetails(e);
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
        } catch (InstallationNotFoundException | ConnectionEndedException e) {
            throw e;
        } catch (Exception e) {
            ClassificationResult classification = exceptionClassifier.classifyWithDetails(e);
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

        CollaboratorListing listing =
                collaboratorSyncService.listCollaborators(scopeId, repositoryId, repositoryNativeId);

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

        int count = retryOnTransientFailure(
                () -> collaboratorSyncService.storeCollaborators(repositoryId, listing),
                "collaborator sync for repoId=" + repositoryId);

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

        int count = retryOnTransientFailure(
                () -> labelSyncService.syncLabelsForRepository(scopeId, repositoryId),
                "label sync for repoId=" + repositoryId);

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

        int count = retryOnTransientFailure(
                () -> milestoneSyncService.syncMilestonesForRepository(scopeId, repositoryId),
                "milestone sync for repoId=" + repositoryId);

        syncTargetProvider.updateSyncTimestamp(syncTarget.id(), SyncType.MILESTONES, Instant.now());

        return count;
    }

    private boolean shouldSync(SyncTarget target) {
        Instant staleThreshold = Instant.now().minusSeconds(syncSchedulerProperties.cooldownMinutes() * 60L);
        boolean issuesStale = target.lastIssuesSyncedAt() == null
                || target.lastIssuesSyncedAt().isBefore(staleThreshold);
        boolean prsStale = target.lastPullRequestsSyncedAt() == null
                || target.lastPullRequestsSyncedAt().isBefore(staleThreshold);
        return issuesStale || prsStale;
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
                    repository.getId(), repository.getNameWithOwner(), syncTarget.scopeId(), providerId, repository);
        } catch (ConnectionEndedException e) {
            throw e;
        } catch (Exception e) {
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
        } catch (ConnectionEndedException e) {
            throw e;
        } catch (Exception e) {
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
        } catch (ConnectionEndedException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn(
                    "Failed to read the commits of pull requests: repoId={}, error={}",
                    repository.getId(),
                    e.getClass().getSimpleName());
        }
    }

    /**
     * Maximum number of retry attempts for transient failures (e.g. deadlocks).
     * Retries happen at the caller level so each attempt starts a new transaction.
     */
    private static final int TRANSIENT_RETRY_MAX_ATTEMPTS = 3;

    /**
     * Retries a sync operation on transient database failures such as deadlocks.
     * <p>
     * The wrapped syncs ask GitHub with no transaction open and write in a transaction of their
     * own. When a deadlock hits that write, PostgreSQL kills the deadlock victim and the
     * transaction rolls back; it cannot be salvaged from inside. This method retries the whole
     * sync from the <em>caller</em> level, so each attempt writes in a fresh transaction.
     * <p>
     * Non-transient exceptions (auth errors, not-found, etc.) are NOT retried and propagate
     * immediately.
     *
     * @param operation   the sync operation to execute (must be a call through a Spring proxy)
     * @param description human-readable label for logging (e.g. "collaborator sync")
     * @return the result of the operation
     * @throws InstallationNotFoundException if the installation is not found (propagated immediately)
     * @throws RuntimeException if all retry attempts are exhausted or a non-retryable error occurs
     */
    private <T> T retryOnTransientFailure(Supplier<T> operation, String description) {
        Exception lastException = null;
        for (int attempt = 0; attempt < TRANSIENT_RETRY_MAX_ATTEMPTS; attempt++) {
            try {
                return operation.get();
            } catch (InstallationNotFoundException | ConnectionEndedException e) {
                // Never retry auth/installation errors
                throw e;
            } catch (Exception e) {
                // Determine if this failure is retryable.
                // UnexpectedRollbackException deserves special treatment: when a deadlock
                // (or any other transient DB error) occurs inside a nested @Transactional call,
                // Spring marks the sync's write transaction rollback-only and its commit throws
                // this exception. The original cause is consumed by the transaction manager, so
                // the classifier cannot find the deadlock in the cause chain. The wrapped syncs
                // write only to the database, so it always means a poisoned write transaction
                // that should be retried with a fresh one.
                boolean retryable;
                String errorDetail;
                if (e instanceof UnexpectedRollbackException) {
                    retryable = true;
                    errorDetail = "Transaction rolled back (likely deadlock): "
                            + e.getClass().getSimpleName();
                } else {
                    ClassificationResult classification = exceptionClassifier.classifyWithDetails(e);
                    retryable = classification.category() == Category.RETRYABLE;
                    errorDetail = classification.message();
                }

                if (!retryable) {
                    // Non-transient error — don't retry, propagate immediately
                    throw e;
                }
                lastException = e;
                if (attempt + 1 < TRANSIENT_RETRY_MAX_ATTEMPTS) {
                    log.warn(
                            "Transient failure in {}, retrying: attempt={}/{}, error={}",
                            description,
                            attempt + 1,
                            TRANSIENT_RETRY_MAX_ATTEMPTS,
                            errorDetail);
                    try {
                        ExponentialBackoff.sleep(attempt);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        SyncInterruptedException interrupted =
                                new SyncInterruptedException("Interrupted while retrying " + description, ie);
                        interrupted.addSuppressed(e);
                        throw interrupted;
                    }
                } else {
                    log.error(
                            "Transient failure in {} after all retries exhausted: attempts={}, error={}",
                            description,
                            TRANSIENT_RETRY_MAX_ATTEMPTS,
                            errorDetail);
                }
            }
        }
        // All retries exhausted — throw the last exception so the outer catch can classify it
        throw new SyncRetriesExhaustedException(
                "All " + TRANSIENT_RETRY_MAX_ATTEMPTS + " retries exhausted for " + description,
                Objects.requireNonNull(lastException));
    }

    /**
     * Maximum number of rate limit wait cycles before giving up.
     * At ~5 minutes per cycle, this allows up to ~75 minutes of waiting (enough for
     * one full GitHub rate limit window of 60 minutes plus buffer).
     */
    private static final int MAX_RATE_LIMIT_WAIT_CYCLES = 15;

    /**
     * Waits for the rate limit to reset before continuing sync.
     * <p>
     * Uses {@link GitHubGraphQlClientProvider#waitIfRateLimitLow(Long)} which blocks until the reset
     * time passes. If the rate limit is still critical after waiting (e.g. due to
     * clock skew or stale cached values), retries up to {@link #MAX_RATE_LIMIT_WAIT_CYCLES}
     * times before giving up.
     * <p>
     * Package-visible so {@link GitHubScopeSync} can also use it.
     *
     * @param scopeId the scope to wait for
     * @throws InterruptedException if the thread is interrupted while waiting
     */
    void waitForRateLimitReset(Long scopeId) throws InterruptedException {
        waitForRateLimitReset(scopeId, null);
    }

    /**
     * Maximum single sleep slice when a cancellation source is supplied, so a manual "Stop" request
     * is observed within seconds instead of after {@link GitHubGraphQlClientProvider}'s own up-to-5-minute
     * blocking wait.
     */
    private static final Duration MAX_CANCELLABLE_WAIT_SLICE = Duration.ofSeconds(30);

    /**
     * Same as {@link #waitForRateLimitReset(Long)}, additionally polling {@code cancelRequested}
     * between sleep slices of at most {@link #MAX_CANCELLABLE_WAIT_SLICE} instead of delegating the
     * whole wait to {@link GitHubGraphQlClientProvider#waitIfRateLimitLow}, whose single call can block up to 5
     * minutes. Behavior for {@code cancelRequested == null} is unchanged (existing scheduler/startup
     * callers).
     *
     * @param scopeId         the scope to wait for
     * @param cancelRequested polled between slices; {@code null} preserves the original
     *                        non-cancellable behavior
     * @throws InterruptedException if the thread is interrupted while waiting
     */
    void waitForRateLimitReset(Long scopeId, @Nullable BooleanSupplier cancelRequested) throws InterruptedException {
        if (cancelRequested == null) {
            for (int cycle = 0; cycle < MAX_RATE_LIMIT_WAIT_CYCLES; cycle++) {
                graphQlClientProvider.waitIfRateLimitLow(scopeId);
                if (!graphQlClientProvider.isRateLimitCritical(scopeId)) {
                    log.info(
                            "Rate limit recovered, resuming sync: scopeId={}, remaining={}, waitCycles={}",
                            scopeId,
                            graphQlClientProvider.getRateLimitRemaining(scopeId),
                            cycle + 1);
                    return;
                }
                // Still critical — wait a bit and retry (handles edge cases like
                // clock skew or API returning lower-than-expected remaining)
                log.debug(
                        "Rate limit still critical after wait, retrying: scopeId={}, remaining={}, cycle={}/{}",
                        scopeId,
                        graphQlClientProvider.getRateLimitRemaining(scopeId),
                        cycle + 1,
                        MAX_RATE_LIMIT_WAIT_CYCLES);
            }
            log.warn(
                    "Rate limit wait cycles exhausted, proceeding anyway: scopeId={}, remaining={}, maxCycles={}",
                    scopeId,
                    graphQlClientProvider.getRateLimitRemaining(scopeId),
                    MAX_RATE_LIMIT_WAIT_CYCLES);
            return;
        }

        // Cancellable path: mirror the same total budget (cycles * tracker's max wait) as the
        // non-cancellable path, but in bounded slices so a cancel request lands within seconds.
        Instant deadline = Instant.now().plus(Duration.ofMinutes(5).multipliedBy(MAX_RATE_LIMIT_WAIT_CYCLES));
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
