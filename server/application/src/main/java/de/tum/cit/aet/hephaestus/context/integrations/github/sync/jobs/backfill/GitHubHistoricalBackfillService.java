package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.backfill;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier.rethrowIfStopped;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncConstants.DEFAULT_PAGE_SIZE;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncConstants.adaptPageSize;
import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncPass;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTarget;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlErrorUtils;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssueConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssuePages;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestPages;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.GitHubPullRequestReviewSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.ReviewRead;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.GitHubPullRequestReviewCommentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.sync.HistoricalBackfill;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailures;
import java.io.Serial;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.Order;
import org.springframework.data.domain.Limit;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service for backfilling historical GitHub data that predates the initial sync window.
 *
 * <h2>Problem Statement</h2>
 * When a repository is first synced, only issues/PRs from the last N days (configured via
 * {@code hephaestus.sync.timeframe-days}) are fetched. Historical data before that window
 * is NOT synced. This service fills that gap.
 *
 * <h2>Strategy: CREATED_AT DESC (Newest First)</h2>
 * <p>We use {@code orderBy: CREATED_AT, direction: DESC} which provides:
 * <ul>
 *   <li><b>Most relevant first</b>: Recent issues/PRs are synced before older ones</li>
 *   <li><b>Stable ordering</b>: Creation time doesn't change, so pagination is deterministic</li>
 *   <li><b>Clear progress</b>: highWaterMark = highest number, checkpoint counts down to #1</li>
 *   <li><b>Incremental sync handles new items</b>: Items created during backfill are caught by regular sync</li>
 * </ul>
 *
 * <h2>State Tracking</h2>
 * <ul>
 *   <li>{@code backfillHighWaterMark} - Highest issue/PR number (set on first batch)</li>
 *   <li>{@code backfillCheckpoint} - Lowest number synced so far (counts down to 1, 0 = complete)</li>
 *   <li>{@code backfillLastRunAt} - Timestamp for cooldown tracking</li>
 *   <li>{@code issueSyncCursor} / {@code pullRequestSyncCursor} - GraphQL pagination cursors</li>
 * </ul>
 *
 * <h2>Rate Limiting</h2>
 * <p>Backfill is opportunistic and respects rate limits:
 * <ul>
 *   <li>Pauses when remaining API points drop below {@code backfill.rateLimitThreshold}</li>
 *   <li>Processes one batch per repository per cycle</li>
 *   <li>Cycles run frequently (default: every 60 seconds) - rate limit is the throttle</li>
 * </ul>
 *
 * @see SyncSchedulerProperties.BackfillProperties
 */
@Slf4j
@Service
@Order(1)
public class GitHubHistoricalBackfillService implements HistoricalBackfill {

    /** GraphQL query document name for historical issue sync (CREATED_AT DESC). */
    private static final String ISSUES_HISTORICAL_QUERY = "GetRepositoryIssuesHistorical";

    /** GraphQL query document name for historical PR sync (CREATED_AT DESC). */
    private static final String PRS_HISTORICAL_QUERY = "GetRepositoryPullRequestsHistorical";

    /**
     * How long a repository is left alone after a failed batch or another transient failure, so that GitHub can recover.
     */
    private static final Duration COOLDOWN_AFTER_TRANSIENT_FAILURE = Duration.ofMinutes(5);

    /**
     * Maximum consecutive failures before entering extended cooldown.
     * After this many failures, the repository enters a longer cooldown period.
     */
    private static final int MAX_CONSECUTIVE_FAILURES = 3;

    /**
     * Extended cooldown period after max consecutive failures.
     */
    private static final Duration EXTENDED_COOLDOWN = Duration.ofMinutes(15);

    /**
     * Tracks repository cooldown state to prevent hammering failing endpoints.
     * Key: syncTargetId, Value: Instant when cooldown expires
     */
    private final Map<Long, Instant> repositoryCooldowns = new ConcurrentHashMap<>();

    /**
     * Tracks consecutive failure count per repository for escalating cooldowns.
     * Key: syncTargetId, Value: consecutive failure count
     */
    private final Map<Long, Integer> consecutiveFailures = new ConcurrentHashMap<>();

    // The local phase starts after the last provider page. Its marker is outside GitHub's base64 alphabet.
    private static final String DISCUSSIONS = "local:discussions";

    private final SyncTargetProvider syncTargetProvider;
    private final SyncSchedulerProperties syncSchedulerProperties;
    private final GitHubSyncProperties syncProperties;
    private final GitHubGraphQlClientProvider graphQlClientProvider;
    private final GitHubIssuePages issuePages;
    private final GitHubPullRequestPages pullRequestPages;
    private final GitHubPullRequestReviewSyncService reviewSyncService;
    private final GitHubPullRequestReviewCommentSyncService reviewCommentSyncService;
    private final GitHubIssueCommentSyncService issueCommentSyncService;
    private final PullRequestRepository pullRequestRepository;
    private final RepositoryRepository repositoryRepository;
    private final GitHubBackfillRepair backfillRepair;
    private final SourceWrites sourceWrites;
    private final Executor monitoringExecutor;

    public GitHubHistoricalBackfillService(
            SyncTargetProvider syncTargetProvider,
            SyncSchedulerProperties syncSchedulerProperties,
            GitHubSyncProperties syncProperties,
            GitHubGraphQlClientProvider graphQlClientProvider,
            GitHubIssuePages issuePages,
            GitHubPullRequestPages pullRequestPages,
            GitHubPullRequestReviewSyncService reviewSyncService,
            GitHubPullRequestReviewCommentSyncService reviewCommentSyncService,
            GitHubIssueCommentSyncService issueCommentSyncService,
            PullRequestRepository pullRequestRepository,
            RepositoryRepository repositoryRepository,
            SourceWrites sourceWrites,
            @Qualifier("monitoringExecutor") Executor monitoringExecutor,
            GitHubBackfillRepair backfillRepair) {
        this.syncTargetProvider = syncTargetProvider;
        this.syncSchedulerProperties = syncSchedulerProperties;
        this.syncProperties = syncProperties;
        this.graphQlClientProvider = graphQlClientProvider;
        this.issuePages = issuePages;
        this.pullRequestPages = pullRequestPages;
        this.reviewSyncService = reviewSyncService;
        this.reviewCommentSyncService = reviewCommentSyncService;
        this.issueCommentSyncService = issueCommentSyncService;
        this.pullRequestRepository = pullRequestRepository;
        this.repositoryRepository = repositoryRepository;
        this.sourceWrites = sourceWrites;
        this.monitoringExecutor = monitoringExecutor;
        this.backfillRepair = backfillRepair;
    }

    /**
     * Checks if backfill is enabled in configuration.
     *
     * @return true if backfill is enabled
     */
    public boolean isEnabled() {
        return syncSchedulerProperties.backfill().enabled();
    }

    @Override
    public void runScheduledBatch() {
        var result = runBackfillCycle();
        if (result.repositoriesProcessed() > 0) {
            log.info("Backfill cycle complete: repositoriesProcessed={}", result.repositoriesProcessed());
        } else if (result.pendingRepositories() > 0) {
            log.debug(
                    "Backfill cycle complete: no work performed, pendingRepos={}, reason={}",
                    result.pendingRepositories(),
                    result.skipReason());
        }
    }

