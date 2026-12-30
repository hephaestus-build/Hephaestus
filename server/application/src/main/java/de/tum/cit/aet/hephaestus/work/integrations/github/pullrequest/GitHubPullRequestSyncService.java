package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier.rethrowIfStopped;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.MAX_PAGINATION_PAGES;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.PR_SYNC_PAGE_SIZE;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.adaptPageSize;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Gap;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Timeout;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Waiter;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.ExponentialBackoff;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier.Category;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlSyncCoordinator.GraphQlClassificationContext;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubTimeline;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubTimelineRecorder;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads.Query;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHIssueConnection;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequest;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestConnection;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.dto.EmbeddedCommentsDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.EmbeddedReviewThreadsDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.EmbeddedReviewsDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.GitHubReviewThreadDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.PullRequestWithReviewThreads;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview.GitHubPullRequestReviewSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview.dto.GitHubPullRequestReviewEventDTO.GitHubReviewDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment.GitHubPullRequestReviewCommentSyncService;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.domain.Limit;
import org.springframework.graphql.ResponseError;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;

/**
 * Service for synchronizing GitHub pull requests via GraphQL API.
 * <p>
 * This service fetches PRs using typed GraphQL models and delegates persistence
 * to GitHubPullRequestProcessor. Conversation comments, reviews, and review threads
 * (with comments) are fetched inline with PRs to avoid N+1 query patterns - only PRs
 * with more than 10 conversation comments, 10 reviews, or 10 review threads require
 * additional API calls for pagination.
 * <p>
 * Conversation (top-level) comments are the same IssueComment entity as issue comments and are
 * persisted through the same GitHubIssueCommentProcessor. They must be fetched here because
 * GitHub's {@code repository.issues} connection - the issue sync's source - excludes pull requests,
 * so this is the only sync path that can observe them.
 * <p>
 * A window with more changed pull requests than one run may read stops at the page cap. The result then carries the
 * cursor where the next run resumes the window, so that each run reads further into it.
 * <p>
 * Supports incremental sync via client-side filtering. Since GitHub's GraphQL API
 * doesn't support filterBy for pull requests, we implement incremental sync by:
 * 1. Fetching PRs ordered by updatedAt DESC
 * 2. Stopping pagination when we encounter a PR with updatedAt older than the last sync timestamp
 */
