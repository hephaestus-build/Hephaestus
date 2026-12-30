package de.tum.cit.aet.hephaestus.work.integrations.github.sync.backfill;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier.rethrowIfStopped;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.DEFAULT_PAGE_SIZE;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.adaptPageSize;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.work.activity.spi.ActivityLedgerRepair;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlErrorUtils;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubTimelineRecorder;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHIssueConnection;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestConnection;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.dto.EmbeddedCommentsDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.dto.IssueWithComments;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.DiscussionReads;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.GitHubClosingIssueClient;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.GitHubPullRequestProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.GitHubPullRequestSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.EmbeddedReviewThreadsDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.EmbeddedReviewsDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.PullRequestWithReviewThreads;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview.GitHubPullRequestReviewProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview.GitHubPullRequestReviewSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment.GitHubPullRequestReviewCommentSyncService;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.BackfillStateProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncPass;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import java.io.Serial;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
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
public class GitHubHistoricalBackfillService {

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
    private final BackfillStateProvider backfillStateProvider;
    private final SyncSchedulerProperties syncSchedulerProperties;
    private final GitHubSyncProperties syncProperties;
    private final GitHubGraphQlClientProvider graphQlClientProvider;
    private final GitHubExceptionClassifier exceptionClassifier;
    private final GitHubIssueProcessor issueProcessor;
    private final GitHubTimelineRecorder timelines;
    private final GitHubIssueCommentProcessor issueCommentProcessor;
    private final GitHubPullRequestProcessor prProcessor;
    private final GitHubClosingIssueClient closingIssueClient;
    private final GitHubPullRequestReviewProcessor reviewProcessor;
    private final GitHubPullRequestReviewSyncService reviewSyncService;
    private final GitHubPullRequestReviewCommentSyncService reviewCommentSyncService;
    private final GitHubIssueCommentSyncService issueCommentSyncService;
    private final PullRequestRepository pullRequestRepository;
    private final RepositoryRepository repositoryRepository;
    private final ActivityLedgerRepair activityLedgerRepair;
    private final GitHubBackfillRepair backfillRepair;
    private final SourceWrites sourceWrites;
    private final Executor monitoringExecutor;

