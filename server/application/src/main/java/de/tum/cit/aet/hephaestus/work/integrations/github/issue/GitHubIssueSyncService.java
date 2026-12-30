package de.tum.cit.aet.hephaestus.work.integrations.github.issue;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier.rethrowIfStopped;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.ISSUE_SYNC_PAGE_SIZE;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.MAX_PAGINATION_PAGES;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Waiter;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier.Category;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlSyncCoordinator.GraphQlClassificationContext;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubTimelineRecorder;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads.Query;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHIssueConnection;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.dto.EmbeddedCommentsDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.dto.IssueWithComments;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;

/** Each issue page commits with its embedded comments. The next run resumes only a safe capped window. */
@Service
@RequiredArgsConstructor
public class GitHubIssueSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitHubIssueSyncService.class);
    private static final String QUERY_DOCUMENT = "GetRepositoryIssues";

    private final RepositoryRepository repositoryRepository;
    private final GitHubReads reads;
    private final GitHubIssueProcessor issueProcessor;
    private final GitHubTimelineRecorder timelines;
    private final GitHubIssueCommentProcessor commentProcessor;
    private final GitHubIssueCommentSyncService commentSyncService;
    private final SourceWrites sourceWrites;
    private final GitHubSyncProperties syncProperties;
    private final SyncSchedulerProperties syncSchedulerProperties;
    private final GitHubExceptionClassifier exceptionClassifier;
    private final GitHubGraphQlSyncCoordinator graphQlSyncHelper;

    /** Maximum number of retry attempts for transient failures. */
    private static final int MAX_RETRY_ATTEMPTS = 3;

    /**
     * Container for issues that need additional comment pagination.
     */
    private record IssueWithCommentCursor(Issue issue, String commentCursor) {}

    /** Keep the same time bound across a resumed window. No write transaction spans a request. */
    public RecentSyncResult syncForRepository(
            Long scopeId, Long repositoryId, @Nullable String resumeCursor, @Nullable Instant lastSyncTimestamp) {
        Repository repository = repositoryRepository.findById(repositoryId).orElse(null);
        if (repository == null) {
            log.debug("Skipped issue sync: reason=repositoryNotFound, repoId={}", repositoryId);
            return new RecentSyncResult(SyncResult.completed(0), null);
        }

        String nameWithOwner = repository.getNameWithOwner();
        String safeNameWithOwner = Objects.requireNonNullElse(sanitizeForLog(nameWithOwner), "");
        Optional<RepositoryOwnerAndName> parsedName = GitHubRepositoryNameParser.parse(nameWithOwner);
        if (parsedName.isEmpty()) {
            log.warn("Skipped issue sync: reason=invalidRepoNameFormat, repoName={}", safeNameWithOwner);
            return new RecentSyncResult(SyncResult.completed(0), null);
        }
        RepositoryOwnerAndName ownerAndName = parsedName.get();

        Grant grant = reads.begin(scopeId);
        OffsetDateTime sinceDateTime;
        if (lastSyncTimestamp != null) {
            // The overlap includes updates whose provider clock is behind the recorded watermark.
            sinceDateTime = lastSyncTimestamp
                    .minus(syncProperties.incrementalSyncBuffer())
                    .atOffset(ZoneOffset.UTC);
            log.info(
                    "Starting incremental issue sync: repoName={}, since={}, buffer={}",
                    safeNameWithOwner,
                    sinceDateTime,
                    syncProperties.incrementalSyncBuffer());
        } else {
            sinceDateTime = OffsetDateTime.now(ZoneOffset.UTC).minusDays(syncSchedulerProperties.timeframeDays());
            log.info(
                    "Starting first issue sync with timeframe fallback: repoName={}, timeframeDays={}, since={}",
                    safeNameWithOwner,
                    syncSchedulerProperties.timeframeDays(),
                    sinceDateTime);
        }

        var variables = new HashMap<>(
                Map.of("owner", ownerAndName.owner(), "name", ownerAndName.name(), "since", sinceDateTime.toString()));
        // Only a proven zero from the cheap count can skip the full issue documents.
        if (resumeCursor == null && emptyWindow(grant, variables))
            return new RecentSyncResult(SyncResult.completed(0), null);

        int totalIssuesSynced = 0;
        int totalCommentsSynced = 0;
        List<IssueWithCommentCursor> issuesNeedingCommentPagination = new ArrayList<>();
        String cursor = resumeCursor;
        boolean hasMore = true;
        int pageCount = 0;
        int retryAttempt = 0;
        boolean resuming = resumeCursor != null;
        SyncResult.Status abortReason = null; // null means completed successfully
        boolean capped = false;

        if (resumeCursor != null) {
            log.info(
                    "Resuming issue sync from checkpoint: repoName={}, cursor={}",
                    safeNameWithOwner,
                    resumeCursor.substring(0, Math.min(20, resumeCursor.length())) + "...");
        }

        while (hasMore) {
            pageCount++;
            if (pageCount > MAX_PAGINATION_PAGES) {
                log.warn(
                        "Reached maximum pagination limit for issue sync: repoName={}, limit={}",
                        safeNameWithOwner,
                        MAX_PAGINATION_PAGES);
                abortReason = SyncResult.Status.ABORTED_ERROR;
                capped = true;
                break;
            }

            try {
                if (Thread.currentThread().isInterrupted()) {
                    abortReason = SyncResult.Status.ABORTED_ERROR;
                    break;
                }
                if (cursor != null) variables.put("after", cursor);
                var arguments = new Arguments(Map.copyOf(variables), Map.of(), new Page(ISSUE_SYNC_PAGE_SIZE, true));
                grant = reads.next(grant);
                Instant observedAt = Instant.now();
                var result = reads.read(
                        grant,
                        new Query<>(QUERY_DOCUMENT, Waiter.SYNC, "repository.issues", GHIssueConnection.class),
                        arguments);
                if (result.failure() != null) {
                    if (retry(result.failure(), retryAttempt++, safeNameWithOwner)) continue;
                    abortReason = stopped(result.failure());
                    break;
                }
                var connection = result.value();
                if (connection == null
                        || connection.getNodes() == null
                        || connection.getNodes().isEmpty()) {
                    break;
                }

                // Process the page within its own transaction to keep transactions short
                final Long repoId = repositoryId;
                PageResult pageResult = sourceWrites.write(GitHubReads.writeGrant(grant), () -> {
                    Repository repo = repositoryRepository
                            .findByIdWithOrganization(repoId)
                            .orElse(null);
                    if (repo == null) {
                        return new PageResult(0, 0);
                    }
                    ProcessingContext context = ProcessingContext.forSync(scopeId, repo, IdentityProviderType.GITHUB)
                            .withObservedAt(observedAt);
                    return processIssuePage(connection, context, issuesNeedingCommentPagination);
                });

                totalIssuesSynced += pageResult.issueCount;
                totalCommentsSynced += pageResult.commentCount;

                GHPageInfo pageInfo = connection.getPageInfo();
                hasMore = pageInfo != null && Boolean.TRUE.equals(pageInfo.getHasNextPage());
                String next = pageInfo != null ? pageInfo.getEndCursor() : null;
                if (hasMore && (next == null || next.isBlank() || next.equals(cursor))) {
                    abortReason = SyncResult.Status.ABORTED_ERROR;
                    break;
                }
                cursor = next;
                retryAttempt = 0;
            } catch (RuntimeException failure) {
                rethrowIfStopped(failure);
                var reason = exceptionClassifier.classifyWithDetails(failure);
                if (retry(reason, retryAttempt++, safeNameWithOwner)) continue;
                abortReason = stopped(reason);
                break;
            }
        }

        SyncResult.Status commentReads = SyncResult.Status.COMPLETED;
        // Fetch remaining comments for issues with >10 comments (using cursor for efficient continuation)
        // Each call to syncIssueComments handles its own transactions
        if (!issuesNeedingCommentPagination.isEmpty()) {
            log.debug(
                    "Starting additional comment fetch for issues with pagination: repoName={}, issueCount={}",
                    safeNameWithOwner,
                    issuesNeedingCommentPagination.size());
            for (IssueWithCommentCursor issueWithCursor : issuesNeedingCommentPagination) {
                if (commentReads == SyncResult.Status.ABORTED_RATE_LIMIT) break;
                SyncResult read = commentSyncService.syncIssueComments(
                        reads.next(grant), issueWithCursor.issue(), issueWithCursor.commentCursor());
                totalCommentsSynced += read.count();
                if (read.status().isWorseThan(commentReads)) commentReads = read.status();
            }
        }

        // Determine the final result status
        SyncResult.Status finalStatus = abortReason != null ? abortReason : commentReads;

        log.info(
                "Completed issue sync: repoName={}, issueCount={}, commentCount={}, issuesWithCommentPagination={}, scopeId={}, resumed={}, status={}",
                safeNameWithOwner,
                totalIssuesSynced,
                totalCommentsSynced,
                issuesNeedingCommentPagination.size(),
                scopeId,
                resuming,
                finalStatus);
        // An issue whose comments stopped short is read again only from the watermark, which a resumed window
        // would move past it, so such a pass does not resume. The rule is the one that moves the watermark.
        String resumeAt =
                capped && !commentReads.isWorseThan(SyncResult.Status.COMPLETED_WITH_WARNINGS) ? cursor : null;
        return new RecentSyncResult(new SyncResult(finalStatus, totalIssuesSynced), resumeAt);
    }

    /**
     * Result container for page processing.
     */
    private record PageResult(int issueCount, int commentCount) {}

    /**
     * Processes a page of issues with embedded comments.
     * <p>
     * Also populates lists of issues that need additional pagination for:
     * - Comments (when issue has more than 10 embedded comments)
     */
    private PageResult processIssuePage(
            GHIssueConnection connection,
            ProcessingContext context,
            List<IssueWithCommentCursor> issuesNeedingCommentPagination) {
        int issuesSynced = 0;
        int commentsSynced = 0;

        for (var graphQlIssue : connection.getNodes()) {
            IssueWithComments issueWithComments = IssueWithComments.fromIssue(graphQlIssue);
            if (issueWithComments == null || issueWithComments.issue() == null) {
                continue;
            }

            // Process the issue
            Issue entity = issueProcessor.process(issueWithComments.issue(), context);
            if (entity == null) {
                continue;
            }
            timelines.record(entity, issueWithComments.timeline(), context);
            issuesSynced++;

            // Process embedded comments
            EmbeddedCommentsDTO embeddedComments = issueWithComments.embeddedComments();
            for (GitHubCommentDTO commentDTO : embeddedComments.comments()) {
                if (commentProcessor.process(commentDTO, entity.getNumber(), context, CommentRead.UNCONFIRMED)
                        != null) {
                    commentsSynced++;
                }
            }

            // Track issues that need additional comment pagination (with cursor for efficient continuation)
            if (embeddedComments.needsPagination()) {
                issuesNeedingCommentPagination.add(
                        new IssueWithCommentCursor(entity, Objects.requireNonNull(embeddedComments.endCursor())));
            }
        }

        return new PageResult(issuesSynced, commentsSynced);
    }

    private boolean emptyWindow(Grant grant, Map<String, String> variables) {
        try {
            var count = reads.read(
                    grant,
                    new Query<>("GetRepositoryIssueCount", Waiter.SYNC, "repository.issues.totalCount", Integer.class),
                    new Arguments(Map.copyOf(variables), Map.of(), null));
            return Integer.valueOf(0).equals(count.value());
        } catch (JacksonException invalid) {
            log.warn("Unreadable issue count. Reading issue pages.");
            return false;
        }
    }

    private boolean retry(ClassificationResult failure, int attempt, String repo) {
        return graphQlSyncHelper.handleGraphQlClassification(new GraphQlClassificationContext(
                failure, attempt, MAX_RETRY_ATTEMPTS, "issue sync", "repoName", repo, log));
    }

    private static SyncResult.Status stopped(ClassificationResult failure) {
        return failure.category() == Category.RATE_LIMITED
                ? SyncResult.Status.ABORTED_RATE_LIMIT
                : SyncResult.Status.ABORTED_ERROR;
    }
}