@Service
@RequiredArgsConstructor
public class GitHubPullRequestSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitHubPullRequestSyncService.class);
    private static final String QUERY_DOCUMENT = "GetRepositoryPullRequests";

    private final RepositoryRepository repositoryRepository;
    private final PullRequestRepository pullRequestRepository;
    private final GitHubGraphQlClientProvider graphQlClientProvider;
    private final GitHubPullRequestProcessor pullRequestProcessor;
    private final GitHubTimelineRecorder timelines;
    private final GitHubClosingIssueClient closingIssueClient;
    private final GitHubPullRequestReviewSyncService reviewSyncService;
    private final GitHubPullRequestReviewCommentSyncService reviewCommentSyncService;
    private final GitHubIssueCommentProcessor issueCommentProcessor;
    private final GitHubIssueCommentSyncService issueCommentSyncService;
    private final SourceWrites sourceWrites;
    private final GitHubSyncProperties syncProperties;
    private final SyncSchedulerProperties syncSchedulerProperties;
    private final GitHubExceptionClassifier exceptionClassifier;
    private final GitHubGraphQlSyncCoordinator graphQlSyncHelper;
    private final GitHubReads reads;

    private static final int MAX_RETRY_ATTEMPTS = 3;

    private static final int MAX_PULL_REQUEST_REREADS = 20;

    /**
     * PRs needing additional review pagination. Stores PR ID rather than an entity reference so
     * the reference survives if the creating transaction rolls back.
     */
    private record PullRequestWithReviewCursor(Long pullRequestId, String reviewCursor, int inlineCount) {}

    /**
     * PRs needing additional review thread/comment pagination. Stores PR ID rather than an
     * entity reference to survive transaction rollbacks.
     */
    private record PullRequestWithThreadCursor(Long pullRequestId, String threadCursor) {}

    /**
     * PRs needing additional conversation comment pagination. Stores PR ID rather than an entity
     * reference to survive transaction rollbacks.
     */
    private record PullRequestWithCommentCursor(Long pullRequestId, String commentCursor) {}

    /**
     * Synchronizes the pull requests of a repository that changed since the buffered watermark, or within the
     * configured timeframe on the first sync. GitHub's GraphQL API has no {@code filterBy} for pull requests, so
     * pagination stops at the first pull request older than that bound.
     *
     * @param scopeId           the scope ID for authentication
     * @param repositoryId      the repository ID to sync pull requests for
     * @param resumeCursor      where an open window resumes (null to start at the newest pull request)
     * @param lastSyncTimestamp the timestamp of the last sync for incremental sync (null for the initial sync timeframe)
     * @return the pass's outcome, and where the next run resumes a capped window
     */
    public RecentSyncResult syncForRepository(
            Long scopeId, Long repositoryId, @Nullable String resumeCursor, @Nullable Instant lastSyncTimestamp) {
        Repository repository = repositoryRepository.findById(repositoryId).orElse(null);
        if (repository == null) {
            log.debug("Skipped pull request sync: reason=repositoryNotFound, repoId={}", repositoryId);
            return new RecentSyncResult(SyncResult.completed(0), null);
        }

        String nameWithOwner = repository.getNameWithOwner();
        String safeNameWithOwner = Objects.requireNonNullElse(sanitizeForLog(nameWithOwner), "<unknown>");
        Optional<RepositoryOwnerAndName> parsedName = GitHubRepositoryNameParser.parse(nameWithOwner);
        if (parsedName.isEmpty()) {
            log.warn("Skipped pull request sync: reason=invalidRepoNameFormat, repoName={}", safeNameWithOwner);
            return new RecentSyncResult(SyncResult.completed(0), null);
        }
        RepositoryOwnerAndName ownerAndName = parsedName.get();

        SourceGrant grant = sourceWrites.begin(scopeId, IntegrationKind.GITHUB);
        // Use extended timeout for PR sync — PR queries are complex (nested reviews,
        // labels, assignees) and large repositories like Artemis consistently hit the
        // standard 30s timeout, triggering retries that waste rate limit budget.
        HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, syncProperties.extendedGraphqlTimeout());

        Instant effectiveSyncTimestamp;
        if (lastSyncTimestamp != null) {
            // The overlap includes updates whose provider clock is behind the recorded watermark.
            effectiveSyncTimestamp = lastSyncTimestamp.minus(syncProperties.incrementalSyncBuffer());
            log.info(
                    "Starting incremental PR sync: repoName={}, since={}, buffer={}",
                    safeNameWithOwner,
                    effectiveSyncTimestamp,
                    syncProperties.incrementalSyncBuffer());
        } else {
            effectiveSyncTimestamp = OffsetDateTime.now(ZoneOffset.UTC)
                    .minusDays(syncSchedulerProperties.timeframeDays())
                    .toInstant();
            log.info(
                    "Starting first PR sync with timeframe fallback: repoName={}, timeframeDays={}, since={}",
                    safeNameWithOwner,
                    syncSchedulerProperties.timeframeDays(),
                    effectiveSyncTimestamp);
        }

        // Probe the newest PR's updatedAt before running the expensive full query. Mirrors the
        // issue-sync totalCount probe (~1 point vs ~59). A resumed cursor means there are still pages to read.
        if (resumeCursor == null) {
            if (!hasPullRequestsUpdatedSince(client, ownerAndName, effectiveSyncTimestamp, safeNameWithOwner)) {
                log.info(
                        "Skipped PR sync: reason=noUpdatedPullRequests, repoName={}, since={}",
                        safeNameWithOwner,
                        effectiveSyncTimestamp);
                return new RecentSyncResult(SyncResult.completed(0), null);
            }
        }

        int totalPRsSynced = 0;
        int totalReviewsSynced = 0;
        int totalReviewCommentsSynced = 0;
        int totalCommentsSynced = 0;
        int reportedTotalCount = -1;
        List<PullRequestWithReviewCursor> prsNeedingReviewPagination = new ArrayList<>();
        List<PullRequestWithThreadCursor> prsNeedingThreadPagination = new ArrayList<>();
        DiscussionReads discussionReads = new DiscussionReads();
        List<PullRequestWithCommentCursor> prsNeedingCommentPagination = new ArrayList<>();
        String cursor = resumeCursor;
        boolean hasMore = true;
        int pageCount = 0;
        int retryAttempt = 0;
        boolean resuming = resumeCursor != null;
        boolean stoppedByIncrementalSync = false;
        SyncResult.Status abortReason = null; // null means completed successfully
        boolean capped = false;

        if (resumeCursor != null) {
            log.info(
                    "Resuming pull request sync from checkpoint: repoName={}, cursor={}",
                    safeNameWithOwner,
                    resumeCursor.substring(0, Math.min(20, resumeCursor.length())) + "...");
        }

        while (hasMore) {
            pageCount++;
            if (pageCount > MAX_PAGINATION_PAGES) {
                log.warn(
                        "Reached maximum pagination limit for pull requests: repoName={}, limit={}",
                        safeNameWithOwner,
                        MAX_PAGINATION_PAGES);
                abortReason = SyncResult.Status.ABORTED_ERROR;
                capped = true;
                break;
            }

            try {
                SourceGrant pageGrant = sourceWrites.renewed(grant);
                final Instant fetchedAt = Instant.now();
                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(QUERY_DOCUMENT)
                        .variable("owner", ownerAndName.owner())
                        .variable("name", ownerAndName.name())
                        .variable(
                                "first",
                                adaptPageSize(PR_SYNC_PAGE_SIZE, graphQlClientProvider.getRateLimitRemaining(scopeId)))
                        .variable("after", cursor));

                if (response == null || !response.isValid()) {
                    ClassificationResult classification = graphQlSyncHelper.classifyGraphQlErrors(response);
                    if (classification != null) {
                        if (graphQlSyncHelper.handleGraphQlClassification(new GraphQlClassificationContext(
                                classification,
                                retryAttempt,
                                MAX_RETRY_ATTEMPTS,
                                "pull request sync",
                                "repoName",
                                safeNameWithOwner,
                                log))) {
                            retryAttempt++;
                            continue;
                        }
                        abortReason = classification.category() == Category.RATE_LIMITED
                                ? SyncResult.Status.ABORTED_RATE_LIMIT
                                : SyncResult.Status.ABORTED_ERROR;
                        break;
                    }
                    log.warn(
                            "Invalid GraphQL response for pull requests: repoName={}, errors={}",
                            safeNameWithOwner,
                            response != null ? response.getErrors() : "null");
                    abortReason = SyncResult.Status.ABORTED_ERROR;
                    break;
                }

                if (graphQlClientProvider.isRateLimitCritical(scopeId)) {
                    if (!graphQlSyncHelper.waitForRateLimitIfNeeded(
                            scopeId, "pull request sync", "repoName", safeNameWithOwner, log)) {
                        abortReason = SyncResult.Status.ABORTED_RATE_LIMIT;
                        break;
                    }
                }

                GHPullRequestConnection connection =
                        response.field("repository.pullRequests").toEntity(GHPullRequestConnection.class);

                if (connection == null
                        || connection.getNodes() == null
                        || connection.getNodes().isEmpty()) {
                    break;
                }

                if (reportedTotalCount < 0) {
                    reportedTotalCount = connection.getTotalCount();
                }

                // The remaining comments of every embedded thread are read from GitHub before the page's
                // transaction opens, so that transaction only writes.
                List<PullRequestWithReviewThreads> pullRequests = new ArrayList<>();
                Map<String, SyncResult.Status> threadReads = new HashMap<>();
                omitUnansweredRollups(connection, response);
                for (var graphQlPullRequest : connection.getNodes()) {
                    closingIssueClient.completeReferences(scopeId, graphQlPullRequest);
                    PullRequestWithReviewThreads prWithReviews =
                            PullRequestWithReviewThreads.fromPullRequest(graphQlPullRequest);
                    if (prWithReviews == null || prWithReviews.pullRequest() == null) {
                        continue;
                    }
                    pullRequests.add(prWithReviews);
                    for (GitHubReviewThreadDTO thread :
                            prWithReviews.embeddedReviewThreads().threads()) {
                        threadReads.put(
                                thread.nodeId(), reviewCommentSyncService.completeThreadComments(thread, scopeId));
                    }
                }

                // Process the page within its own transaction to keep transactions short.
                final Long repoId = repositoryId;
                PageSyncResult pageResult = sourceWrites.write(pageGrant, () -> {
                    // Re-fetch repository within transaction to ensure it's attached to session
                    Repository repo = repositoryRepository.findById(repoId).orElse(null);
                    if (repo == null) {
                        return new PageSyncResult(0, 0, 0, 0);
                    }
                    ProcessingContext context = ProcessingContext.forSync(scopeId, repo, IdentityProviderType.GITHUB)
                            .withObservedAt(fetchedAt);
                    return processPullRequestPage(
                            pageGrant.connection().connectionId(),
                            pullRequests,
                            threadReads,
                            context,
                            scopeId,
                            prsNeedingReviewPagination,
                            prsNeedingThreadPagination,
                            prsNeedingCommentPagination,
                            discussionReads);
                });

                totalPRsSynced += pageResult.prsSynced();
                totalReviewsSynced += pageResult.reviewsSynced();
                totalReviewCommentsSynced += pageResult.reviewCommentsSynced();
                totalCommentsSynced += pageResult.commentsSynced();

                GHPageInfo pageInfo = connection.getPageInfo();
                hasMore = pageInfo != null && Boolean.TRUE.equals(pageInfo.getHasNextPage());
                cursor = pageInfo != null ? pageInfo.getEndCursor() : null;

                // GitHub has a known bug where hasNextPage returns false prematurely around
                // ~500 nodes (community discussion #30687). When totalCount indicates more data
                // exists and we have a valid cursor, force-continue. If GitHub truly has no more
                // data, the next page returns empty nodes and the isEmpty() check above breaks
                // out cleanly.
                if (!hasMore && cursor != null && reportedTotalCount > 0 && totalPRsSynced < reportedTotalCount) {
                    log.info(
                            "Forcing pagination past hasNextPage=false (GitHub GraphQL ~500-node bug): fetched={},"
                                    + " totalCount={}, repo={}",
                            totalPRsSynced,
                            reportedTotalCount,
                            safeNameWithOwner);
                    hasMore = true;
                }

                // PRs are ordered by updatedAt DESC, so the last node in the page is the oldest —
                // compare it against effectiveSyncTimestamp to decide whether to stop.
                if (hasMore) {
                    var nodes = connection.getNodes();
                    if (!nodes.isEmpty()) {
                        var oldestPr = nodes.get(nodes.size() - 1);
                        OffsetDateTime oldestUpdatedAt = oldestPr.getUpdatedAt();
                        if (oldestUpdatedAt != null
                                && oldestUpdatedAt.toInstant().isBefore(effectiveSyncTimestamp)) {
                            log.debug(
                                    "Stopping incremental PR sync: oldestUpdatedAt={} is before"
                                            + " effectiveSyncTimestamp={}",
                                    oldestUpdatedAt,
                                    effectiveSyncTimestamp);
                            hasMore = false;
                            stoppedByIncrementalSync = true;
                        }
                    }
                }

                retryAttempt = 0;

                // Throttle between pagination requests — rapid-fire complex queries trigger
                // 502/504s from GitHub.
                if (hasMore && !syncProperties.paginationThrottle().isZero()) {
                    try {
                        Thread.sleep(syncProperties.paginationThrottle().toMillis());
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        log.debug("PR sync interrupted during throttle: repoName={}", safeNameWithOwner);
                        break;
                    }
                }
            } catch (Exception e) {
                rethrowIfStopped(e);
                if (e instanceof GitHubClosingIssueClient.UnreadableReferences stop && stop.settled) {
                    abortReason = stop.failure.category() == Category.RATE_LIMITED
                            ? SyncResult.Status.ABORTED_RATE_LIMIT
                            : SyncResult.Status.ABORTED_ERROR;
                    discussionReads.stop(abortReason);
                    break;
                }
                ClassificationResult classification = e instanceof GitHubClosingIssueClient.UnreadableReferences missing
                        ? missing.failure
                        : exceptionClassifier.classifyWithDetails(e);
                Category category = classification.category();

                switch (category) {
                    case RETRYABLE -> {
                        if (retryAttempt < MAX_RETRY_ATTEMPTS) {
                            retryAttempt++;
                            log.warn(
                                    "Retrying PR sync after transient error: repoName={}, attempt={}, error={}",
                                    safeNameWithOwner,
                                    retryAttempt,
                                    classification.message());
                            try {
                                ExponentialBackoff.sleep(retryAttempt);
                            } catch (InterruptedException ie) {
                                Thread.currentThread().interrupt();
                                log.warn("PR sync interrupted during backoff: repoName={}", safeNameWithOwner);
                                abortReason = SyncResult.Status.ABORTED_ERROR;
                                break;
                            }
                            continue; // Retry the same page
                        }
                        log.error(
                                "Failed to sync PRs after {} retries: repoName={}, error={}",
                                MAX_RETRY_ATTEMPTS,
                                safeNameWithOwner,
                                classification.message());
                        abortReason = SyncResult.Status.ABORTED_ERROR;
                    }
                    case RATE_LIMITED -> {
                        if (retryAttempt < MAX_RETRY_ATTEMPTS
                                && GitHubGraphQlSyncCoordinator.canWaitForThrottle(classification)) {
                            retryAttempt++;
                            long waitMs = Objects.requireNonNull(classification.suggestedWait())
                                    .toMillis();
                            log.warn(
                                    "Rate limited during PR sync, waiting: repoName={}, waitMs={}, attempt={}",
                                    safeNameWithOwner,
                                    waitMs,
                                    retryAttempt);
                            try {
                                Thread.sleep(waitMs);
                            } catch (InterruptedException ie) {
                                Thread.currentThread().interrupt();
                                log.warn("PR sync interrupted during rate limit wait: repoName={}", safeNameWithOwner);
                                abortReason = SyncResult.Status.ABORTED_RATE_LIMIT;
                                break;
                            }
                            continue; // Retry the same page
                        }
                        log.error(
                                "Aborting PR sync due to rate limiting: repoName={}, error={}",
                                safeNameWithOwner,
                                classification.message());
                        abortReason = SyncResult.Status.ABORTED_RATE_LIMIT;
                    }
                    case UNAVAILABLE -> {
                        log.warn(
                                "Aborting PR sync, GitHub gave no answer: repoName={}, error={}",
                                safeNameWithOwner,
                                classification.message());
                        abortReason = SyncResult.Status.ABORTED_ERROR;
                    }
                    case NOT_FOUND -> {
                        log.warn(
                                "Resource not found during PR sync, skipping: repoName={}, error={}",
                                safeNameWithOwner,
                                classification.message());
                        abortReason = SyncResult.Status.ABORTED_ERROR;
                    }
                    case AUTH_ERROR, FORBIDDEN -> {
                        log.error(
                                "Aborting PR sync due to auth error: repoName={}, error={}",
                                safeNameWithOwner,
                                classification.message());
                        abortReason = SyncResult.Status.ABORTED_ERROR;
                    }
                    case CLIENT_ERROR -> {
                        log.error(
                                "Aborting PR sync due to client error: repoName={}, error={}",
                                safeNameWithOwner,
                                classification.message());
                        abortReason = SyncResult.Status.ABORTED_ERROR;
                    }
                    default -> {
                        log.error(
                                "Aborting PR sync due to unknown error: repoName={}, error={}",
                                safeNameWithOwner,
                                classification.message(),
                                e);
                        abortReason = SyncResult.Status.ABORTED_ERROR;
                    }
                }
                exceptionClassifier.recordFailure(category);
                break;
            }
        }

        if (!prsNeedingReviewPagination.isEmpty()) {
            log.debug(
                    "Starting additional review fetch for PRs with pagination: repoName={}, prCount={}",
                    safeNameWithOwner,
                    prsNeedingReviewPagination.size());
            for (PullRequestWithReviewCursor prWithCursor : prsNeedingReviewPagination) {
                if (discussionReads.rateLimited()) break;
                // Pagination runs in a new transaction, so reload the repository eagerly.
                PullRequest pr = pullRequestRepository
                        .findByIdWithRepository(prWithCursor.pullRequestId())
                        .orElse(null);
                if (pr == null) {
                    log.debug(
                            "Skipped review pagination: reason=prNotFound (likely transaction rollback), prId={}",
                            prWithCursor.pullRequestId());
                    continue;
                }
                SyncResult read = reviewSyncService.syncRemainingReviews(
                        scopeId, pr, prWithCursor.reviewCursor(), prWithCursor.inlineCount());
                totalReviewsSynced += read.count();
                discussionReads.record(prWithCursor.pullRequestId(), read);
            }
        }

        if (!prsNeedingThreadPagination.isEmpty()) {
            log.debug(
                    "Starting additional review thread fetch for PRs with pagination: repoName={}, prCount={}",
                    safeNameWithOwner,
                    prsNeedingThreadPagination.size());
            for (PullRequestWithThreadCursor prWithCursor : prsNeedingThreadPagination) {
                if (discussionReads.rateLimited()) break;
                // Re-fetch with repository eagerly loaded to avoid LazyInitializationException in
                // the new transaction; skip if the creating transaction was rolled back.
                PullRequest pr = pullRequestRepository
                        .findByIdWithRepository(prWithCursor.pullRequestId())
                        .orElse(null);
                if (pr == null) {
                    log.debug(
                            "Skipped thread pagination: reason=prNotFound (likely transaction rollback), prId={}",
                            prWithCursor.pullRequestId());
                    continue;
                }
                SyncResult read =
                        reviewCommentSyncService.syncRemainingThreads(scopeId, pr, prWithCursor.threadCursor());
                totalReviewCommentsSynced += read.count();
                discussionReads.record(prWithCursor.pullRequestId(), read);
            }
        }

        // Reuses the issue-comment sync service: a PR's conversation comments are IssueComments,
        // and that service routes on the parent's concrete type.
        if (!prsNeedingCommentPagination.isEmpty()) {
            log.debug(
                    "Starting additional conversation comment fetch for PRs with pagination: repoName={}, prCount={}",
                    safeNameWithOwner,
                    prsNeedingCommentPagination.size());
            for (PullRequestWithCommentCursor prWithCursor : prsNeedingCommentPagination) {
                if (discussionReads.rateLimited()) break;
                // Pagination runs in a new transaction, so reload the repository eagerly.
                PullRequest pr = pullRequestRepository
                        .findByIdWithRepository(prWithCursor.pullRequestId())
                        .orElse(null);
                if (pr == null) {
                    log.debug(
                            "Skipped comment pagination: reason=prNotFound (likely transaction rollback), prId={}",
                            prWithCursor.pullRequestId());
                    continue;
                }
                SyncResult read =
                        issueCommentSyncService.syncRemainingComments(scopeId, pr, prWithCursor.commentCursor());
                totalCommentsSynced += read.count();
                discussionReads.record(prWithCursor.pullRequestId(), read);
            }
        }

        sourceWrites.write(grant, () -> {
            discussionReads.settle(pullRequestRepository);
            return null;
        });
        SyncResult.Status finalStatus = abortReason != null ? abortReason : discussionReads.status();

        log.info(
                "Completed pull request sync: repoName={}, prCount={}, reviewCount={}, reviewCommentCount={},"
                        + " commentCount={}, prsWithReviewPagination={}, prsWithThreadPagination={},"
                        + " prsWithCommentPagination={}, resumed={}, stoppedByIncremental={}, status={}",
                safeNameWithOwner,
                totalPRsSynced,
                totalReviewsSynced,
                totalReviewCommentsSynced,
                totalCommentsSynced,
                prsNeedingReviewPagination.size(),
                prsNeedingThreadPagination.size(),
                prsNeedingCommentPagination.size(),
                resuming,
                stoppedByIncrementalSync,
                finalStatus);
        // A work item whose lists stopped short is read again only from the watermark, which a resumed window would
        // move past it, so such a pass does not resume. The rule is the one that moves the watermark.
        String resumeAt = capped && !discussionReads.status().isWorseThan(SyncResult.Status.COMPLETED_WITH_WARNINGS)
                ? cursor
                : null;
        return new RecentSyncResult(new SyncResult(finalStatus, totalPRsSynced), resumeAt);
    }

    private record PageSyncResult(int prsSynced, int reviewsSynced, int reviewCommentsSynced, int commentsSynced) {}

    private static final String SINGLE_PR_DOCUMENT = "GetPullRequestByNumber";

    /**
     * Reads the closing references, check rollup, review decision and merge state after a webhook.
     * A failed GitHub read leaves the webhook's view in place. A failed write reaches the inbox for retry.
     *
     * @return whether the pull request was read and processed
     * @throws ConnectionEndedException when the connection ended during the read, so that the inbox delivers the event
     *     again; nothing is stored
     */
    public boolean refreshPullRequest(@Nullable Long scopeId, Repository repository, int number, EventSteps attempt) {
        return readByNumber(scopeId, repository, number, attempt, Waiter.INBOX, pullRequestProcessor::process);
    }

    private boolean readByNumber(
            @Nullable Long scopeId,
            Repository repository,
            int number,
            EventSteps attempt,
            Waiter waiter,
            BiFunction<GitHubPullRequestDTO, ProcessingContext, @Nullable PullRequest> store) {
        String nameWithOwner = repository.getNameWithOwner();
        String safeNameWithOwner = Objects.requireNonNullElse(sanitizeForLog(nameWithOwner), "<unknown>");
        Optional<RepositoryOwnerAndName> parsedName = GitHubRepositoryNameParser.parse(nameWithOwner);
        if (parsedName.isEmpty() || scopeId == null) {
            log.debug("Skipped pull request refresh: reason=noScopeOrName, repoName={}", safeNameWithOwner);
            return false;
        }
        var grant = reads.find(scopeId).orElse(null);
        if (grant == null) {
            log.info(
                    "Skipped pull request refresh: reason=noActiveConnection, repoName={}, prNumber={}",
                    safeNameWithOwner,
                    number);
            return false;
        }
        Instant fetchedAt;
        GitHubPullRequestDTO dto;
        GitHubTimeline timeline;
        try {
            var args = new Arguments(
                    Map.of(
                            "owner",
                            parsedName.get().owner(),
                            "name",
                            parsedName.get().name()),
                    Map.of("number", number),
                    null,
                    Timeout.EXTENDED);
            fetchedAt = Instant.now();
            var result = reads.read(
                    grant,
                    new Query<>(SINGLE_PR_DOCUMENT, waiter, "repository.pullRequest", GHPullRequest.class),
                    args,
                    "repository.pullRequest.closingIssuesReferences");
            if (result.failure() != null) {
                log.warn(
                        "Pull request refresh failed: repoName={}, prNumber={}, category={}",
                        safeNameWithOwner,
                        number,
                        result.failure().category());
                return false;
            }
            var pull = result.value();
            omitUnansweredRollup(
                    pull, "repository.pullRequest", result.unanswered().stream().map(Gap::path));
            if (pull != null && result.missingItem()) pull.setClosingIssuesReferences(new GHIssueConnection());
            else closingIssueClient.completeReferences(() -> grant, waiter, pull);
            dto = GitHubPullRequestDTO.fromPullRequest(pull);
            timeline = GitHubTimeline.of(pull);
            if (dto == null) {
                log.debug(
                        "Skipped pull request refresh: reason=notFound, repoName={}, prNumber={}",
                        safeNameWithOwner,
                        number);
                return false;
            }
        } catch (ConnectionEndedException | SyncRunLostException e) {
            throw e;
        } catch (InstallationNotFoundException | InstallationRefusedException stop) {
            if (waiter == Waiter.SYNC) throw stop;
            return false;
        } catch (RuntimeException e) {
            if (waiter == Waiter.SYNC) throw e;
            log.warn(
                    "Pull request refresh failed, the webhook's view stands: repoName={}, prNumber={}, error={}",
                    safeNameWithOwner,
                    number,
                    e.getClass().getSimpleName());
            return false;
        }
        Long repositoryId = repository.getId();
        return sourceWrites.write(GitHubReads.writeGrant(grant), () -> {
            if (!attempt.claim("github.pull_request.refresh." + repositoryId + "." + number)) return true;
            Repository repo = repositoryRepository.findById(repositoryId).orElse(null);
            if (repo == null) {
                return false;
            }
            ProcessingContext context = ProcessingContext.forSync(scopeId, repo, IdentityProviderType.GITHUB)
                    .withObservedAt(fetchedAt);
            PullRequest stored = store.apply(dto, context);
            if (stored == null) {
                return false;
            }
            timelines.record(stored, timeline, context);
            return true;
        });
    }

    /** Match errors to the original page positions before either sync skips or converts any node. */
    public static void omitUnansweredRollups(GHPullRequestConnection page, ClientGraphQlResponse response) {
        var errors = response.getErrors();
        if (errors.isEmpty()) return;
        int index = 0;
        for (var pull : page.getNodes()) {
            omitUnansweredRollup(
                    pull,
                    "repository.pullRequests.nodes[" + index++ + "]",
                    errors.stream().map(ResponseError::getPath));
        }
    }

    /** The queries read only the head node. Keep totalCount even when GitHub could not answer for its checks. */
    private static void omitUnansweredRollup(
            @Nullable GHPullRequest pull, String path, Stream<? extends @Nullable String> errors) {
        if (pull == null || pull.getCommits() == null) return;
        String rollup = path + ".commits.nodes[0].commit.statusCheckRollup";
        if (errors.anyMatch(error -> rollup.equals(error) || (rollup + ".state").equals(error))) {
            pull.getCommits().setNodes(List.of());
        }
    }

    /**
     * Reads up to {@link #MAX_PULL_REQUEST_REREADS} pull requests with unknown counts or unsettled checks.
     * A check can finish without changing the pull request's update time. A later sync can select a failed read again.
     */
    public void rereadPullRequests(Long scopeId, Repository repository) {
        int read = 0;
        for (int number : pullRequestRepository.findNumbersToReread(
                scopeId,
                repository.getId(),
                Instant.now().minus(Duration.ofDays(7)),
                Limit.of(MAX_PULL_REQUEST_REREADS))) {
            if (graphQlClientProvider.isRateLimitCritical(scopeId)) break;
            try {
                if (readByNumber(
                        scopeId,
                        repository,
                        number,
                        EventSteps.untracked(),
                        Waiter.SYNC,
                        pullRequestProcessor::processFill)) read++;
            } catch (RuntimeException failure) {
                rethrowIfStopped(failure);
                log.warn(
                        "Could not reread pull request: repoName={}, prNumber={}, error={}",
                        sanitizeForLog(repository.getNameWithOwner()),
                        number,
                        failure.getClass().getSimpleName());
            }
        }
        if (read > 0) {
            log.info(
                    "Read pull requests again: repoName={}, prCount={}",
                    sanitizeForLog(repository.getNameWithOwner()),
                    read);
        }
    }

    /**
     * Processes a page of pull requests with their embedded conversation comments, reviews,
     * and review threads.
     */
    private PageSyncResult processPullRequestPage(
            long connectionId,
            List<PullRequestWithReviewThreads> pullRequests,
            Map<String, SyncResult.Status> threadReads,
            ProcessingContext context,
            Long scopeId,
            List<PullRequestWithReviewCursor> prsNeedingReviewPagination,
            List<PullRequestWithThreadCursor> prsNeedingThreadPagination,
            List<PullRequestWithCommentCursor> prsNeedingCommentPagination,
            DiscussionReads discussionReads) {
        int prsSynced = 0;
        int reviewsSynced = 0;
        int reviewCommentsSynced = 0;
        int commentsSynced = 0;

        for (PullRequestWithReviewThreads prWithReviews : pullRequests) {
            PullRequest entity = pullRequestProcessor.process(prWithReviews.pullRequest(), context);
            if (entity == null) {
                continue;
            }
            timelines.record(entity, prWithReviews.timeline(), context);
            prsSynced++;

            // Process embedded conversation comments through the shared issue-comment processor —
            // same entity, same table as issue comments. Keyed by PR number, which the processor
            // resolves against the PullRequest rows the IssueRepository lookup skips.
            EmbeddedCommentsDTO embeddedComments = prWithReviews.embeddedComments();
            var branch = prWithReviews.pullRequest().head();
            var commentRead = new CommentRead(branch == null ? null : branch.sha(), true, connectionId);
            for (GitHubCommentDTO commentDTO : embeddedComments.comments()) {
                if (issueCommentProcessor.process(commentDTO, entity.getNumber(), context, commentRead) != null) {
                    commentsSynced++;
                }
            }

            if (embeddedComments.needsPagination()) {
                prsNeedingCommentPagination.add(new PullRequestWithCommentCursor(
                        entity.getId(), Objects.requireNonNull(embeddedComments.endCursor())));
            }

            // context enables activity event creation for inline reviews
            EmbeddedReviewsDTO embeddedReviews = prWithReviews.embeddedReviews();
            for (GitHubReviewDTO reviewDTO : embeddedReviews.reviews()) {
                if (reviewSyncService.processInlineReview(reviewDTO, entity.getId(), context) != null) {
                    reviewsSynced++;
                }
            }

            if (embeddedReviews.needsPagination()) {
                prsNeedingReviewPagination.add(new PullRequestWithReviewCursor(
                        entity.getId(),
                        Objects.requireNonNull(embeddedReviews.endCursor()),
                        embeddedReviews.reviews().size()));
            }

            EmbeddedReviewThreadsDTO embeddedThreads = prWithReviews.embeddedReviewThreads();
            boolean threadsWhole = true;
            for (GitHubReviewThreadDTO thread : embeddedThreads.threads()) {
                var read = reviewCommentSyncService.processThread(
                        thread,
                        entity,
                        scopeId,
                        threadReads.getOrDefault(thread.nodeId(), SyncResult.Status.COMPLETED));
                reviewCommentsSynced += read.comments();
                threadsWhole &= read.whole();
                if (!read.whole()) discussionReads.stop(entity.getId(), read.read());
            }
            pullRequestRepository.recordDiscussionRead(
                    entity.getId(),
                    threadsWhole
                            && !embeddedComments.needsPagination()
                            && !embeddedReviews.needsPagination()
                            && !embeddedThreads.needsPagination());
            if (embeddedComments.needsPagination()) discussionReads.expect(entity.getId());
            if (embeddedReviews.needsPagination()) discussionReads.expect(entity.getId());
            if (embeddedThreads.needsPagination()) discussionReads.expect(entity.getId());

            if (embeddedThreads.needsPagination()) {
                prsNeedingThreadPagination.add(new PullRequestWithThreadCursor(
                        entity.getId(), Objects.requireNonNull(embeddedThreads.endCursor())));
            }
        }

        return new PageSyncResult(prsSynced, reviewsSynced, reviewCommentsSynced, commentsSynced);
    }

    /**
     * Lightweight probe answering "has any pull request been updated since {@code since}?".
     * <p>
     * Uses the GetRepositoryPullRequestLatestUpdate query, which costs ~1 rate limit point
     * against ~59 for the full GetRepositoryPullRequests query. Because GitHub's pullRequests
     * connection offers no server-side {@code since} filter, the probe fetches the single
     * most-recently-updated PR (UPDATED_AT DESC, first: 1) and compares its {@code updatedAt}
     * against the cutoff: if even the newest PR predates the cutoff, no PR can have changed.
     * <p>
     * If the probe fails, the caller reads pages with the same update bound instead of skipping data.
     *
     * @param client            the GraphQL client
     * @param ownerAndName      the parsed repository owner and name
     * @param since             the incremental cutoff
     * @param safeNameWithOwner sanitized repository name for logging
     * @return {@code false} only when the probe positively proves nothing changed
     */
    private boolean hasPullRequestsUpdatedSince(
            HttpGraphQlClient client, RepositoryOwnerAndName ownerAndName, Instant since, String safeNameWithOwner) {
        try {
            ClientGraphQlResponse response =
                    ScmGraphQlRead.execute(client.documentName("GetRepositoryPullRequestLatestUpdate")
                            .variable("owner", ownerAndName.owner())
                            .variable("name", ownerAndName.name()));

            if (response == null || !response.isValid()) {
                log.warn(
                        "PR update probe returned invalid response, continuing with the pull request page query:"
                                + " repoName={}",
                        safeNameWithOwner);
                return true;
            }

            List<Map<String, Object>> nodes = response.field("repository.pullRequests.nodes")
                    .toEntityList(new ParameterizedTypeReference<Map<String, Object>>() {});
            if (nodes.isEmpty()) {
                // Repository genuinely has no pull requests at all — nothing to sync.
                return false;
            }

            Object rawUpdatedAt = nodes.get(0).get("updatedAt");
            if (rawUpdatedAt == null) {
                log.warn(
                        "PR update probe returned null updatedAt, continuing with the pull request page query:"
                                + " repoName={}",
                        safeNameWithOwner);
                return true;
            }

            Instant newestUpdatedAt =
                    OffsetDateTime.parse(rawUpdatedAt.toString()).toInstant();
            return !newestUpdatedAt.isBefore(since);
        } catch (Exception e) {
            rethrowIfStopped(e);
            // Fail-open: if the probe itself fails, read the pull request pages with the same time bound
            log.warn(
                    "PR update probe failed, continuing with the pull request page query: repoName={}, error={}",
                    safeNameWithOwner,
                    e.getClass().getSimpleName());
            return true;
        }
    }
}