    /**
     * Runs a single backfill cycle across all scopes and repositories.
     *
     * <p>This method processes repositories that:
     * <ul>
     *   <li>Have backfill not yet complete (cursor still exists or not initialized)</li>
     *   <li>Have sufficient API rate limit remaining</li>
     * </ul>
     *
     * <p>Rate limit is the primary throttle. When remaining points drop below threshold,
     * backfill pauses until the next cycle.
     *
     * @return result containing processed count and pending repository information
     */
    public BackfillCycleResult runBackfillCycle() {
        if (!isEnabled()) {
            log.trace("Historical backfill is disabled");
            return BackfillCycleResult.nothingToDo();
        }

        SyncSchedulerProperties.BackfillProperties backfillProps = syncSchedulerProperties.backfill();

        List<SyncSession> sessions = syncTargetProvider.getSyncSessions(IntegrationKind.GITHUB);
        if (sessions.isEmpty()) {
            log.trace("No scopes available for backfill");
            return BackfillCycleResult.nothingToDo();
        }

        // Process all workspaces in parallel - each has its own GitHub App installation
        // with separate rate limits, so there's no reason to backfill sequentially.
        // Uses virtual threads (monitoringExecutor) for efficient I/O-bound operations.
        //
        // Each future handles its own exceptions via whenComplete() so that:
        // 1. One workspace failure doesn't prevent other workspaces from completing
        // 2. All exceptions are logged with proper context
        //
        // No global timeout: large repositories combined with rate limits can legitimately
        // take many hours. Individual GraphQL calls have their own timeouts for transient
        // failures. The backfill scheduler runs periodically and join() respects thread
        // interruption for JVM shutdown.
        AtomicInteger repositoriesProcessed = new AtomicInteger(0);
        AtomicInteger pendingRepositories = new AtomicInteger(0);

        CompletableFuture<?>[] futures = sessions.stream()
                .map(session -> CompletableFuture.runAsync(
                                () -> {
                                    try {
                                        session.run(() -> backfillSession(
                                                session, backfillProps, repositoriesProcessed, pendingRepositories));
                                    } catch (InstallationNotFoundException | InstallationRefusedException failure) {
                                        pendingRepositories.incrementAndGet();
                                        log.warn(
                                                "Backfill stopped: scopeId={}, reason={}",
                                                session.scopeId(),
                                                failure.getClass().getSimpleName());
                                    }
                                },
                                monitoringExecutor)
                        .whenComplete((result, error) -> {
                            if (error != null) {
                                log.error(
                                        "Backfill session failed: scopeId={}, error={}",
                                        session.scopeId(),
                                        error.getClass().getSimpleName());
                            }
                        }))
                .toArray(CompletableFuture[]::new);

        // Wait for all workspace backfills to complete
        // Use get() instead of join() because get() throws InterruptedException,
        // allowing graceful shutdown when Ctrl+C is pressed.
        try {
            CompletableFuture.allOf(futures).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn(
                    "Backfill cycle interrupted (shutdown requested): processed={}, pending={}",
                    repositoriesProcessed.get(),
                    pendingRepositories.get());
            return new BackfillCycleResult(repositoriesProcessed.get(), pendingRepositories.get(), "interrupted");
        } catch (ExecutionException e) {
            // Should not happen since each future handles its own exceptions via whenComplete()
            log.error("Unexpected error during backfill cycle", e);
        }

        int processed = repositoriesProcessed.get();
        int pending = pendingRepositories.get();

        if (processed > 0) {
            log.info("Completed backfill cycle: repositoriesProcessed={}, pending={}", processed, pending);
        }
        return new BackfillCycleResult(processed, pending, pending > 0 ? "various" : null);
    }

    /**
     * Result of a backfill cycle execution.
     *
     * @param repositoriesProcessed number of repositories that had backfill work performed
     * @param pendingRepositories   number of repositories that need backfill but were skipped
     * @param skipReason            why pending repositories were skipped (null if none pending)
     */
    public record BackfillCycleResult(
            int repositoriesProcessed,
            int pendingRepositories,
            @Nullable String skipReason) {
        /** Creates a result indicating no backfill work is needed. */
        public static BackfillCycleResult nothingToDo() {
            return new BackfillCycleResult(0, 0, null);
        }
    }

    /**
     * Backfills repositories for a single session (workspace).
     * This method is called in parallel for each session.
     *
     * @param session               the sync session to process
     * @param backfillProps         backfill configuration properties
     * @param repositoriesProcessed atomic counter for processed repositories
     * @param pendingRepositories   atomic counter for pending repositories
     */
    private void backfillSession(
            SyncSession session,
            SyncSchedulerProperties.BackfillProperties backfillProps,
            AtomicInteger repositoriesProcessed,
            AtomicInteger pendingRepositories) {
        Long scopeId = session.scopeId();
        List<SyncTarget> targets = session.syncTargets();

        // Log incremental sync progress for visibility. Repos that haven't completed
        // their own incremental sync are skipped individually (per-repo gate below).
        long pendingIncrementalSync = targets.stream()
                .filter(t -> t.lastIssuesSyncedAt() == null || t.lastPullRequestsSyncedAt() == null)
                .count();

        if (pendingIncrementalSync > 0) {
            long completed = targets.size() - pendingIncrementalSync;
            log.debug(
                    "Some repos pending incremental sync (backfill proceeds for completed repos): "
                            + "scopeId={}, incrementalComplete={}, incrementalPending={}",
                    scopeId,
                    completed,
                    pendingIncrementalSync);
        }

        int remainingPoints = graphQlClientProvider.getRateLimitRemaining(scopeId);
        if (remainingPoints < backfillProps.rateLimitThreshold()) {
            log.debug(
                    "Skipping backfill for scope: reason=rateLimitLow, scopeId={}, remaining={}, threshold={},"
                            + " resetsAt={}",
                    scopeId,
                    remainingPoints,
                    backfillProps.rateLimitThreshold(),
                    graphQlClientProvider.getRateLimitResetAt(scopeId));
            for (SyncTarget target : targets) {
                if (!target.isBackfillComplete()) {
                    pendingRepositories.incrementAndGet();
                }
            }
            return;
        }

        for (SyncTarget original : targets) {
            if (syncTargetProvider.isRepositoryUnavailable(scopeId, original.id())) continue;
            if (original.isPullRequestBackfillComplete()
                    && graphQlClientProvider.getRateLimitRemaining(scopeId) < backfillProps.rateLimitThreshold()) {
                pendingRepositories.incrementAndGet();
                break;
            }
            boolean repairDiscussions = original.isBackfillComplete() && backfillRepair.needsDiscussionRepair(original);
            SyncTarget target = backfillRepair.inspect(original, false);
            if (target.isBackfillComplete() && !repairDiscussions) {
                continue;
            }

            // Skip repos that haven't completed their own incremental sync yet.
            // Backfill should only run for repos that have their baseline data.
            if (target.lastIssuesSyncedAt() == null || target.lastPullRequestsSyncedAt() == null) {
                log.trace(
                        "Skipping backfill: reason=incrementalSyncPending, repo={}",
                        sanitizeForLog(target.repositoryNameWithOwner()));
                pendingRepositories.incrementAndGet();
                continue;
            }

            if (isInCooldown(target.id())) {
                log.trace(
                        "Skipping backfill: reason=inCooldown, repo={}, cooldownExpiresAt={}",
                        sanitizeForLog(target.repositoryNameWithOwner()),
                        repositoryCooldowns.get(target.id()));
                pendingRepositories.incrementAndGet();
                continue;
            }

            remainingPoints = graphQlClientProvider.getRateLimitRemaining(scopeId);
            if (remainingPoints < backfillProps.rateLimitThreshold()) {
                log.info(
                        "Stopping backfill for scope: reason=rateLimitLow, scopeId={}, remaining={}, processed={}",
                        scopeId,
                        remainingPoints,
                        repositoriesProcessed.get());
                pendingRepositories.incrementAndGet();
                break;
            }

            try {
                // The scheduled cycle has no job handle to report to — nobody is watching a bar for it.
                boolean didWork = backfillRepository(target, backfillProps.batchSize(), BackfillPageObserver.NOOP);
                if (didWork) {
                    repositoriesProcessed.incrementAndGet();
                    clearFailureState(target.id());
                }
            } catch (SyncRunLostException e) {
                throw e;
            } catch (ConnectionEndedException e) {
                log.info("Stopped backfill for scope: reason=connectionEnded, scopeId={}", scopeId);
                return;
            } catch (Exception e) {
                rethrowIfStopped(e);
                handleBackfillFailure(target, e);
                pendingRepositories.incrementAndGet();
            }
        }
    }

