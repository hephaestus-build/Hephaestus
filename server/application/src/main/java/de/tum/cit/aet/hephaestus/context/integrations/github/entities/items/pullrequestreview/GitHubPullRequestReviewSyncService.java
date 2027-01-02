package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncConstants.DEFAULT_PAGE_SIZE;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncConstants.LARGE_PAGE_SIZE;
import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Incomplete;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Stop;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Whole;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads.ListQuery;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReview;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReviewComment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.dto.GitHubPullRequestReviewEventDTO.GitHubReviewDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites.SourceGrant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service for synchronizing GitHub pull request reviews via GraphQL API.
 * <p>
 * Uses typed GraphQL models for type-safe deserialization and delegates
 * persistence to GitHubPullRequestReviewProcessor.
 * <p>
 * Reviews are fetched outside a transaction and persisted one page at a time.
 */
@Service
public class GitHubPullRequestReviewSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitHubPullRequestReviewSyncService.class);
    private static final ListQuery<GHPullRequestReview> REVIEWS =
            ListQuery.nodes("GetPullRequestReviews", "repository.pullRequest.reviews", GHPullRequestReview.class);
    private static final ListQuery<GHPullRequestReviewComment> COMMENTS =
            ListQuery.nodes("GetReviewComments", "node.comments", GHPullRequestReviewComment.class);

    private final GitHubPullRequestReviewProcessor reviewProcessor;
    private final GitHubExceptionClassifier exceptionClassifier;
    private final SourceWrites sourceWrites;
    private final GitHubReads reads;

    public GitHubPullRequestReviewSyncService(
            GitHubPullRequestReviewProcessor reviewProcessor,
            GitHubExceptionClassifier exceptionClassifier,
            SourceWrites sourceWrites,
            GitHubReads reads) {
        this.reads = reads;
        this.reviewProcessor = reviewProcessor;
        this.exceptionClassifier = exceptionClassifier;
        this.sourceWrites = sourceWrites;
    }

    /** Reads all reviews of a pull request from the first page. */
    public SyncResult syncForPullRequest(Long scopeId, PullRequest pullRequest, ReviewRead reviews) {
        return syncRemainingReviews(scopeId, pullRequest, null, reviews);
    }

    /**
     * Synchronizes remaining reviews for a pull request starting from a cursor.
     * <p>
     * This method is non-transactional: it fetches data from the GraphQL API and
     * delegates persistence to a transaction for each page. This ensures that a deadlock
     * on one page does not poison the entire sync, and retries start fresh transactions.
     *
     * @param scopeId  the scope ID for authentication
     * @param pullRequest  the pull request to sync reviews for
     * @param startCursor  the cursor to start from (null to fetch all reviews)
     * @param reviews coverage of the review decisions, including the first page when it was embedded
     * @return the reviews synced, and whether the read reached the end of them
     */
    public SyncResult syncRemainingReviews(
            Long scopeId, PullRequest pullRequest, @Nullable String startCursor, ReviewRead reviews) {
        if (pullRequest == null || pullRequest.getRepository() == null) {
            log.warn(
                    "Skipped review sync: reason=prOrRepositoryNull, prId={}",
                    pullRequest != null ? pullRequest.getId() : "null");
            return SyncResult.completed(0);
        }

        Repository repository = pullRequest.getRepository();
        String nameWithOwner = repository.getNameWithOwner();
        String safeNameWithOwner = Objects.requireNonNullElse(sanitizeForLog(nameWithOwner), "null");
        Optional<RepositoryOwnerAndName> parsedName = GitHubRepositoryNameParser.parse(nameWithOwner);
        if (parsedName.isEmpty()) {
            log.warn("Skipped review sync: reason=invalidRepoNameFormat, repoName={}", safeNameWithOwner);
            return SyncResult.completed(0);
        }
        RepositoryOwnerAndName ownerAndName = parsedName.get();

        var text = new HashMap<>(Map.of("owner", ownerAndName.owner(), "name", ownerAndName.name()));
        if (startCursor != null) text.put("after", startCursor);
        var args = new Arguments(
                Map.copyOf(text), Map.of("number", pullRequest.getNumber()), new Page(DEFAULT_PAGE_SIZE, true));
        var stored = new AtomicInteger();
        // A review whose comments were not all read leaves the list unread too.
        var commentsCut = new AtomicReference<@Nullable Stop>();
        var stop = reads.pages(reads.begin(scopeId), REVIEWS, args, page -> {
            Stop throttled = null;
            for (var review : page.items()) {
                var cut = completeComments(page.grant(), review);
                if (cut == Stop.RATE_LIMITED) {
                    throttled = cut;
                    break;
                }
                if (cut != null && cut != Stop.HIDDEN_ENTRY) commentsCut.set(cut);
            }
            int count = persistReviewPage(
                    GitHubReads.writeGrant(page.grant()),
                    page.items(),
                    pullRequest.getId(),
                    scopeId,
                    repository,
                    safeNameWithOwner,
                    pullRequest.getNumber());
            if (count < 0) return Stop.FAILED;
            stored.addAndGet(count);
            reviews.page(page.total());
            for (var review : page.items())
                reviews.stored(review.getId(), count == page.items().size() && review.getState() != null);
            return throttled;
        });
        if (stop == null) reviews.finish();
        if (stop == Stop.NOT_VISIBLE && startCursor == null) return SyncResult.abortedError(stored.get());
        if (stop == null || stop == Stop.HIDDEN_ENTRY) stop = commentsCut.get();
        log.debug(
                "Completed review sync for pull request: repoName={}, prNumber={}, reviewCount={}",
                safeNameWithOwner,
                pullRequest.getNumber(),
                stored.get());
        return SyncResult.ofListRead(stop, stored.get());
    }

    /** Persists a page of reviews in a transaction of its own; -1 when the page was not stored. */
    private int persistReviewPage(
            SourceGrant grant,
            List<GHPullRequestReview> reviews,
            Long pullRequestId,
            Long scopeId,
            Repository repository,
            String safeNameWithOwner,
            int prNumber) {
        try {
            return sourceWrites.writeWithRetry(
                    grant, () -> processReviewPage(reviews, pullRequestId, scopeId, repository));
        } catch (ConnectionEndedException | SyncRunLostException e) {
            throw e;
        } catch (Exception e) {
            var classification = exceptionClassifier.recordFailure(e);
            log.error(
                    "Failed to persist review page: repoName={}, prNumber={}, error={}",
                    safeNameWithOwner,
                    prNumber,
                    classification.message(),
                    e);
            return -1;
        }
    }

    private int processReviewPage(
            List<GHPullRequestReview> reviews, Long pullRequestId, Long scopeId, Repository repository) {
        ProcessingContext context = ProcessingContext.forSync(scopeId, repository, IdentityProviderType.GITHUB);
        int synced = 0;
        for (var graphQlReview : reviews) {
            GitHubReviewDTO dto = GitHubReviewDTO.fromPullRequestReview(graphQlReview);
            if (dto != null) {
                PullRequestReview entity = reviewProcessor.process(dto, pullRequestId, context);
                if (entity != null) {
                    synced++;
                }
            }
        }
        return synced;
    }

    /**
     * Processes a single inline review DTO during pull request sync.
     * <p>
     * This delegation method allows the PR sync service to process embedded reviews
     * without depending directly on the review processor.
     *
     * @param reviewDTO    the review DTO to process
     * @param pullRequestId the database ID of the owning pull request
     * @param context       the processing context for activity event creation
     * @return the persisted review entity, or null if processing was skipped
     */
    @Transactional
    @Nullable
    public PullRequestReview processInlineReview(
            GitHubReviewDTO reviewDTO, Long pullRequestId, ProcessingContext context) {
        return reviewProcessor.process(reviewDTO, pullRequestId, context);
    }

    /**
     * Adds the comments that the page of a review did not carry.
     *
     * @return why not all comments were read, or null
     */
    private @Nullable Stop completeComments(Grant source, GHPullRequestReview review) {
        var comments = review.getComments();
        if (comments == null
                || comments.getNodes() == null
                || comments.getPageInfo() == null
                || !comments.getPageInfo().getHasNextPage()) return null;
        var args = new Arguments(Map.of("reviewId", review.getId()), Map.of(), new Page(LARGE_PAGE_SIZE, true));
        return switch (reads.rest(source, COMMENTS, args, comments.getNodes(), true, comments.getPageInfo())) {
            case Whole<GHPullRequestReviewComment>(var all) -> {
                comments.setNodes(all);
                yield null;
            }
            case Incomplete<GHPullRequestReviewComment>(var some, var stop) -> {
                comments.setNodes(some);
                yield stop;
            }
        };
    }
}
