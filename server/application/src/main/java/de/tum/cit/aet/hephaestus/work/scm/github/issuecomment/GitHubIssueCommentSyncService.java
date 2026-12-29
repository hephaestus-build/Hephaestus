package de.tum.cit.aet.hephaestus.work.scm.github.issuecomment;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.DEFAULT_PAGE_SIZE;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.MAX_PAGINATION_PAGES;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Waiter;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.Category;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator.GraphQlClassificationContext;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GraphQlConnectionOverflowDetector;
import de.tum.cit.aet.hephaestus.work.scm.github.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHIssueComment;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHIssueCommentConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.work.scm.github.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Continues the embedded comments. GitHub exposes a pull request's comments under a different root. */
@Service
@RequiredArgsConstructor
public class GitHubIssueCommentSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitHubIssueCommentSyncService.class);
    private static final String QUERY_DOCUMENT = "GetIssueComments";
    private static final String PULL_REQUEST_QUERY_DOCUMENT = "GetPullRequestComments";
    private static final String ISSUE_PARENT_PATH = "repository.issue";
    private static final String PULL_REQUEST_PARENT_PATH = "repository.pullRequest";

    private final GitHubIssueCommentProcessor commentProcessor;
    private final GitHubExceptionClassifier exceptionClassifier;
    private final GitHubGraphQlSyncCoordinator graphQlSyncHelper;
    private final RepositoryRepository repositoryRepository;
    private final SourceWrites sourceWrites;
    private final GitHubReads reads;
    private static final int MAX_RETRY_ATTEMPTS = 3;
    private static final int PARENT_REPAIR_CHUNK = 1000;

    /**
     * Moves this repository's comments from issue rows a stored GitHub pull request contradicts to that pull
     * request, from what is already stored and with no provider call. The ceiling is fixed when the pass starts,
     * each chunk commits on its own and starts after the last id the previous one covered; comments stored after
     * the start wait for the next pass.
     *
     * @return the number of comments moved
     */
    public int repairCanonicalParents(long repositoryId) {
        long ceiling = commentProcessor.canonicalParentCeiling(repositoryId);
        long after = 0;
        int moved = 0;
        while (after < ceiling) {
            var chunk = commentProcessor.moveToCanonicalParents(repositoryId, after, ceiling, PARENT_REPAIR_CHUNK);
            moved += chunk.moved();
            if (chunk.lastId() <= after) break;
            after = chunk.lastId();
        }
        if (moved > 0) {
            log.info("Moved comments to their pull request: repositoryId={}, comments={}", repositoryId, moved);
        }
        return moved;
    }

    public SyncResult syncRemainingComments(Long scopeId, PullRequest pull, String startCursor) {
        return comments(scopeId, pull, startCursor, null);
    }

    /** Keep the grant of the issue pass. No request may follow a reconnect. */
    public SyncResult syncIssueComments(Grant grant, Issue issue, String startCursor) {
        return comments(grant.connection().workspaceId(), issue, startCursor, grant);
    }

    /** Fetch outside a transaction, then store the pages received before a stop in one fenced write. */
    private SyncResult comments(long scopeId, Issue issue, String startCursor, @Nullable Grant issueGrant) {
        if (issue == null || issue.getRepository() == null) {
            log.warn(
                    "Skipped remaining comment sync: reason=issueOrRepositoryNull, issueId={}",
                    issue != null ? issue.getId() : "null");
            return SyncResult.completed(0);
        }

        // A caller can carry the issue across page transactions. Its repository can be a proxy of the old session, so
        // the name comes from the stored repository, and the write builds its context from it again.
        Long repositoryId = Objects.requireNonNull(issue.getRepository().getId());
        String nameWithOwner = repositoryRepository
                .findByIdWithOrganization(repositoryId)
                .orElseThrow(() -> new IllegalStateException("Repository no longer exists during comment sync"))
                .getNameWithOwner();
        String safeNameWithOwner = sanitizeForLog(nameWithOwner);
        Optional<RepositoryOwnerAndName> parsedName = GitHubRepositoryNameParser.parse(nameWithOwner);
        if (parsedName.isEmpty()) {
            log.warn("Skipped remaining comment sync: reason=invalidRepoNameFormat, repoName={}", safeNameWithOwner);
            return SyncResult.completed(0);
        }
        RepositoryOwnerAndName ownerAndName = parsedName.get();

        var grant = issueGrant == null ? reads.begin(scopeId) : issueGrant;
        String document = issueGrant == null ? PULL_REQUEST_QUERY_DOCUMENT : QUERY_DOCUMENT;
        String parent = issueGrant == null ? PULL_REQUEST_PARENT_PATH : ISSUE_PARENT_PATH;
        List<GHIssueComment> fetched = new ArrayList<>();
        boolean deletedFromGitHub = false;
        int commentsReceived = 0;
        String cursor = startCursor;
        boolean hasMore = true;
        int pageCount = 0;
        int retryAttempt = 0;
        int reportedTotalCount = -1;

        boolean rateLimited = false;
        while (hasMore) {
            pageCount++;
            if (pageCount >= MAX_PAGINATION_PAGES) {
                log.warn(
                        "Reached maximum pagination limit for remaining comment sync: repoName={}, issueNumber={}, limit={}",
                        safeNameWithOwner,
                        issue.getNumber(),
                        MAX_PAGINATION_PAGES);
                break;
            }

            try {
                if (Thread.currentThread().isInterrupted()) break;
                var args = new Arguments(
                        Map.of("owner", ownerAndName.owner(), "name", ownerAndName.name(), "after", cursor),
                        Map.of("number", issue.getNumber()),
                        new Page(DEFAULT_PAGE_SIZE, true));
                var read = reads.read(
                        grant, document, args, Waiter.SYNC, parent + ".comments", GHIssueCommentConnection.class);
                var failure = read.failure();
                if (failure != null) {
                    if (failure.category() == Category.NOT_FOUND && parent.equals(read.gap())) {
                        deletedFromGitHub = true;
                        break;
                    }
                    if (graphQlSyncHelper.handleGraphQlClassification(new GraphQlClassificationContext(
                            failure,
                            retryAttempt++,
                            MAX_RETRY_ATTEMPTS,
                            "remaining comment sync",
                            "issueNumber",
                            issue.getNumber(),
                            log))) continue;
                    rateLimited = failure.category() == Category.RATE_LIMITED;
                    break;
                }
                var connection = read.value();
                if (connection == null || connection.getNodes() == null) {
                    break;
                }
                if (connection.getNodes().isEmpty()) {
                    hasMore = false;
                    break;
                }

                if (reportedTotalCount < 0) {
                    reportedTotalCount = connection.getTotalCount();
                }
                commentsReceived += connection.getNodes().size();

                fetched.addAll(connection.getNodes());

                GHPageInfo pageInfo = connection.getPageInfo();
                hasMore = pageInfo != null && Boolean.TRUE.equals(pageInfo.getHasNextPage());
                String next = pageInfo != null ? pageInfo.getEndCursor() : null;
                if (hasMore && (next == null || next.isBlank() || next.equals(cursor))) break;
                cursor = next;
                retryAttempt = 0;
            } catch (InstallationNotFoundException | InstallationRefusedException | ConnectionEndedException e) {
                throw e;
            } catch (Exception e) {
                ClassificationResult classification = exceptionClassifier.classifyWithDetails(e);
                if (!graphQlSyncHelper.handleGraphQlClassification(new GraphQlClassificationContext(
                        classification,
                        retryAttempt,
                        MAX_RETRY_ATTEMPTS,
                        "remaining comment sync",
                        "issueNumber",
                        issue.getNumber(),
                        log))) {
                    rateLimited = classification.category() == Category.RATE_LIMITED;
                    break;
                }
                retryAttempt++;
            }
        }

        // Raw nodes received vs comments.totalCount (totalSynced is post-filter).
        if (reportedTotalCount >= 0) {
            GraphQlConnectionOverflowDetector.checkPaginated(
                    "issueComments", commentsReceived, reportedTotalCount, hasMore, "issueNumber=" + issue.getNumber());
        }

        int totalSynced = fetched.isEmpty()
                ? 0
                : sourceWrites.write(
                        GitHubReads.writeGrant(grant),
                        () -> storeComments(fetched, repositoryId, issue.getNumber(), scopeId));
        log.debug(
                "Completed remaining comment sync: repoName={}, issueNumber={}, additionalComments={}",
                safeNameWithOwner,
                issue.getNumber(),
                totalSynced);
        if (deletedFromGitHub) {
            return SyncResult.completed(totalSynced);
        }
        return SyncResult.ofListRead(hasMore, rateLimited, totalSynced);
    }

    /** Stores the comments GitHub returned for one issue or pull request; the caller runs it in one transaction. */
    private int storeComments(List<GHIssueComment> comments, Long repositoryId, int issueNumber, Long scopeId) {
        Repository repository = repositoryRepository
                .findByIdWithOrganization(repositoryId)
                .orElseThrow(() -> new IllegalStateException("Repository no longer exists during comment sync"));
        ProcessingContext context = ProcessingContext.forSync(scopeId, repository, IdentityProviderType.GITHUB);
        int stored = 0;
        for (var graphQlComment : comments) {
            GitHubCommentDTO dto = GitHubCommentDTO.fromIssueComment(graphQlComment);
            if (dto != null && commentProcessor.process(dto, issueNumber, context) != null) {
                stored++;
            }
        }
        return stored;
    }
}