    /**
     * Performs a backfill batch for a single repository using CREATED_AT DESC ordering.
     * Syncs from highest issue/PR number down to #1.
     *
     * @param target    the sync target to backfill
     * @param batchSize maximum pages to process in this batch
     * @param observer  notified after every vendor page, so a driving runner can report progress at the
     *                  grain the work happens at rather than once per whole batch
     * @return true if any work was performed
     */
    boolean backfillRepository(SyncTarget target, int batchSize, BackfillPageObserver observer) {
        if (syncTargetProvider.isRepositoryUnavailable(target.scopeId(), target.id())) {
            return false;
        }
        String safeRepoName = Objects.requireNonNull(sanitizeForLog(target.repositoryNameWithOwner()));
        Long syncTargetId = target.id();
        Long scopeId = target.scopeId();

        Optional<RepositoryOwnerAndName> parsedName =
                GitHubRepositoryNameParser.parse(target.repositoryNameWithOwner());
        if (parsedName.isEmpty()) {
            log.warn("Skipping backfill: reason=invalidRepoName, repo={}", safeRepoName);
            return false;
        }
        RepositoryOwnerAndName ownerAndName = parsedName.get();

        // Find the repository in our database - we only need the ID here.
        // The actual entity will be fetched fresh inside each transaction to avoid
        // LazyInitializationException when accessing lazy associations like organization.
        Optional<Repository> repoOpt = backfillRepair.findRepository(target);
        if (repoOpt.isEmpty()) {
            log.debug("Skipping backfill: reason=repositoryNotInDb, repo={}", safeRepoName);
            return false;
        }
        Long repositoryId = repoOpt.get().getId();

        boolean repairing = DISCUSSIONS.equals(target.pullRequestSyncCursor());

        boolean isIssueFirstBatch = !target.isIssueBackfillInitialized();
        boolean isPullRequestFirstBatch = !target.isPullRequestBackfillInitialized();
        boolean isFirstBatch = isIssueFirstBatch && isPullRequestFirstBatch;

        if (isFirstBatch) {
            log.info(
                    "Starting fresh backfill: repo={}, pullRequestPageSize={}, timeout={}s",
                    safeRepoName,
                    syncProperties.backfillPrPageSize(),
                    syncProperties.backfillGraphqlTimeout().toSeconds());
        } else {
            log.info(
                    "Resuming backfill: repo={}, issueCheckpoint=#{}, issueHighWaterMark=#{},"
                            + " pullRequestCheckpoint=#{}, pullRequestHighWaterMark=#{}, pullRequestPageSize={},"
                            + " timeout={}s",
                    safeRepoName,
                    target.issueBackfillCheckpoint(),
                    target.issueBackfillHighWaterMark(),
                    target.pullRequestBackfillCheckpoint(),
                    target.pullRequestBackfillHighWaterMark(),
                    syncProperties.backfillPrPageSize(),
                    syncProperties.backfillGraphqlTimeout().toSeconds());
        }

        SourceGrant grant = sourceWrites.begin(scopeId, IntegrationKind.GITHUB);

        // Use longer timeout for backfill - responses include embedded reviews/threads/comments
        HttpGraphQlClient client = graphQlClientProvider.forConnection(
                scopeId, grant.connection(), syncProperties.backfillGraphqlTimeout());

        // Backfill issues using CREATED_AT DESC (newest first) - pass repositoryId, not the entity
        BackfillBatchResult issueResult =
                (repairing || target.isPullRequestBackfillComplete()) && target.isIssueBackfillComplete()
                        ? new BackfillBatchResult(0, 0, false, 0, 0)
                        : backfillIssues(
                                grant,
                                client,
                                ownerAndName,
                                scopeId,
                                repositoryId,
                                target.repositoryNameWithOwner(),
                                syncTargetId,
                                target.issueSyncCursor(),
                                batchSize,
                                observer);
        int totalIssuesSynced = issueResult.itemsSynced();

        // Persist issue backfill progress after each batch, for admin visibility.
        if (issueResult.itemsSynced() > 0) {
            Integer issueCheckpoint = issueResult.minNumber() > 0 ? issueResult.minNumber() : null;
            Integer issueHighWaterMark =
                    isIssueFirstBatch && issueResult.maxNumber() > 0 ? issueResult.maxNumber() : null;

            if (!issueResult.hasMore()) {
                issueCheckpoint = 0;
            }

            syncTargetProvider.updateBackfillState(
                    syncTargetId, SyncCursorKind.ISSUE, issueHighWaterMark, issueCheckpoint, Instant.now());

            if (!issueResult.hasMore()) {
                log.info(
                        "Issue backfill complete: repo={}, issuesSynced={}, starting pull requests",
                        safeRepoName,
                        totalIssuesSynced);
            }
        } else if (!issueResult.hasMore() && isIssueFirstBatch) {
            // No issues found at all - mark issue backfill as complete with 0
            syncTargetProvider.updateBackfillState(syncTargetId, SyncCursorKind.ISSUE, 0, 0, Instant.now());
            log.info("No issues to backfill: repo={}", safeRepoName);
        }

        boolean issuesComplete = !issueResult.hasMore() || target.isIssueBackfillComplete();
        boolean enteredDiscussionPhase = false;
        int pullRequestsProcessed = 0;
        boolean pullRequestsComplete = target.isPullRequestBackfillComplete();
        if (repairing || target.isBackfillComplete()) {
            int checkpoint =
                    repairing ? Objects.requireNonNull(target.pullRequestBackfillCheckpoint()) : Integer.MAX_VALUE;
            var partial =
                    pullRequestRepository.findPartialDiscussions(repositoryId, checkpoint, Limit.of(batchSize + 1));
            if (!repairing && !partial.isEmpty()) {
                saveDiscussionProgress(grant, target, partial.getFirst().getNumber(), 0);
            }
            for (var pull : partial) {
                if (pullRequestsProcessed == batchSize || !canReadDiscussion(scopeId)) break;
                var seen = pullRequestRepository.discussionVersion(pull.getId());
                if (seen.isEmpty()) break;
                var decisions = new ReviewRead(Instant.now());
                var status = readDiscussion(scopeId, pull, decisions);
                if (Thread.currentThread().isInterrupted()) break;
                var wholeAt = decisions.wholeAt();
                if (status == SyncResult.Status.COMPLETED || wholeAt != null) {
                    sourceWrites.write(grant, () -> {
                        if (status == SyncResult.Status.COMPLETED)
                            pullRequestRepository.completeDiscussionRead(pull.getId(), seen.orElseThrow());
                        if (wholeAt != null) pullRequestRepository.recordReviewsRead(pull.getId(), wholeAt);
                        return null;
                    });
                }
                if (status == SyncResult.Status.ABORTED_RATE_LIMIT) break;
                if (status != SyncResult.Status.COMPLETED) {
                    log.warn(
                            "GitHub discussion still partial after history repair: status={}, workspaceId={}, repositoryId={}, number={}",
                            status,
                            scopeId,
                            repositoryId,
                            pull.getNumber());
                }
                pullRequestsProcessed++;
                if (status == SyncResult.Status.COMPLETED_WITH_WARNINGS) break;
            }
            int next = pullRequestsProcessed < partial.size()
                    ? partial.get(pullRequestsProcessed).getNumber()
                    : 0;
            saveDiscussionProgress(grant, target, next, repairing ? checkpoint : 0);
            pullRequestsComplete = next == 0;
        } else if (!pullRequestsComplete) {
            var result = backfillPullRequests(
                    grant,
                    client,
                    ownerAndName,
                    scopeId,
                    repositoryId,
                    target.repositoryNameWithOwner(),
                    syncTargetId,
                    target.pullRequestSyncCursor(),
                    batchSize,
                    observer);
            pullRequestsProcessed = result.itemsSynced();
            if (!result.hasMore()) {
                int next = nextDiscussion(repositoryId);
                saveDiscussionProgress(grant, target, next, result.maxNumber());
                // An empty final page must still let the manual runner start the discussion batch.
                enteredDiscussionPhase = next > 0;
                pullRequestsComplete = next == 0;
            } else if (pullRequestsProcessed > 0) {
                syncTargetProvider.updateBackfillState(
                        syncTargetId,
                        SyncCursorKind.PULL_REQUEST,
                        isPullRequestFirstBatch ? result.maxNumber() : null,
                        result.minNumber(),
                        Instant.now());
            }
        }
        log.info(
                "Backfill batch: repo={}, issues={}, pullRequestsProcessed={}, issuesComplete={}, pullRequestsComplete={}",
                safeRepoName,
                totalIssuesSynced,
                pullRequestsProcessed,
                issuesComplete,
                pullRequestsComplete);

        return totalIssuesSynced > 0 || pullRequestsProcessed > 0 || enteredDiscussionPhase;
    }