    public GitHubHistoricalBackfillService(
            SyncTargetProvider syncTargetProvider,
            BackfillStateProvider backfillStateProvider,
            SyncSchedulerProperties syncSchedulerProperties,
            GitHubSyncProperties syncProperties,
            GitHubGraphQlClientProvider graphQlClientProvider,
            GitHubExceptionClassifier exceptionClassifier,
            GitHubIssueProcessor issueProcessor,
            GitHubIssueCommentProcessor issueCommentProcessor,
            GitHubPullRequestProcessor prProcessor,
            GitHubClosingIssueClient closingIssueClient,
            GitHubPullRequestReviewProcessor reviewProcessor,
            GitHubPullRequestReviewSyncService reviewSyncService,
            GitHubPullRequestReviewCommentSyncService reviewCommentSyncService,
            GitHubIssueCommentSyncService issueCommentSyncService,
            PullRequestRepository pullRequestRepository,
            RepositoryRepository repositoryRepository,
            SourceWrites sourceWrites,
            @Qualifier("monitoringExecutor") Executor monitoringExecutor,
            ActivityLedgerRepair activityLedgerRepair,
            GitHubBackfillRepair backfillRepair,
            GitHubTimelineRecorder timelines) {
        this.syncTargetProvider = syncTargetProvider;
        this.backfillStateProvider = backfillStateProvider;
        this.syncSchedulerProperties = syncSchedulerProperties;
        this.syncProperties = syncProperties;
        this.graphQlClientProvider = graphQlClientProvider;
        this.exceptionClassifier = exceptionClassifier;
        this.issueProcessor = issueProcessor;
        this.timelines = timelines;
        this.issueCommentProcessor = issueCommentProcessor;
        this.prProcessor = prProcessor;
        this.closingIssueClient = closingIssueClient;
        this.reviewProcessor = reviewProcessor;
        this.reviewSyncService = reviewSyncService;
        this.reviewCommentSyncService = reviewCommentSyncService;
        this.issueCommentSyncService = issueCommentSyncService;
        this.pullRequestRepository = pullRequestRepository;
        this.repositoryRepository = repositoryRepository;
        this.sourceWrites = sourceWrites;
        this.monitoringExecutor = monitoringExecutor;
        this.activityLedgerRepair = activityLedgerRepair;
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
                                        backfillSession(
                                                session, backfillProps, repositoriesProcessed, pendingRepositories);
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

            backfillStateProvider.updateIssueBackfillState(
                    syncTargetId, issueHighWaterMark, issueCheckpoint, Instant.now());

            if (!issueResult.hasMore()) {
                log.info(
                        "Issue backfill complete: repo={}, issuesSynced={}, starting pull requests",
                        safeRepoName,
                        totalIssuesSynced);
            }
        } else if (!issueResult.hasMore() && isIssueFirstBatch) {
            // No issues found at all - mark issue backfill as complete with 0
            backfillStateProvider.updateIssueBackfillState(syncTargetId, 0, 0, Instant.now());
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
                var status = readDiscussion(scopeId, pull);
                if (Thread.currentThread().isInterrupted() || status == SyncResult.Status.ABORTED_RATE_LIMIT) break;
                if (status == SyncResult.Status.COMPLETED) {
                    sourceWrites.write(grant, () -> {
                        pullRequestRepository.recordDiscussionRead(pull.getId(), true);
                        return null;
                    });
                } else {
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
                backfillStateProvider.updatePullRequestBackfillState(
                        syncTargetId,
                        isPullRequestFirstBatch ? result.maxNumber() : null,
                        result.minNumber(),
                        Instant.now());
            }
        }
        if (issuesComplete && pullRequestsComplete) {
            try {
                activityLedgerRepair.reconcileRepository(scopeId, repositoryId);
            } catch (ConnectionEndedException | SyncRunLostException e) {
                throw e;
            } catch (RuntimeException e) {
                log.warn("Activity ledger repair failed: workspaceId={}, repositoryId={}", scopeId, repositoryId, e);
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
            backfillStateProvider.updateSyncCursor(
                    target.id(), SyncCursorKind.PULL_REQUEST, next == 0 ? null : DISCUSSIONS);
            backfillStateProvider.updatePullRequestBackfillState(target.id(), highWater, next, Instant.now());
            return null;
        });
    }

    private boolean canReadDiscussion(long scopeId) {
        return !Thread.currentThread().isInterrupted()
                && graphQlClientProvider.getRateLimitRemaining(scopeId)
                        >= syncSchedulerProperties.backfill().rateLimitThreshold()
                && !graphQlClientProvider.isRateLimitCritical(scopeId);
    }

    private SyncResult.Status readDiscussion(long scopeId, PullRequest pull) {
        var reviews = reviewSyncService.syncForPullRequest(scopeId, pull);
        if (reviews.status() != SyncResult.Status.COMPLETED) return reviews.status();
        if (!canReadDiscussion(scopeId)) return SyncResult.Status.ABORTED_RATE_LIMIT;
        var threads = reviewCommentSyncService.syncRemainingThreads(scopeId, pull, null);
        if (threads.status() != SyncResult.Status.COMPLETED) return threads.status();
        if (!canReadDiscussion(scopeId)) return SyncResult.Status.ABORTED_RATE_LIMIT;
        return issueCommentSyncService
                .syncRemainingComments(scopeId, pull, null)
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
                IssuePageResult pageResult = processIssuesPage(
                        pageGrant,
                        connection,
                        scopeId,
                        repositoryId,
                        syncTargetId,
                        hasMore ? nextCursor : null,
                        fetchedAt);
                totalIssuesSynced += pageResult.issueCount();
                totalCommentsSynced += pageResult.commentCount();
                // Track min/max across pages (sync goes newest to oldest by CREATED_AT DESC)
                if (pageResult.issueCount() > 0) {
                    batchMinNumber = Math.min(batchMinNumber, pageResult.minNumber());
                    batchMaxNumber = Math.max(batchMaxNumber, pageResult.maxNumber());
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
        int totalReviewsSynced = 0;
        int totalReviewCommentsSynced = 0;
        int totalCommentsSynced = 0;
        int batchMinNumber = Integer.MAX_VALUE;
        int batchMaxNumber = Integer.MIN_VALUE;
        boolean hasMore = true;
        int pageCount = 0;
        int reportedTotalCount = -1;
        List<PullRequestWithReviewCursor> allPrsNeedingReviewPagination = new ArrayList<>();
        List<ListToFinish> listsToFinish = new ArrayList<>();
        DiscussionReads discussionReads = new DiscussionReads();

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
                GitHubPullRequestSyncService.omitUnansweredRollups(connection, response);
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
                PullRequestPageResult pageResult = processPullRequestsPage(
                        pageGrant,
                        connection,
                        scopeId,
                        repositoryId,
                        syncTargetId,
                        hasMore ? nextCursor : null,
                        fetchedAt,
                        discussionReads);
                totalPRsSynced += pageResult.prCount();
                totalReviewsSynced += pageResult.reviewCount();
                totalReviewCommentsSynced += pageResult.reviewCommentCount();
                totalCommentsSynced += pageResult.commentCount();
                // Track min/max across pages (sync goes newest to oldest by CREATED_AT DESC)
                if (pageResult.prCount() > 0) {
                    batchMinNumber = Math.min(batchMinNumber, pageResult.minNumber());
                    batchMaxNumber = Math.max(batchMaxNumber, pageResult.maxNumber());
                }

                // Collect PRs that need additional review pagination (more than 50 reviews)
                allPrsNeedingReviewPagination.addAll(pageResult.prsNeedingReviewPagination());
                listsToFinish.addAll(pageResult.listsToFinish());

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

        // Fetch remaining reviews for PRs with >50 reviews (using cursor for efficient continuation)
        // This happens OUTSIDE the transaction to avoid long-running transactions during API calls
        if (!allPrsNeedingReviewPagination.isEmpty()) {
            log.debug(
                    "Fetching additional reviews for PRs with pagination: repo={}, prCount={}",
                    sanitizeForLog(repoNameForLog),
                    allPrsNeedingReviewPagination.size());
            int processedPrs = 0;
            for (PullRequestWithReviewCursor prWithCursor : allPrsNeedingReviewPagination) {
                if (discussionReads.rateLimited()) break;
                // Check for interrupt (e.g., during application shutdown)
                if (Thread.interrupted()) {
                    log.info(
                            "Review pagination interrupted (shutdown requested): repo={}, processed={}/{}, preserving"
                                    + " interrupt status",
                            sanitizeForLog(repoNameForLog),
                            processedPrs,
                            allPrsNeedingReviewPagination.size());
                    Thread.currentThread().interrupt();
                    break;
                }
                processedPrs++;
                try {
                    SyncResult read = reviewSyncService.syncRemainingReviews(
                            scopeId,
                            prWithCursor.pullRequest(),
                            prWithCursor.reviewCursor(),
                            prWithCursor.inlineCount());
                    totalReviewsSynced += read.count();
                    discussionReads.record(
                            Objects.requireNonNull(prWithCursor.pullRequest().getId()), read);
                    if (read.count() > 0) {
                        log.debug(
                                "Fetched additional reviews: prNumber={}, additionalReviews={}",
                                prWithCursor.pullRequest().getNumber(),
                                read.count());
                    }
                } catch (Exception e) {
                    stopDiscussionIfNeeded(e, grant, discussionReads);
                    log.warn(
                            "Failed to fetch additional reviews for PR #{}: {}",
                            prWithCursor.pullRequest().getNumber(),
                            e.getClass().getSimpleName());
                    discussionReads.record(
                            Objects.requireNonNull(prWithCursor.pullRequest().getId()),
                            SyncResult.completedWithWarnings(0));
                }
            }
        }

        // The lists past their first page, outside the page's transaction. The scan's cursor has moved on, so a list
        // that stops here stays recorded as not read whole, and capture says so.
        for (ListToFinish list : listsToFinish) {
            if (Thread.currentThread().isInterrupted() || discussionReads.rateLimited()) break;
            PullRequest pr = pullRequestRepository
                    .findByIdWithRepository(list.pullRequestId())
                    .orElse(null);
            if (pr == null) continue;
            try {
                SyncResult read = list.threads()
                        ? reviewCommentSyncService.syncRemainingThreads(scopeId, pr, list.cursor())
                        : issueCommentSyncService.syncRemainingComments(scopeId, pr, list.cursor());
                if (list.threads()) totalReviewCommentsSynced += read.count();
                else totalCommentsSynced += read.count();
                discussionReads.record(list.pullRequestId(), read);
            } catch (Exception e) {
                stopDiscussionIfNeeded(e, grant, discussionReads);
                exceptionClassifier.recordFailure(e);
                log.warn(
                        "Failed to finish a list of PR #{}: {}",
                        pr.getNumber(),
                        e.getClass().getSimpleName());
                discussionReads.record(list.pullRequestId(), SyncResult.completedWithWarnings(0));
            }
        }
        settle(grant, discussionReads);

        // Normalize min/max if no items were processed
        if (totalPRsSynced == 0) {
            batchMinNumber = 0;
            batchMaxNumber = 0;
        }

        if (totalPRsSynced > 0) {
            log.debug(
                    "Backfill PRs batch complete: repo={}, prs={}, reviews={}, reviewComments={}, comments={},"
                            + " numberRange=[#{}..#{}], prsWithReviewPagination={}",
                    sanitizeForLog(repoNameForLog),
                    totalPRsSynced,
                    totalReviewsSynced,
                    totalReviewCommentsSynced,
                    totalCommentsSynced,
                    batchMinNumber,
                    batchMaxNumber,
                    allPrsNeedingReviewPagination.size());
        }

        return new BackfillBatchResult(
                totalPRsSynced,
                totalReviewsSynced + totalReviewCommentsSynced + totalCommentsSynced,
                hasMore,
                batchMinNumber,
                batchMaxNumber);
    }

    private void stopDiscussionIfNeeded(Exception failure, SourceGrant grant, DiscussionReads reads) {
        try {
            rethrowIfStopped(failure);
        } catch (InstallationNotFoundException | InstallationRefusedException stop) {
            settle(grant, reads);
            throw stop;
        }
    }

    private void settle(SourceGrant grant, DiscussionReads reads) {
        sourceWrites.write(grant, () -> {
            reads.settle(pullRequestRepository);
            return null;
        });
    }

    /**
     * Processes a page of issues and their embedded comments within a transaction.
     * <p>
     * Accepts repositoryId rather than a Repository entity to avoid LazyInitializationException: the
     * Repository is fetched inside the transaction with its organization eagerly loaded, so it stays
     * attached to the persistence context when the processor accesses lazy associations.
     * <p>
     * Cursor persistence is also done inside this transaction to ensure atomicity.
     * If data processing succeeds but cursor update fails (or vice versa), both are rolled back.
     * This prevents duplicate processing on restart.
     *
     * @param grant        the connection that authorized the page
     * @param connection   the GraphQL connection with issue nodes
     * @param scopeId      the scope ID for processing context
     * @param repositoryId the repository ID (NOT the entity, to avoid detached entity issues)
     * @param syncTargetId the sync target ID for cursor persistence
     * @param nextCursor   the cursor to persist (null to clear cursor when page is complete)
     * @param fetchedAt    when the page was asked for
     * @return result containing counts of issues and comments processed
     */
    private IssuePageResult processIssuesPage(
            SourceGrant grant,
            GHIssueConnection connection,
            Long scopeId,
            Long repositoryId,
            Long syncTargetId,
            @Nullable String nextCursor,
            Instant fetchedAt) {
        return sourceWrites.write(grant, () -> {
            // Fetch repository INSIDE the transaction with organization eagerly loaded.
            // This ensures the entity is attached and lazy associations can be accessed.
            Repository repository = repositoryRepository
                    .findByIdWithOrganization(repositoryId)
                    .orElseThrow(() -> new IllegalStateException(
                            "Repository not found during backfill processing: id=" + repositoryId));

            ProcessingContext context = ProcessingContext.forSync(scopeId, repository, IdentityProviderType.GITHUB)
                    .withObservedAt(fetchedAt);
            int issueCount = 0;
            int commentCount = 0;
            int minNumber = Integer.MAX_VALUE;
            int maxNumber = Integer.MIN_VALUE;

            for (var node : connection.getNodes()) {
                IssueWithComments issueData = IssueWithComments.fromIssue(node);
                if (issueData != null && issueData.issue() != null) {
                    Issue processed = issueProcessor.process(issueData.issue(), context);
                    if (processed != null) {
                        timelines.record(processed, issueData.timeline(), context);
                        issueCount++;
                        // Track min/max for progress visibility
                        int number = processed.getNumber();
                        minNumber = Math.min(minNumber, number);
                        maxNumber = Math.max(maxNumber, number);

                        EmbeddedCommentsDTO embeddedComments = issueData.embeddedComments();
                        for (var commentDto : embeddedComments.comments()) {
                            if (issueCommentProcessor.process(
                                            commentDto, processed.getNumber(), context, CommentRead.UNCONFIRMED)
                                    != null) {
                                commentCount++;
                            }
                        }

                        // Note: Historical backfill fetches first 10 comments per issue.
                        // If an issue has more than 10 comments (needsPagination() returns true),
                        // those additional comments will be synced during the regular incremental
                        // sync which runs more frequently. This is an acceptable tradeoff to keep
                        // backfill simple and avoid additional API calls during historical sync.
                    }
                }
            }

            // Persist cursor INSIDE the same transaction as data processing.
            // This ensures atomicity: either both data AND cursor are saved, or neither.
            backfillStateProvider.updateSyncCursor(syncTargetId, SyncCursorKind.ISSUE, nextCursor);

            // Normalize min/max if no items were processed
            if (issueCount == 0) {
                minNumber = 0;
                maxNumber = 0;
            }

            return new IssuePageResult(issueCount, commentCount, minNumber, maxNumber);
        });
    }

    /**
     * Processes a page of pull requests and their embedded reviews/comments within a transaction.
     * <p>
     * Accepts repositoryId rather than a Repository entity to avoid LazyInitializationException: the
     * Repository is fetched inside the transaction with its organization eagerly loaded, so it stays
     * attached to the persistence context when the processor accesses lazy associations.
     * <p>
     * Cursor persistence is also done inside this transaction to ensure atomicity.
     * If data processing succeeds but cursor update fails (or vice versa), both are rolled back.
     * This prevents duplicate processing on restart.
     *
     * @param grant        the connection that authorized the page
     * @param connection   the GraphQL connection with PR nodes
     * @param scopeId      the scope ID for processing context
     * @param repositoryId the repository ID (NOT the entity, to avoid detached entity issues)
     * @param syncTargetId the sync target ID for cursor persistence
     * @param nextCursor   the cursor to persist (null to clear cursor when page is complete)
     * @param fetchedAt    when the page was asked for
     * @return result containing counts of PRs, reviews, and review comments processed
     */
    private PullRequestPageResult processPullRequestsPage(
            SourceGrant grant,
            GHPullRequestConnection connection,
            Long scopeId,
            Long repositoryId,
            Long syncTargetId,
            @Nullable String nextCursor,
            Instant fetchedAt,
            DiscussionReads discussionReads) {
        // The remaining comments of every embedded thread are read from GitHub before the page's transaction opens,
        // so that transaction only writes the page and its cursor.
        List<PullRequestWithReviewThreads> pullRequests = new ArrayList<>();
        Map<String, SyncResult.Status> threadReads = new HashMap<>();
        for (var node : connection.getNodes()) {
            closingIssueClient.completeReferences(scopeId, node);
            PullRequestWithReviewThreads prData = PullRequestWithReviewThreads.fromPullRequest(node);
            if (prData == null || prData.pullRequest() == null) {
                continue;
            }
            pullRequests.add(prData);
            for (var thread : prData.embeddedReviewThreads().threads()) {
                threadReads.put(thread.nodeId(), reviewCommentSyncService.completeThreadComments(thread, scopeId));
            }
        }
        return sourceWrites.write(grant, () -> {
            // Fetch repository INSIDE the transaction with organization eagerly loaded.
            // This ensures the entity is attached and lazy associations can be accessed.
            Repository repository = repositoryRepository
                    .findByIdWithOrganization(repositoryId)
                    .orElseThrow(() -> new IllegalStateException(
                            "Repository not found during backfill processing: id=" + repositoryId));

            ProcessingContext context = ProcessingContext.forSync(scopeId, repository, IdentityProviderType.GITHUB)
                    .withObservedAt(fetchedAt);
            int prCount = 0;
            int reviewCount = 0;
            int reviewCommentCount = 0;
            int commentCount = 0;
            int minNumber = Integer.MAX_VALUE;
            int maxNumber = Integer.MIN_VALUE;
            List<PullRequestWithReviewCursor> prsNeedingReviewPagination = new ArrayList<>();
            List<ListToFinish> listsToFinish = new ArrayList<>();

            for (PullRequestWithReviewThreads prData : pullRequests) {
                {
                    PullRequest processed = prProcessor.process(prData.pullRequest(), context);
                    if (processed != null) {
                        timelines.record(processed, prData.timeline(), context);
                        prCount++;
                        // Track min/max for progress visibility
                        int number = processed.getNumber();
                        minNumber = Math.min(minNumber, number);
                        maxNumber = Math.max(maxNumber, number);

                        // Process embedded conversation comments (first 10 per PR in historical query).
                        // Same IssueComment entity and processor as issue comments — repository.issues
                        // excludes PRs, so backfill is the only place a backfilled repo can pick these up.
                        EmbeddedCommentsDTO embeddedComments = prData.embeddedComments();
                        for (var commentDto : embeddedComments.comments()) {
                            if (issueCommentProcessor.process(
                                            commentDto, processed.getNumber(), context, CommentRead.UNCONFIRMED)
                                    != null) {
                                commentCount++;
                            }
                        }

                        if (embeddedComments.needsPagination()) {
                            listsToFinish.add(new ListToFinish(
                                    processed.getId(), Objects.requireNonNull(embeddedComments.endCursor()), false));
                        }

                        // Process embedded reviews (first 50 per PR in historical query)
                        // Pass context to enable activity event creation
                        EmbeddedReviewsDTO embeddedReviews = prData.embeddedReviews();
                        for (var reviewDto : embeddedReviews.reviews()) {
                            if (reviewProcessor.process(reviewDto, processed.getId(), context) != null) {
                                reviewCount++;
                            }
                        }

                        // Track PRs that need additional review pagination (with cursor for efficient continuation)
                        if (embeddedReviews.needsPagination()) {
                            prsNeedingReviewPagination.add(new PullRequestWithReviewCursor(
                                    processed,
                                    Objects.requireNonNull(embeddedReviews.endCursor()),
                                    embeddedReviews.reviews().size()));
                        }

                        // Process embedded review threads and their comments
                        EmbeddedReviewThreadsDTO embeddedThreads = prData.embeddedReviewThreads();
                        boolean threadsWhole = true;
                        for (var thread : embeddedThreads.threads()) {
                            var read = reviewCommentSyncService.processThread(
                                    thread,
                                    processed,
                                    scopeId,
                                    threadReads.getOrDefault(thread.nodeId(), SyncResult.Status.COMPLETED));
                            reviewCommentCount += read.comments();
                            threadsWhole &= read.whole();
                            if (!read.whole()) discussionReads.stop(processed.getId(), read.read());
                        }
                        if (embeddedThreads.needsPagination()) {
                            listsToFinish.add(new ListToFinish(
                                    processed.getId(), Objects.requireNonNull(embeddedThreads.endCursor()), true));
                        }
                        boolean moreToRead = embeddedComments.needsPagination()
                                || embeddedReviews.needsPagination()
                                || embeddedThreads.needsPagination();
                        if (embeddedComments.needsPagination()) discussionReads.expect(processed.getId());
                        if (embeddedReviews.needsPagination()) discussionReads.expect(processed.getId());
                        if (embeddedThreads.needsPagination()) discussionReads.expect(processed.getId());
                        pullRequestRepository.recordDiscussionRead(processed.getId(), threadsWhole && !moreToRead);
                    }
                }
            }

            // The token can be refused before the follow-up reads return. Resume at the discussion
            // phase even if the caller never gets to save its batch result.
            int pending = nextCursor == null ? nextDiscussion(repositoryId) : 0;
            if (pending > 0) {
                backfillStateProvider.updatePullRequestBackfillState(syncTargetId, null, pending, Instant.now());
            }
            backfillStateProvider.updateSyncCursor(
                    syncTargetId, SyncCursorKind.PULL_REQUEST, pending > 0 ? DISCUSSIONS : nextCursor);

            // Normalize min/max if no items were processed
            if (prCount == 0) {
                minNumber = 0;
                maxNumber = 0;
            }

            return new PullRequestPageResult(
                    prCount,
                    reviewCount,
                    reviewCommentCount,
                    commentCount,
                    prsNeedingReviewPagination,
                    listsToFinish,
                    minNumber,
                    maxNumber);
        });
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

    /** Repairs ledger gaps and reopens provider-confirmed gaps through the existing admin backfill action. */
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
     * Result of processing a page of issues with embedded comments.
     *
     * @param issueCount   number of issues processed
     * @param commentCount number of comments processed
     * @param minNumber    lowest issue number in this page
     * @param maxNumber    highest issue number in this page
     */
    private record IssuePageResult(int issueCount, int commentCount, int minNumber, int maxNumber) {}

    /**
     * Container for PRs that need additional review pagination.
     */
    private record PullRequestWithReviewCursor(PullRequest pullRequest, String reviewCursor, int inlineCount) {}

    /**
     * Result of processing a page of pull requests with embedded reviews and comments.
     *
     * @param prCount                      number of PRs processed
     * @param reviewCount                  number of reviews processed
     * @param reviewCommentCount           number of review comments processed
     * @param prsNeedingReviewPagination   PRs that have more reviews to fetch
     * @param minNumber                    lowest PR number in this page
     * @param maxNumber                    highest PR number in this page
     */
    private record PullRequestPageResult(
            int prCount,
            int reviewCount,
            int reviewCommentCount,
            int commentCount,
            List<PullRequestWithReviewCursor> prsNeedingReviewPagination,
            List<ListToFinish> listsToFinish,
            int minNumber,
            int maxNumber) {}

    /** A work item's threads or conversation comments past their embedded first page. */
    private record ListToFinish(long pullRequestId, String cursor, boolean threads) {}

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
         * RepositoryToMonitor} entity's mirrored fields, without an extra {@link #getProgress} lookup.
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
