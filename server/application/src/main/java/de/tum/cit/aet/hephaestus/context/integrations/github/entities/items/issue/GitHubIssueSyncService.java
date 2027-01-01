package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier.rethrowIfStopped;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncConstants.ISSUE_SYNC_PAGE_SIZE;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncConstants.MAX_PAGINATION_PAGES;
import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Waiter;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier.Category;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlSyncCoordinator.GraphQlClassificationContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads.Query;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssueConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssuePages.OpenComments;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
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
    private final GitHubIssuePages pages;
    private final GitHubIssueCommentSyncService commentSyncService;
    private final SourceWrites sourceWrites;
    private final GitHubSyncProperties syncProperties;
    private final SyncSchedulerProperties syncSchedulerProperties;
    private final GitHubExceptionClassifier exceptionClassifier;
    private final GitHubGraphQlSyncCoordinator graphQlSyncHelper;

    /** Maximum number of retry attempts for transient failures. */
    private static final int MAX_RETRY_ATTEMPTS = 3;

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
        List<OpenComments> issuesNeedingCommentPagination = new ArrayList<>();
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
                var stored = sourceWrites.write(GitHubReads.writeGrant(grant), () -> {
                    Repository repo = repositoryRepository
                            .findByIdWithOrganization(repoId)
                            .orElse(null);
                    if (repo == null) {
                        return new GitHubIssuePages.Stored(0, 0, 0, 0, List.of());
                    }
                    ProcessingContext context = ProcessingContext.forSync(scopeId, repo, IdentityProviderType.GITHUB)
                            .withObservedAt(observedAt);
                    return pages.store(connection, context);
                });

                totalIssuesSynced += stored.issues();
                totalCommentsSynced += stored.comments();
                issuesNeedingCommentPagination.addAll(stored.open());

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
            for (OpenComments open : issuesNeedingCommentPagination) {
                if (commentReads == SyncResult.Status.ABORTED_RATE_LIMIT) break;
                SyncResult read = commentSyncService.syncIssueComments(reads.next(grant), open.issue(), open.cursor());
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