    private int nextDiscussion(long repositoryId) {
        var next = pullRequestRepository.findPartialDiscussions(repositoryId, Integer.MAX_VALUE, Limit.of(1));
        return next.isEmpty() ? 0 : next.getFirst().getNumber();
    }

    private void saveDiscussionProgress(SourceGrant grant, SyncTarget target, int next, int highest) {
        int highWater = Math.max(Objects.requireNonNullElse(target.pullRequestBackfillHighWaterMark(), highest), next);
        sourceWrites.write(grant, () -> {
            syncTargetProvider.updateSyncCursor(
                    target.id(), SyncCursorKind.PULL_REQUEST, next == 0 ? null : DISCUSSIONS);
            syncTargetProvider.updateBackfillState(
                    target.id(), SyncCursorKind.PULL_REQUEST, highWater, next, Instant.now());
            return null;
        });
    }

    private boolean canReadDiscussion(long scopeId) {
        return !Thread.currentThread().isInterrupted()
                && graphQlClientProvider.getRateLimitRemaining(scopeId)
                        >= syncSchedulerProperties.backfill().rateLimitThreshold()
                && !graphQlClientProvider.isRateLimitCritical(scopeId);
    }

    private SyncResult.Status readDiscussion(long scopeId, PullRequest pull, ReviewRead decisions) {
        var reviews = reviewSyncService.syncForPullRequest(scopeId, pull, decisions);
        if (reviews.status() != SyncResult.Status.COMPLETED) return reviews.status();
        if (!canReadDiscussion(scopeId)) return SyncResult.Status.ABORTED_RATE_LIMIT;
        var threads = reviewCommentSyncService.syncRemainingThreads(scopeId, pull, null);
        if (threads.status() != SyncResult.Status.COMPLETED) return threads.status();
        if (!canReadDiscussion(scopeId)) return SyncResult.Status.ABORTED_RATE_LIMIT;
        return issueCommentSyncService
                .syncRemainingComments(scopeId, pull, null, false)
                .status();
    }

    /**
     * Backfills issues using CREATED_AT DESC ordering (newest first).
     * <p>
     * Sync goes from highest issue number down to #1.
     * This ensures the most relevant/recent issues are synced first.
     *
     * @param grant          the connection that authorizes the read
     * @param client         the GraphQL client
     * @param ownerAndName   parsed repository owner and name
     * @param scopeId        the scope ID for rate limit tracking
     * @param repositoryId   the repository ID (passed to transaction for fresh fetch)
     * @param repoNameForLog repository name for logging (avoids accessing detached entity)
     * @param syncTargetId   the sync target ID for cursor persistence
     * @param startCursor    the starting cursor (null for first page)
     * @param maxPages       maximum pages to process in this batch
     * @param observer       notified after each page lands, so progress moves during the batch
     * @return result containing items synced and whether more pages exist
     */
    private BackfillBatchResult backfillIssues(
            SourceGrant grant,
            HttpGraphQlClient client,
            RepositoryOwnerAndName ownerAndName,
            Long scopeId,
            Long repositoryId,
            String repoNameForLog,
            Long syncTargetId,
            @Nullable String startCursor,
            int maxPages,
            BackfillPageObserver observer) {
        String cursor = startCursor;
        int totalIssuesSynced = 0;
        int totalCommentsSynced = 0;
        int batchMinNumber = Integer.MAX_VALUE;
        int batchMaxNumber = Integer.MIN_VALUE;
        boolean hasMore = true;
        int pageCount = 0;
        int reportedTotalCount = -1;

        while (hasMore && pageCount < maxPages) {
            pageCount++;

            try {
                SourceGrant pageGrant = sourceWrites.renewed(grant);
                Instant fetchedAt = Instant.now();
                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(ISSUES_HISTORICAL_QUERY)
                        .variable("owner", ownerAndName.owner())
                        .variable("name", ownerAndName.name())
                        .variable(
                                "first",
                                adaptPageSize(DEFAULT_PAGE_SIZE, graphQlClientProvider.getRateLimitRemaining(scopeId)))
                        .variable("after", cursor));

                if (response == null) {
                    log.warn("Null GraphQL response for issues backfill: repo={}", sanitizeForLog(repoNameForLog));
                    break;
                }

                // Check for transient errors (timeouts, rate limits, server errors)
                // These come back as HTTP 200 with error in the response body
                GitHubGraphQlErrorUtils.TransientError transientError =
                        GitHubGraphQlErrorUtils.detectTransientError(response);
                if (transientError != null) {
                    log.warn(
                            "Detected transient GraphQL error for issues backfill: repo={}, type={}, message={}",
                            sanitizeForLog(repoNameForLog),
                            transientError.type(),
                            transientError.message());
                    // Throw to trigger cooldown mechanism
                    throw new BackfillTransientException(
                            "Transient error during issues backfill: " + transientError.message(), null);
                }

                if (!response.isValid()) {
                    log.warn(
                            "Invalid GraphQL response for issues backfill: repo={}, errors={}",
                            sanitizeForLog(repoNameForLog),
                            response.getErrors());
                    break;
                }

                GHIssueConnection connection =
                        response.field("repository.issues").toEntity(GHIssueConnection.class);
                if (connection == null
                        || connection.getNodes() == null
                        || connection.getNodes().isEmpty()) {
                    hasMore = false;
                    break;
                }
                if (reportedTotalCount < 0) {
                    reportedTotalCount = connection.getTotalCount();
                }

                GHPageInfo pageInfo = connection.getPageInfo();
                hasMore = pageInfo != null && Boolean.TRUE.equals(pageInfo.getHasNextPage());
                String nextCursor = pageInfo != null ? pageInfo.getEndCursor() : null;

                // GitHub has a known bug where hasNextPage returns false prematurely
                // around ~500 nodes (community discussion #30687). When totalCount
                // indicates more data exists and we have a valid cursor, force-continue.
                // Safety: if GitHub truly has no more data, the next page returns empty
                // nodes and the existing isEmpty() check above breaks out cleanly.
                if (!hasMore
                        && nextCursor != null
                        && reportedTotalCount > 0
                        && totalIssuesSynced < reportedTotalCount) {
                    log.info(
                            "Forcing pagination past hasNextPage=false (GitHub GraphQL ~500-node bug): fetched={},"
                                    + " totalCount={}, repo={}, entity=issues",
                            totalIssuesSynced,
                            reportedTotalCount,
                            sanitizeForLog(repoNameForLog));
                    hasMore = true;
                }

                // Process issues AND their embedded comments, persist cursor in the SAME transaction for atomicity.
                // This ensures that if processing succeeds but cursor save fails (or vice versa),
                // both are rolled back together, preventing duplicate processing on restart.
                // Pass repositoryId, not the entity, to avoid LazyInitializationException.
                GitHubIssuePages.Stored stored = storeIssuePage(
                        pageGrant,
                        connection,
                        scopeId,
                        repositoryId,
                        syncTargetId,
                        hasMore ? nextCursor : null,
                        fetchedAt);
                totalIssuesSynced += stored.issues();
                totalCommentsSynced += stored.comments();
                // Track min/max across pages (sync goes newest to oldest by CREATED_AT DESC)
                if (stored.issues() > 0) {
                    batchMinNumber = Math.min(batchMinNumber, stored.lowest());
                    batchMaxNumber = Math.max(batchMaxNumber, stored.highest());
                }

                // Report the page. This is the whole point of threading the observer down here: a batch
                // is up to maxPages of this loop, so reporting only on return leaves a watcher staring
                // at an unchanged bar for the minutes it takes. batchMinNumber is the live checkpoint —
                // the value that will be persisted when the batch ends — so the runner can compute a
                // real percentage now instead of after the write.
                notifyPage(observer, syncTargetId, repoNameForLog, SyncPhase.ISSUES, batchMinNumber, totalIssuesSynced);

                cursor = nextCursor;

                // Throttle between pages to avoid overwhelming the GitHub API
                if (hasMore && !syncProperties.paginationThrottle().isZero()) {
                    try {
                        Thread.sleep(syncProperties.paginationThrottle().toMillis());
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            } catch (Exception e) {
                rethrowIfStopped(e);
                // Log at WARN level since transient errors are expected during large syncs.
                // Rethrow to trigger cooldown mechanism in runBackfillCycle.
                // Progress is preserved: cursor was saved in the last successful transaction.
                log.warn(
                        "Error during issues backfill, will retry after cooldown: repo={}, page={}, synced={},"
                                + " error={}",
                        sanitizeForLog(repoNameForLog),
                        pageCount,
                        totalIssuesSynced,
                        e.getClass().getSimpleName());
                throw new BackfillTransientException(
                        "Issues backfill failed for " + repoNameForLog + " on page " + pageCount, e);
            }
        }

        // No completeness check: backfill paginates one bounded batch per cycle and resumes from a
        // saved cursor across cycles, so this batch's count vs the whole-connection totalCount is
        // meaningless. Real truncation surfaces via the force-pagination/completion logs.

        // Note: cursor is cleared inside the transaction when hasMore is false
        // (null cursor is passed to processIssuesPage when !hasMore)

        // Normalize min/max if no items were processed
        if (totalIssuesSynced == 0) {
            batchMinNumber = 0;
            batchMaxNumber = 0;
        }

        if (totalIssuesSynced > 0) {
            log.debug(
                    "Backfill issues batch complete: repo={}, issues={}, comments={}, numberRange=[#{}-#{}]",
                    sanitizeForLog(repoNameForLog),
                    totalIssuesSynced,
                    totalCommentsSynced,
                    batchMinNumber,
                    batchMaxNumber);
        }

        return new BackfillBatchResult(totalIssuesSynced, totalCommentsSynced, hasMore, batchMinNumber, batchMaxNumber);
    }

    /**
     * Backfills pull requests using CREATED_AT DESC ordering (newest first).
     * <p>
     * Sync goes from highest PR number down to #1.
     * This ensures the most relevant/recent PRs are synced first.
     *
     * @param grant          the connection that authorizes the read
     * @param client         the GraphQL client
     * @param ownerAndName   parsed repository owner and name
     * @param scopeId        the scope ID for rate limit tracking
     * @param repositoryId   the repository ID (passed to transaction for fresh fetch)
     * @param repoNameForLog repository name for logging (avoids accessing detached entity)
     * @param syncTargetId   the sync target ID for cursor persistence
     * @param startCursor    the starting cursor (null for first page)
     * @param maxPages       maximum pages to process in this batch
     * @param observer       notified after each page lands, so progress moves during the batch
     * @return result containing items synced and whether more pages exist
     */
    private BackfillBatchResult backfillPullRequests(
            SourceGrant grant,
            HttpGraphQlClient client,
            RepositoryOwnerAndName ownerAndName,
            Long scopeId,
            Long repositoryId,
            String repoNameForLog,
            Long syncTargetId,
            @Nullable String startCursor,
            int maxPages,
            BackfillPageObserver observer) {
        String cursor = startCursor;
        int totalPRsSynced = 0;
        int totalEntriesSynced = 0;
        int batchMinNumber = Integer.MAX_VALUE;
        int batchMaxNumber = Integer.MIN_VALUE;
        boolean hasMore = true;
        int pageCount = 0;
        int reportedTotalCount = -1;
        var pass = GitHubPullRequestPages.Pass.ofHistory();

        while (hasMore && pageCount < maxPages) {
            pageCount++;

            try {
                final int prPageSize = resolveBackfillPrPageSize(scopeId, syncTargetId);
                SourceGrant pageGrant = sourceWrites.renewed(grant);
                final Instant fetchedAt = Instant.now();
                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(PRS_HISTORICAL_QUERY)
                        .variable("owner", ownerAndName.owner())
                        .variable("name", ownerAndName.name())
                        .variable("first", prPageSize)
                        .variable("after", cursor));

                if (response == null) {
                    log.warn(
                            "Null GraphQL response for pull requests backfill: repo={}",
                            sanitizeForLog(repoNameForLog));
                    break;
                }

                // Check for transient errors (timeouts, rate limits, server errors)
                // These come back as HTTP 200 with error in the response body
                GitHubGraphQlErrorUtils.TransientError transientError =
                        GitHubGraphQlErrorUtils.detectTransientError(response);
                if (transientError != null) {
                    log.warn(
                            "Detected transient GraphQL error for pull requests backfill: repo={}, type={}, message={}",
                            sanitizeForLog(repoNameForLog),
                            transientError.type(),
                            transientError.message());
                    // Throw to trigger cooldown mechanism
                    throw new BackfillTransientException(
                            "Transient error during pull requests backfill: " + transientError.message(), null);
                }

                if (!response.isValid()) {
                    log.warn(
                            "Invalid GraphQL response for pull requests backfill: repo={}, errors={}",
                            sanitizeForLog(repoNameForLog),
                            response.getErrors());
                    break;
                }

                GHPullRequestConnection connection =
                        response.field("repository.pullRequests").toEntity(GHPullRequestConnection.class);
                if (connection == null
                        || connection.getNodes() == null
                        || connection.getNodes().isEmpty()) {
                    hasMore = false;
                    break;
                }
                if (reportedTotalCount < 0) {
                    reportedTotalCount = connection.getTotalCount();
                }

                GHPageInfo pageInfo = connection.getPageInfo();
                hasMore = pageInfo != null && Boolean.TRUE.equals(pageInfo.getHasNextPage());
                String nextCursor = pageInfo != null ? pageInfo.getEndCursor() : null;

                // GitHub has a known bug where hasNextPage returns false prematurely
                // around ~500 nodes (community discussion #30687). When totalCount
                // indicates more data exists and we have a valid cursor, force-continue.
                // Safety: if GitHub truly has no more data, the next page returns empty
                // nodes and the existing isEmpty() check above breaks out cleanly.
                if (!hasMore && nextCursor != null && reportedTotalCount > 0 && totalPRsSynced < reportedTotalCount) {
                    log.info(
                            "Forcing pagination past hasNextPage=false (GitHub GraphQL ~500-node bug): fetched={},"
                                    + " totalCount={}, repo={}, entity=pullRequests",
                            totalPRsSynced,
                            reportedTotalCount,
                            sanitizeForLog(repoNameForLog));
                    hasMore = true;
                }

                // Process PRs AND their embedded reviews/comments, persist cursor in the SAME transaction for
                // atomicity.
                // This ensures that if processing succeeds but cursor save fails (or vice versa),
                // both are rolled back together, preventing duplicate processing on restart.
                // Pass repositoryId, not the entity, to avoid LazyInitializationException.
                GitHubPullRequestPages.Stored stored = storePullRequestPage(
                        pageGrant,
                        pullRequestPages.complete(scopeId, connection, response),
                        scopeId,
                        repositoryId,
                        syncTargetId,
                        hasMore ? nextCursor : null,
                        fetchedAt,
                        pass);
                totalPRsSynced += stored.pullRequests();
                totalEntriesSynced += stored.entries();
                // Track min/max across pages (sync goes newest to oldest by CREATED_AT DESC)
                if (stored.pullRequests() > 0) {
                    batchMinNumber = Math.min(batchMinNumber, stored.lowest());
                    batchMaxNumber = Math.max(batchMaxNumber, stored.highest());
                }

                // See backfillIssues: report every page, not once per batch.
                notifyPage(
                        observer,
                        syncTargetId,
                        repoNameForLog,
                        SyncPhase.PULL_REQUESTS,
                        batchMinNumber,
                        totalPRsSynced);

                cursor = nextCursor;

                // Throttle between pages to avoid overwhelming the GitHub API
                if (hasMore && !syncProperties.paginationThrottle().isZero()) {
                    try {
                        Thread.sleep(syncProperties.paginationThrottle().toMillis());
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            } catch (Exception e) {
                rethrowIfStopped(e);
                // Log at WARN level since transient errors are expected during large syncs.
                // Rethrow to trigger cooldown mechanism in runBackfillCycle.
                // Progress is preserved: cursor was saved in the last successful transaction.
                log.warn(
                        "Error during pull requests backfill, will retry after cooldown: repo={}, page={}, synced={},"
                                + " failures={}, error={}",
                        sanitizeForLog(repoNameForLog),
                        pageCount,
                        totalPRsSynced,
                        consecutiveFailures.getOrDefault(syncTargetId, 0),
                        e.getClass().getSimpleName());
                throw new BackfillTransientException(
                        "pull requests backfill failed for " + repoNameForLog + " on page " + pageCount, e);
            }
        }

        // No completeness check: see the issues batch above — per-batch count vs whole-connection
        // totalCount is meaningless for a resumable bounded backfill.

        // The scan's cursor has moved on, so a list that stops here stays recorded as not read whole, and capture
        // says so.
        totalEntriesSynced += pullRequestPages.finish(grant, pass);

        // Normalize min/max if no items were processed
        if (totalPRsSynced == 0) {
            batchMinNumber = 0;
            batchMaxNumber = 0;
        }

        if (totalPRsSynced > 0) {
            log.debug(
                    "Backfill PRs batch complete: repo={}, prs={}, entries={}, numberRange=[#{}..#{}]",
                    sanitizeForLog(repoNameForLog),
                    totalPRsSynced,
                    totalEntriesSynced,
                    batchMinNumber,
                    batchMaxNumber);
        }

        return new BackfillBatchResult(totalPRsSynced, totalEntriesSynced, hasMore, batchMinNumber, batchMaxNumber);
    }

    /**
     * Stores a page of issues and the cursor after it in one transaction, so that a restart repeats no stored page and
     * skips none that failed. An issue keeps only the comments of the page: the sync reads the later ones when the
     * issue changes.
     *
     * @param nextCursor null after the last page
     */
    private GitHubIssuePages.Stored storeIssuePage(
            SourceGrant grant,
            GHIssueConnection connection,
            Long scopeId,
            Long repositoryId,
            Long syncTargetId,
            @Nullable String nextCursor,
            Instant fetchedAt) {
        return sourceWrites.write(grant, () -> {
            var stored = issuePages.store(connection, historyContext(scopeId, repositoryId, fetchedAt));
            syncTargetProvider.updateSyncCursor(syncTargetId, SyncCursorKind.ISSUE, nextCursor);
            return stored;
        });
    }

    /**
     * Stores a page of pull requests and the cursor after it in one transaction, as {@link #storeIssuePage} does. After
     * the last page the cursor names the discussions that are still partial.
     */
    private GitHubPullRequestPages.Stored storePullRequestPage(
            SourceGrant grant,
            GitHubPullRequestPages.Page page,
            Long scopeId,
            Long repositoryId,
            Long syncTargetId,
            @Nullable String nextCursor,
            Instant fetchedAt,
            GitHubPullRequestPages.Pass pass) {
        return sourceWrites.write(grant, () -> {
            var stored = pullRequestPages.store(grant, page, historyContext(scopeId, repositoryId, fetchedAt), pass);
            // The token can be refused before the follow-up reads return. Resume at the discussion
            // phase even if the caller never gets to save its batch result.
            int pending = nextCursor == null ? nextDiscussion(repositoryId) : 0;
            if (pending > 0) {
                syncTargetProvider.updateBackfillState(
                        syncTargetId, SyncCursorKind.PULL_REQUEST, null, pending, Instant.now());
            }
            syncTargetProvider.updateSyncCursor(
                    syncTargetId, SyncCursorKind.PULL_REQUEST, pending > 0 ? DISCUSSIONS : nextCursor);
            return stored;
        });
    }

    private ProcessingContext historyContext(Long scopeId, Long repositoryId, Instant fetchedAt) {
        // Read in the page's transaction, with its organization, so that the processors can follow both.
        Repository repository = repositoryRepository
                .findByIdWithOrganization(repositoryId)
                .orElseThrow(() -> new IllegalStateException(
                        "Repository not found during backfill processing: id=" + repositoryId));
        return ProcessingContext.forSync(scopeId, repository, IdentityProviderType.GITHUB)
                .withObservedAt(fetchedAt);
    }

    /**
     * Gets the current backfill progress for a specific sync target.
     *
     * @param syncTargetId the sync target ID
     * @return progress information, or empty if target not found
     */
    @Transactional(readOnly = true)
    public Optional<BackfillProgress> getProgress(Long syncTargetId) {
        return syncTargetProvider.findSyncTargetById(syncTargetId).map(BackfillProgress::fromSyncTarget);
    }

    /** Reopens provider-confirmed gaps through the existing admin backfill action. */
    public void repairCompletedRepositories(long workspaceId, SyncExecutionHandle handle) {
        for (SyncTarget target : syncTargetProvider.getSyncTargetsForScope(workspaceId, IntegrationKind.GITHUB)) {
            if (handle.isCancellationRequested()) return;
            try {
                if (!syncTargetProvider.isRepositoryUnavailable(workspaceId, target.id())) {
                    backfillRepair.inspect(target, true);
                }
            } catch (RuntimeException e) {
                rethrowIfStopped(e);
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
     * Runs a single backfill batch for one repository, applying the same cooldown/failure
     * bookkeeping and rate-limit gate the scheduled cycle ({@link #backfillSession}) applies
     * per-target. Exposed for the manual backfill sync-job runner ({@code
     * GitHubIntegrationSyncRunner}), which drives repository-by-repository progress and cooperative
     * cancellation itself instead of the scheduler's whole-cycle parallel fan-out.
     *
     * <p>Deliberately ignores {@link #isEnabled()} — a manually triggered backfill is the point even
     * when the scheduled cycle is administratively disabled.
     *
     * @param target    the sync target (repository) to backfill
     * @param batchSize maximum pages to process in this batch
     * @param observer  notified after every vendor page within the batch
     * @return true if any work was performed; false if skipped (already complete, in cooldown, or
     *         rate limit below {@code hephaestus.sync.backfill.rate-limit-threshold})
     */
    public boolean runBackfillBatch(SyncTarget target, int batchSize, BackfillPageObserver observer) {
        if (target.isBackfillComplete()) {
            return false;
        }
        if (isInCooldown(target.id())) {
            return false;
        }
        int remainingPoints = graphQlClientProvider.getRateLimitRemaining(target.scopeId());
        if (remainingPoints < syncSchedulerProperties.backfill().rateLimitThreshold()) {
            return false;
        }
        try {
            boolean didWork = backfillRepository(target, batchSize, observer);
            if (didWork) {
                clearFailureState(target.id());
            }
            return didWork;
        } catch (SyncRunLostException e) {
            throw e;
        } catch (ConnectionEndedException e) {
            log.info("Stopped backfill for repository: reason=connectionEnded, scopeId={}", target.scopeId());
            return false;
        } catch (Exception e) {
            rethrowIfStopped(e);
            handleBackfillFailure(target, e);
            return false;
        }
    }

    /**
     * Invokes {@code observer} for one page, swallowing anything it throws.
     *
     * <p>The observer is a progress callback owned by a caller in another module. It has no business
     * failing a backfill batch that is otherwise succeeding — losing a progress tick is a cosmetic
     * blip, losing the batch means re-fetching every page in it.
     *
     * <p>{@code lowestNumberSeen} is normalized: the page loops seed their running minimum at
     * {@link Integer#MAX_VALUE}, which would read as "nothing done" if it escaped before the first page
     * produced an item.
     */
    // Package-private for direct testing: the page loops it is called from need a live GraphQL
    // conversation to reach, and these two rules are worth pinning without one.
    static void notifyPage(
            BackfillPageObserver observer,
            Long syncTargetId,
            String repositoryName,
            SyncPhase phase,
            int lowestNumberSeen,
            int itemsSyncedInBatch) {
        if (lowestNumberSeen == Integer.MAX_VALUE) {
            return;
        }
        try {
            observer.onPageComplete(syncTargetId, repositoryName, phase, lowestNumberSeen, itemsSyncedInBatch);
        } catch (Exception e) {
            log.debug("Backfill progress observer threw, ignoring: {}", e.toString());
        }
    }

    /**
     * Result of a backfill batch operation with progress tracking information.
     *
     * @param itemsSynced       number of primary items synced (issues or PRs)
     * @param nestedItemsSynced number of nested items synced (comments or reviews)
     * @param hasMore           whether more items remain to sync
     * @param minNumber         lowest issue/PR number in this batch (for progress visibility)
     * @param maxNumber         highest issue/PR number in this batch (for progress visibility)
     */
    private record BackfillBatchResult(
            int itemsSynced, int nestedItemsSynced, boolean hasMore, int minNumber, int maxNumber) {}

    /**
     * Represents the backfill progress for a repository.
     *
     * @param itemsRemaining issues + pull requests still to backfill (0 if not initialized)
     * @param itemsTotal     issue + pull request high-water-mark total captured at backfill start
     *                       (0 if not initialized, or if the repository has no issues/PRs)
     */
    public record BackfillProgress(
            String repositoryName,
            boolean isInitialized,
            boolean isComplete,
            @Nullable Instant lastRunAt,
            @Nullable String issueCursor,
            @Nullable String prCursor,
            int itemsRemaining,
            int itemsTotal) {
        public static BackfillProgress fromSyncTarget(SyncTarget target) {
            int issueHighWaterMark =
                    target.issueBackfillHighWaterMark() != null ? target.issueBackfillHighWaterMark() : 0;
            int prHighWaterMark =
                    target.pullRequestBackfillHighWaterMark() != null ? target.pullRequestBackfillHighWaterMark() : 0;
            return new BackfillProgress(
                    target.repositoryNameWithOwner(),
                    target.isBackfillInitialized(),
                    target.isBackfillComplete(),
                    target.backfillLastRunAt(),
                    target.issueSyncCursor(),
                    target.pullRequestSyncCursor(),
                    target.getBackfillRemaining(),
                    issueHighWaterMark + prHighWaterMark);
        }

        public String summary() {
            if (isComplete) {
                return String.format("Backfill complete for %s", repositoryName);
            }
            if (!isInitialized) {
                return String.format("Backfill not started for %s", repositoryName);
            }
            return String.format("Backfill in progress for %s (last run: %s)", repositoryName, lastRunAt);
        }

        /**
         * 0-100 aggregate percent for this repository — the numerator/denominator behind the
         * sync-observability {@code SyncResourceState#backfillPercent}. {@code null} when backfill
         * hasn't started yet (no denominator to divide by).
         */
        @Nullable
        public Integer percentComplete() {
            return percentComplete(isInitialized, itemsRemaining, itemsTotal);
        }

        /**
         * Static so callers with the raw fields in hand but no {@link SyncTarget}/{@link
         * BackfillProgress} instance can share the same math — e.g. {@code
         * GitHubConnectionSyncStateProvider} computing a per-resource percent straight from a {@code
         * ConnectedRepository} entity's mirrored fields, without an extra {@link #getProgress} lookup.
         */
        @Nullable
        public static Integer percentComplete(boolean initialized, int itemsRemaining, int itemsTotal) {
            if (!initialized) {
                return null;
            }
            if (itemsTotal <= 0) {
                // High-water-marks captured as 0 (an empty repository) — trivially complete.
                return 100;
            }
            int done = Math.max(0, itemsTotal - itemsRemaining);
            return (int) Math.round((100.0 * done) / itemsTotal);
        }
    }

    /**
     * Checks if a repository is currently in cooldown after experiencing errors.
     *
     * @param syncTargetId the sync target ID to check
     * @return true if the repository should be skipped due to cooldown
     */
    private boolean isInCooldown(Long syncTargetId) {
        Instant cooldownExpires = repositoryCooldowns.get(syncTargetId);
        if (cooldownExpires == null) {
            return false;
        }
        if (Instant.now().isAfter(cooldownExpires)) {
            // Cooldown expired - remove from map but keep failure count
            // (failure count only resets on successful backfill)
            repositoryCooldowns.remove(syncTargetId);
            return false;
        }
        return true;
    }

    /**
     * Marks a repository for cooldown after a failed batch or another transient failure.
     * Uses escalating cooldowns based on consecutive failure count.
     *
     * @param syncTargetId the sync target ID
     * @param safeRepoName sanitized repository name for logging
     */
    private void markForCooldown(Long syncTargetId, String safeRepoName) {
        int failures = consecutiveFailures.merge(syncTargetId, 1, Integer::sum);

        Duration cooldownDuration;
        if (failures >= MAX_CONSECUTIVE_FAILURES) {
            cooldownDuration = EXTENDED_COOLDOWN;
            log.warn(
                    "Repository entering extended cooldown after {} consecutive failures: repo={}, cooldownMinutes={}",
                    failures,
                    safeRepoName,
                    cooldownDuration.toMinutes());
        } else {
            cooldownDuration = COOLDOWN_AFTER_TRANSIENT_FAILURE;
            log.info(
                    "Repository entering cooldown after transient error: repo={}, failures={}, cooldownMinutes={}",
                    safeRepoName,
                    failures,
                    cooldownDuration.toMinutes());
        }

        repositoryCooldowns.put(syncTargetId, Instant.now().plus(cooldownDuration));
    }

    /**
     * Clears cooldown and failure state for a repository after successful backfill.
     *
     * @param syncTargetId the sync target ID
     */
    private void clearFailureState(Long syncTargetId) {
        repositoryCooldowns.remove(syncTargetId);
        consecutiveFailures.remove(syncTargetId);
        syncTargetProvider.updateSyncError(syncTargetId, SyncPass.HISTORICAL_BACKFILL, null);
    }

    /**
     * Handles backfill failures with appropriate cooldown based on error type.
     *
     * @param target the sync target that failed
     * @param e the exception that occurred
     */
    private void handleBackfillFailure(SyncTarget target, Exception e) {
        String safeRepoName = Objects.requireNonNull(sanitizeForLog(target.repositoryNameWithOwner()));
        syncTargetProvider.updateSyncError(
                target.id(),
                SyncPass.HISTORICAL_BACKFILL,
                "Historical backfill failed (" + e.getClass().getSimpleName() + ")");

        // BackfillTransientException is explicitly marked as transient - always cooldown
        if (e instanceof BackfillTransientException) {
            markForCooldown(target.id(), safeRepoName);
            log.info(
                    "Backfill failed with transient error, repository in cooldown: repo={}, error={}",
                    safeRepoName,
                    e.getClass().getSimpleName());
            return;
        }

        if (TransientFailures.isTransient(e)) {
            markForCooldown(target.id(), safeRepoName);
            log.warn(
                    "Backfill failed with transient error, repository in cooldown: repo={}, errorType={}",
                    safeRepoName,
                    e.getClass().getSimpleName());
        } else {
            // Other error types - log but don't apply cooldown
            // (could be auth errors, not found, etc. which won't resolve with time)
            log.error(
                    "Backfill failed with non-transient error: repo={}, errorType={}",
                    safeRepoName,
                    e.getClass().getSimpleName(),
                    e);
        }
    }

    /**
     * Resolves the effective pull request page size for backfill.
     *
     * <p>Base sizing follows rate-limit-aware adaptation. Additionally, when a repository has
     * consecutive transient failures we reduce PR page size further so large payloads can progress
     * instead of repeatedly timing out and entering cooldown.
     */
    private int resolveBackfillPrPageSize(Long scopeId, Long syncTargetId) {
        int rateLimitAdjusted = adaptPageSize(
                syncProperties.backfillPrPageSize(), graphQlClientProvider.getRateLimitRemaining(scopeId));
        int failures = consecutiveFailures.getOrDefault(syncTargetId, 0);

        if (failures >= MAX_CONSECUTIVE_FAILURES) {
            return Math.max(1, rateLimitAdjusted / 4);
        }
        if (failures > 0) {
            return Math.max(2, rateLimitAdjusted / 2);
        }
        return rateLimitAdjusted;
    }

    /**
     * Signals that backfill hit a transient error that the client's repeats did not pass, so the caller should apply
     * repository-level cooldown.
     */
    static class BackfillTransientException extends RuntimeException {

        @Serial
        private static final long serialVersionUID = 1L;

        BackfillTransientException(String message, @Nullable Throwable cause) {
            super(message, cause);
        }
    }
}
