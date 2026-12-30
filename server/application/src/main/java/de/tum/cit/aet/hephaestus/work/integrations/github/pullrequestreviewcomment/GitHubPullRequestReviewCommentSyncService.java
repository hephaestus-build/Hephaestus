package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier.rethrowIfStopped;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlErrorUtils.isNotFoundError;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlErrorUtils.isPullRequestRefused;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.DEFAULT_PAGE_SIZE;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.LARGE_PAGE_SIZE;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.MAX_PAGINATION_PAGES;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.adaptPageSize;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier.Category;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlSyncCoordinator.GraphQlClassificationContext;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GraphQlConnectionOverflowDetector;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHCommentAuthorAssociation;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestReviewCommentConnection;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestReviewCommentState;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestReviewThreadConnection;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.GitHubReviewThreadDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment.dto.GitHubPullRequestReviewCommentEventDTO.GitHubReviewCommentDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.FieldAccessException;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;

/**
 * Service for synchronizing GitHub pull request review comments via GraphQL API.
 * <p>
 * This service fetches pull request review comments via GraphQL (through review threads)
 * and uses GitHubPullRequestReviewCommentProcessor for persistence. It supports syncing
 * comments for a single PR or all PRs in a repository.
 * <p>
 * <b>Note:</b> Most review threads and comments are fetched inline with PRs via
 * GetRepositoryPullRequests query. This service is primarily used to:
 * <ul>
 *   <li>Process thread data from the embedded response</li>
 *   <li>Fetch remaining threads for PRs that have more than 10 (embedded limit)</li>
 *   <li>Handle standalone comment sync when PRs aren't involved</li>
 * </ul>
 * <p>
 * <b>Threading Model:</b> GraphQL provides explicit thread structure via reviewThreads,
 * which is more accurate than the synthetic threading from webhooks. This service
 * creates/updates threads based on GraphQL data and associates comments with them.
 *
 * @see de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.GitHubPullRequestSyncService
 */
@Service
public class GitHubPullRequestReviewCommentSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitHubPullRequestReviewCommentSyncService.class);
    private static final String GET_PR_REVIEW_COMMENTS_DOCUMENT = "GetPullRequestReviewComments";
    private static final String GET_THREAD_COMMENTS_DOCUMENT = "GetThreadComments";

    private final PullRequestReviewThreadRepository threadRepository;
    private final GitHubGraphQlClientProvider graphQlClientProvider;
    private final GitHubPullRequestReviewCommentProcessor commentProcessor;
    private final GitHubUserProcessor userProcessor;
    private final GitHubSyncProperties syncProperties;
    private final GitHubExceptionClassifier exceptionClassifier;
    private final SourceWrites sourceWrites;
    private final GitHubGraphQlSyncCoordinator graphQlSyncHelper;
    private static final int MAX_RETRY_ATTEMPTS = 3;

    public GitHubPullRequestReviewCommentSyncService(
            PullRequestReviewThreadRepository threadRepository,
            GitHubGraphQlClientProvider graphQlClientProvider,
            GitHubPullRequestReviewCommentProcessor commentProcessor,
            GitHubUserProcessor userProcessor,
            GitHubSyncProperties syncProperties,
            GitHubExceptionClassifier exceptionClassifier,
            GitHubGraphQlSyncCoordinator graphQlSyncHelper,
            SourceWrites sourceWrites) {
        this.threadRepository = threadRepository;
        this.graphQlClientProvider = graphQlClientProvider;
        this.commentProcessor = commentProcessor;
        this.userProcessor = userProcessor;
        this.syncProperties = syncProperties;
        this.exceptionClassifier = exceptionClassifier;
        this.graphQlSyncHelper = graphQlSyncHelper;
        this.sourceWrites = sourceWrites;
    }

    /**
     * Reads the comments of an embedded thread that its page did not carry, so that the thread holds all of them. It
     * asks GitHub, which can wait out a rate limit, so it runs before the page's transaction opens.
     *
     * @param threadDto the review thread DTO, whose comments connection receives the remaining comments
     * @param scopeId   the scope ID for authentication
     * @return how the read of the thread's comments ended
     */
    public SyncResult.Status completeThreadComments(GitHubReviewThreadDTO threadDto, Long scopeId) {
        GHPullRequestReviewCommentConnection commentsConnection = threadDto.commentsConnection();
        if (commentsConnection == null || commentsConnection.getNodes() == null) {
            return SyncResult.Status.COMPLETED;
        }
        var commentsPageInfo = commentsConnection.getPageInfo();
        if (commentsPageInfo == null || !Boolean.TRUE.equals(commentsPageInfo.getHasNextPage())) {
            return SyncResult.Status.COMPLETED;
        }
        return fetchAllRemainingThreadComments(
                threadDto.nodeId(), commentsConnection, commentsPageInfo.getEndCursor(), scopeId);
    }

    /**
     * Stores a review thread DTO and its comments, as {@link #completeThreadComments} left them.
     * <p>
     * Called from the pull request sync and the backfill when processing threads embedded in the PR response.
     *
     * @param threadDto   the review thread DTO
     * @param pullRequest the pull request the thread belongs to
     * @param scopeId     the scope ID of the sync
     * @param read        how the read of the thread's comments ended
     * @return the comments synced from this thread, and whether the read reached the end of them
     */
    public ThreadSync processThread(
            GitHubReviewThreadDTO threadDto, PullRequest pullRequest, Long scopeId, SyncResult.Status read) {
        if (threadDto == null) {
            return ThreadSync.NOTHING;
        }
        return processThreadFromDto(threadDto, pullRequest, scopeId, read);
    }

    /**
     * Stores a review thread DTO and its comments.
     *
     * @param threadDto   the review thread DTO
     * @param pullRequest the pull request the thread belongs to
     * @param scopeId     the scope ID of the sync
     * @param read        how the read of the thread's comments ended
     * @return the comments synced from this thread, and how their read ended
     */
    private ThreadSync processThreadFromDto(
            GitHubReviewThreadDTO threadDto, PullRequest pullRequest, Long scopeId, SyncResult.Status read) {
        if (threadDto == null) {
            return ThreadSync.NOTHING;
        }

        GHPullRequestReviewCommentConnection commentsConnection = threadDto.commentsConnection();
        if (commentsConnection == null || commentsConnection.getNodes() == null) {
            return ThreadSync.NOTHING;
        }

        // A personal token can see its owner's draft. Do not derive even the thread identity from it.
        var graphQlComments = commentsConnection.getNodes().stream()
                .filter(comment -> comment != null && comment.getState() == GHPullRequestReviewCommentState.SUBMITTED)
                .toList();
        if (graphQlComments.isEmpty()) {
            return new ThreadSync(0, read);
        }

        var firstComment = graphQlComments.get(0);
        Long firstId = extractDatabaseId(firstComment);
        if (firstId == null) {
            log.warn("Skipped thread: reason=missingDatabaseIdOnFirstComment, threadId={}", threadDto.nodeId());
            return new ThreadSync(0, SyncResult.Status.COMPLETED_WITH_WARNINGS);
        }

        var commentIds = graphQlComments.stream()
                .map(this::extractDatabaseId)
                .filter(Objects::nonNull)
                .toList();
        PullRequestReviewThread thread =
                getOrCreateThreadFromDto(firstId, commentIds, threadDto, pullRequest, firstComment);

        return new ThreadSync(storeComments(graphQlComments, thread, pullRequest, scopeId), read);
    }

    /** Stores the comments of a thread and returns how many of them the mirror now holds. */
    private int storeComments(
            List<GHPullRequestReviewComment> graphQlComments,
            PullRequestReviewThread thread,
            PullRequest pullRequest,
            Long scopeId) {
        // Create processing context for sync operations to enable activity event creation
        ProcessingContext context =
                ProcessingContext.forSync(scopeId, pullRequest.requireRepository(), IdentityProviderType.GITHUB);

        int synced = 0;
        PullRequestReviewComment rootComment = null;
        for (var graphQlComment : graphQlComments) {
            GitHubReviewCommentDTO dto = convertToDTO(graphQlComment, thread);
            if (dto != null) {
                PullRequestReviewComment comment = commentProcessor.processCreated(dto, pullRequest, thread, context);
                if (comment != null) {
                    synced++;
                    if (rootComment == null && belongsTo(thread, comment)) {
                        rootComment = comment;
                    }
                }
            }
        }

        // The root comment goes into its column alone: this read holds no thread lock, so saving the loaded row back
        // could overwrite a resolve or a node id written meanwhile.
        if (rootComment != null && thread.getRootComment() == null)
            threadRepository.completeRootComment(Objects.requireNonNull(thread.getId()), rootComment);

        return synced;
    }

    private static boolean belongsTo(PullRequestReviewThread thread, PullRequestReviewComment comment) {
        return comment.getThread() != null && Objects.equals(comment.getThread().getId(), thread.getId());
    }

    /**
     * Fetches all remaining comments for a thread when the initial query hit the pagination limit.
     * This method modifies the commentsConnection's nodes list in place by adding all fetched comments.
     *
     * @param threadNodeId       the node ID of the thread (for pagination queries)
     * @param commentsConnection the existing comments connection to update
     * @param startCursor        the cursor to start fetching from
     * @return how the read of the thread's comments ended
     */
    private SyncResult.Status fetchAllRemainingThreadComments(
            String threadNodeId,
            GHPullRequestReviewCommentConnection commentsConnection,
            String startCursor,
            Long scopeId) {
        if (commentsConnection == null || commentsConnection.getNodes() == null) {
            return SyncResult.Status.COMPLETED;
        }

        HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, syncProperties.graphqlTimeout());

        // Create a mutable list to collect all comments
        List<GHPullRequestReviewComment> allComments = new ArrayList<>(commentsConnection.getNodes());

        String cursor = startCursor;
        boolean hasMore = true;
        boolean rateLimited = false;
        int fetchedPages = 0;
        int retryAttempt = 0;
        int reportedTotalCount = -1;

        while (hasMore) {
            // Check for interrupt (e.g., during application shutdown)
            if (Thread.interrupted()) {
                log.info(
                        "Thread comments fetch interrupted (shutdown requested): threadId={}, fetchedPages={}",
                        threadNodeId,
                        fetchedPages);
                Thread.currentThread().interrupt();
                break;
            }

            fetchedPages++;
            if (fetchedPages > MAX_PAGINATION_PAGES) {
                log.warn(
                        "Reached maximum pagination limit for thread comments: threadId={}, limit={}",
                        threadNodeId,
                        MAX_PAGINATION_PAGES);
                break;
            }

            try {

                ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(
                                GET_THREAD_COMMENTS_DOCUMENT)
                        .variable("threadId", threadNodeId)
                        .variable(
                                "first",
                                adaptPageSize(LARGE_PAGE_SIZE, graphQlClientProvider.getRateLimitRemaining(scopeId)))
                        .variable("after", cursor));

                if (response == null || !response.isValid()) {
                    ClassificationResult classification = graphQlSyncHelper.classifyGraphQlErrors(response);
                    if (classification != null) {
                        if (graphQlSyncHelper.handleGraphQlClassification(new GraphQlClassificationContext(
                                classification,
                                retryAttempt,
                                MAX_RETRY_ATTEMPTS,
                                "thread comments fetch",
                                "threadId",
                                threadNodeId,
                                log))) {
                            retryAttempt++;
                            continue;
                        }
                        rateLimited = classification.category() == Category.RATE_LIMITED;
                        break;
                    }
                    log.warn(
                            "Invalid GraphQL response for thread comments: threadId={}, errors={}",
                            threadNodeId,
                            response != null ? response.getErrors() : "null");
                    break;
                }

                // Check if we should pause due to rate limiting
                if (graphQlClientProvider.isRateLimitCritical(scopeId)) {
                    if (!graphQlSyncHelper.waitForRateLimitIfNeeded(
                            scopeId, "thread comments fetch", "threadId", threadNodeId, log)) {
                        rateLimited = true;
                        break;
                    }
                }

                GHPullRequestReviewCommentConnection fetchedConnection =
                        response.field("node.comments").toEntity(GHPullRequestReviewCommentConnection.class);

                if (fetchedConnection == null || fetchedConnection.getNodes() == null) {
                    break;
                }

                if (reportedTotalCount < 0) {
                    reportedTotalCount = fetchedConnection.getTotalCount();
                }

                allComments.addAll(fetchedConnection.getNodes());

                GHPageInfo pageInfo = fetchedConnection.getPageInfo();
                hasMore = pageInfo != null && Boolean.TRUE.equals(pageInfo.getHasNextPage());
                cursor = pageInfo != null ? pageInfo.getEndCursor() : null;
                retryAttempt = 0;
            } catch (Exception e) {
                rethrowIfStopped(e);
                ClassificationResult classification = exceptionClassifier.classifyWithDetails(e);
                if (!graphQlSyncHelper.handleGraphQlClassification(new GraphQlClassificationContext(
                        classification,
                        retryAttempt,
                        MAX_RETRY_ATTEMPTS,
                        "thread comments fetch",
                        "threadId",
                        threadNodeId,
                        log))) {
                    rateLimited = classification.category() == Category.RATE_LIMITED;
                    break;
                }
                retryAttempt++;
            }
        }

        // allComments holds the embedded first page + every paginated page (raw), apples-to-apples
        // with the thread's comments.totalCount.
        if (reportedTotalCount >= 0) {
            GraphQlConnectionOverflowDetector.checkPaginated(
                    "threadComments", allComments.size(), reportedTotalCount, hasMore, "threadId=" + threadNodeId);
        }

        // Update the connection's comments with the complete list
        commentsConnection.setNodes(allComments);

        if (fetchedPages > 0) {
            log.debug(
                    "Fetched additional thread comments: threadId={}, pageCount={}, totalComments={}",
                    threadNodeId,
                    fetchedPages,
                    allComments.size());
        }
        return SyncResult.ofListRead(hasMore, rateLimited, 0).status();
    }

    /**
     * Gets or creates a thread based on DTO data.
     * <p>
     * Since PullRequestReviewThread in GitHub's GraphQL API doesn't have timestamp fields,
     * we derive the thread's createdAt and updatedAt from the first (root) comment's timestamps.
     *
     * @param firstId the native id to use if this thread is new
     * @param commentIds the ids GitHub lists in the thread now
     * @param threadDto    the thread DTO data
     * @param pullRequest  the pull request the thread belongs to
     * @param firstComment the first comment in the thread (used for timestamps)
     * @return the created or existing thread
     */
    private PullRequestReviewThread getOrCreateThreadFromDto(
            long firstId,
            List<Long> commentIds,
            GitHubReviewThreadDTO threadDto,
            PullRequest pullRequest,
            GHPullRequestReviewComment firstComment) {
        Long providerId = pullRequest.requireRepository().getProviderId();
        return threadRepository
                .findNativeIdByNodeOrComments(providerId, pullRequest.getId(), threadDto.nodeId(), commentIds, firstId)
                .flatMap(id -> threadRepository.findByNativeIdAndProviderId(id, providerId))
                .map(thread -> completeNodeId(thread, threadDto.nodeId()))
                .orElseGet(() -> {
                    PullRequestReviewThread thread = new PullRequestReviewThread();
                    thread.setNativeId(firstId);
                    thread.setProviderId(pullRequest.requireRepository().getProviderId());
                    thread.setNodeId(threadDto.nodeId());
                    thread.setPullRequest(pullRequest);
                    thread.setPath(threadDto.path());
                    thread.setLine(threadDto.line());
                    thread.setStartLine(threadDto.startLine());
                    thread.setSide(mapDiffSideString(threadDto.diffSide()));
                    thread.setStartSide(mapDiffSideString(threadDto.startDiffSide()));
                    thread.setOutdated(threadDto.isOutdated());
                    thread.setCollapsed(threadDto.isCollapsed());

                    // Set timestamps from the first (root) comment
                    // PullRequestReviewThread doesn't have its own timestamps in GitHub API,
                    // so we use the first comment's timestamps as a proxy
                    if (firstComment != null) {
                        if (firstComment.getCreatedAt() != null) {
                            thread.setCreatedAt(firstComment.getCreatedAt().toInstant());
                        }
                        if (firstComment.getUpdatedAt() != null) {
                            thread.setUpdatedAt(firstComment.getUpdatedAt().toInstant());
                        }
                    }

                    // Map resolved state and resolvedBy user
                    if (threadDto.isResolved()) {
                        thread.setState(PullRequestReviewThread.State.RESOLVED);
                        User resolvedBy = resolver(threadDto.resolvedBy(), providerId);
                        if (resolvedBy != null) thread.setResolvedBy(resolvedBy);
                    } else {
                        thread.setState(PullRequestReviewThread.State.UNRESOLVED);
                    }

                    return threadRepository.save(thread);
                });
    }

    /**
     * Completes the node id of a thread that the review-comment webhook stored without one. Only the identity, in one
     * column: the resolve and unresolve events own a stored thread's resolution and order it, and this read holds no
     * lock, so the loaded row is never saved back.
     */
    private PullRequestReviewThread completeNodeId(PullRequestReviewThread thread, @Nullable String nodeId) {
        if (nodeId == null || nodeId.equals(thread.getNodeId())) return thread;
        if (thread.getNodeId() != null)
            log.warn("Kept stored thread node id: reason=readNamesAnother, threadId={}", thread.getId());
        else threadRepository.completeNodeId(Objects.requireNonNull(thread.getId()), nodeId);
        return thread;
    }

    /**
     * Maps a diff side string to the entity Side enum.
     */
    private PullRequestReviewComment.@Nullable Side mapDiffSideString(@Nullable String diffSide) {
        if (diffSide == null) {
            return null;
        }
        return switch (diffSide) {
            case "LEFT" -> PullRequestReviewComment.Side.LEFT;
            case "RIGHT" -> PullRequestReviewComment.Side.RIGHT;
            default -> null;
        };
    }

    /** The resolver of a new thread. An erased person resolves it as nobody (#6188). */
    private @Nullable User resolver(@Nullable GitHubUserDTO dto, Long providerId) {
        if (dto == null || userProcessor.erased(providerId, dto.getDatabaseId())) return null;
        return userProcessor.ensureExists(dto, providerId);
    }

    /** The documents select only {@code fullDatabaseId}; GitHub deprecated the 32-bit {@code databaseId}. */
    private @Nullable Long extractDatabaseId(@Nullable GHPullRequestReviewComment graphQlComment) {
        if (graphQlComment == null) {
            return null;
        }
        BigInteger fullDbId = graphQlComment.getFullDatabaseId();
        return fullDbId != null ? fullDbId.longValue() : null;
    }

    /**
     * Converts a GraphQL GHPullRequestReviewComment to a GitHubReviewCommentDTO.
     *
     * @param graphQlComment the GraphQL review comment
     * @param thread         the thread this comment belongs to
     * @return the DTO for processing, or null if databaseId is missing
     */
    private @Nullable GitHubReviewCommentDTO convertToDTO(
            GHPullRequestReviewComment graphQlComment, PullRequestReviewThread thread) {
        if (graphQlComment == null) {
            return null;
        }

        Long databaseId = extractDatabaseId(graphQlComment);
        if (databaseId == null) {
            log.warn("Skipped comment with missing databaseId: nodeId={}", graphQlComment.getId());
            return null;
        }

        // Convert author - use fromActor to handle all GHActor types (User, Bot, Mannequin, Organization)
        GitHubUserDTO author = GitHubUserDTO.fromActor(graphQlComment.getAuthor());

        // Convert author association
        String authorAssociation = convertAuthorAssociation(graphQlComment.getAuthorAssociation());

        Long reviewId = null;
        if (graphQlComment.getPullRequestReview() != null) {
            BigInteger reviewFullDbId = graphQlComment.getPullRequestReview().getFullDatabaseId();
            reviewId = reviewFullDbId != null ? reviewFullDbId.longValue() : null;
        }

        Long inReplyToId = extractDatabaseId(graphQlComment.getReplyTo());

        // GraphQL comment doesn't have direct side field, use thread's side
        String side =
                (thread != null && thread.getSide() != null) ? thread.getSide().name() : null;

        // Extract htmlUrl from GraphQL url field
        String htmlUrl =
                graphQlComment.getUrl() != null ? graphQlComment.getUrl().toString() : null;

        return new GitHubReviewCommentDTO(
                databaseId, // id
                graphQlComment.getId(), // nodeId
                graphQlComment.getDiffHunk(), // diffHunk
                graphQlComment.getPath(), // path
                graphQlComment.getBody(), // body
                htmlUrl, // htmlUrl - from GraphQL url field
                author, // author
                graphQlComment.getCreatedAt() != null
                        ? graphQlComment.getCreatedAt().toInstant()
                        : null, // createdAt
                graphQlComment.getUpdatedAt() != null
                        ? graphQlComment.getUpdatedAt().toInstant()
                        : null, // updatedAt
                reviewId, // reviewId
                graphQlComment.getCommit() != null ? graphQlComment.getCommit().getOid() : null, // commitId
                graphQlComment.getOriginalCommit() != null
                        ? graphQlComment.getOriginalCommit().getOid()
                        : null, // originalCommitId
                authorAssociation, // authorAssociation
                graphQlComment.getLine(), // line
                graphQlComment.getOriginalLine(), // originalLine
                graphQlComment.getStartLine(), // startLine
                graphQlComment.getOriginalStartLine(), // originalStartLine
                side, // side
                null, // startSide
                inReplyToId, // inReplyToId
                graphQlComment.getOutdated() // outdated
                );
    }

    /**
     * Converts a GraphQL GHCommentAuthorAssociation to its string representation.
     *
     * @param association the GraphQL author association
     * @return the string representation
     */
    private String convertAuthorAssociation(GHCommentAuthorAssociation association) {
        if (association == null) {
            return "NONE";
        }
        return association.name();
    }

    /** A review thread as GitHub listed it, with how the read of its remaining comments ended. */
    private record FetchedThread(GitHubReviewThreadDTO thread, SyncResult.Status read) {}

    /** Stores the threads and returns their comment count and the worst read among them. */
    private ThreadSync writeThreads(List<FetchedThread> fetched, PullRequest pullRequest, Long scopeId) {
        int comments = 0;
        SyncResult.Status worst = SyncResult.Status.COMPLETED;
        for (FetchedThread entry : fetched) {
            ThreadSync thread = processThreadFromDto(entry.thread(), pullRequest, scopeId, entry.read());
            comments += thread.comments();
            if (thread.read().isWorseThan(worst)) worst = thread.read();
        }
        return new ThreadSync(comments, worst);
    }

    /** What one thread's read did: the comments it synced, and how its read of them ended. */
    public record ThreadSync(int comments, SyncResult.Status read) {
        static final ThreadSync NOTHING = new ThreadSync(0, SyncResult.Status.COMPLETED);

        public boolean whole() {
            return read == SyncResult.Status.COMPLETED;
        }
    }

    /**
     * Synchronizes remaining review threads for a pull request, starting from the given cursor.
     * <p>
     * This method is called by GitHubPullRequestSyncService when a PR has more than 10 review threads
     * (the embedded limit in GetRepositoryPullRequests query). It continues pagination from where
     * the embedded threads left off, avoiding re-fetching already synced threads.
     *
     * @param scopeId     the scope ID for authentication
     * @param pullRequest the pull request to fetch remaining threads for
     * @param startCursor the pagination cursor to start from (from embedded threads)
     * @return number of additional comments synced
     */
    public SyncResult syncRemainingThreads(Long scopeId, PullRequest pullRequest, @Nullable String startCursor) {
        if (pullRequest == null) {
            log.warn("Skipped remaining thread sync: reason=prIsNull");
            return SyncResult.completed(0);
        }

        Repository repository = pullRequest.requireRepository();
        if (repository == null) {
            log.warn("Skipped remaining thread sync: reason=prHasNoRepository, prId={}", pullRequest.getId());
            return SyncResult.completed(0);
        }

        String safeNameWithOwner = sanitizeForLog(repository.getNameWithOwner());
        Optional<RepositoryOwnerAndName> parsedName = GitHubRepositoryNameParser.parse(repository.getNameWithOwner());
        if (parsedName.isEmpty()) {
            log.warn("Skipped remaining thread sync: reason=invalidRepoNameFormat, repoName={}", safeNameWithOwner);
            return SyncResult.completed(0);
        }
        String owner = parsedName.get().owner();
        String name = parsedName.get().name();

        SourceGrant grant = sourceWrites.begin(scopeId, IntegrationKind.GITHUB);

        HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, syncProperties.extendedGraphqlTimeout());

        log.debug(
                "Starting remaining thread sync: repoName={}, prNumber={}, startCursor={}",
                safeNameWithOwner,
                pullRequest.getNumber(),
                startCursor != null ? startCursor.substring(0, Math.min(20, startCursor.length())) + "..." : "null");

        List<FetchedThread> fetched = new ArrayList<>();
        SyncResult read;
        try {
            String cursor = startCursor;
            boolean hasNextPage = true;
            boolean rateLimited = false;
            int pageCount = 0;

            while (hasNextPage) {
                // Check for interrupt (e.g., during application shutdown)
                if (Thread.interrupted()) {
                    log.info(
                            "Remaining thread sync interrupted (shutdown requested): repoName={}, prNumber={}, pageCount={}",
                            safeNameWithOwner,
                            pullRequest.getNumber(),
                            pageCount);
                    Thread.currentThread().interrupt();
                    break;
                }

                pageCount++;
                if (pageCount >= MAX_PAGINATION_PAGES) {
                    log.warn(
                            "Reached maximum pagination limit for remaining thread sync: repoName={}, prNumber={}, limit={}",
                            safeNameWithOwner,
                            pullRequest.getNumber(),
                            MAX_PAGINATION_PAGES);
                    break;
                }

                ClientGraphQlResponse graphQlResponse = ScmGraphQlRead.execute(client.documentName(
                                GET_PR_REVIEW_COMMENTS_DOCUMENT)
                        .variable("owner", owner)
                        .variable("name", name)
                        .variable("number", pullRequest.getNumber())
                        .variable(
                                "first",
                                adaptPageSize(DEFAULT_PAGE_SIZE, graphQlClientProvider.getRateLimitRemaining(scopeId)))
                        .variable("after", cursor));

                if (isPullRequestRefused(graphQlResponse)) {
                    if (cursor == null) return SyncResult.abortedError(0);
                    break;
                }
                if (graphQlResponse == null || !graphQlResponse.isValid()) {
                    log.warn(
                            "Received invalid GraphQL response: repoName={}, prNumber={}, errors={}",
                            safeNameWithOwner,
                            pullRequest.getNumber(),
                            graphQlResponse != null ? graphQlResponse.getErrors() : "null");
                    break;
                }

                // Check if we should pause due to rate limiting
                if (graphQlClientProvider.isRateLimitCritical(scopeId)) {
                    log.warn(
                            "Aborting remaining thread sync due to critical rate limit: repoName={}, prNumber={}",
                            safeNameWithOwner,
                            pullRequest.getNumber());
                    rateLimited = true;
                    break;
                }

                GHPullRequestReviewThreadConnection response = graphQlResponse
                        .field("repository.pullRequest.reviewThreads")
                        .toEntity(GHPullRequestReviewThreadConnection.class);

                if (response == null || response.getNodes() == null) {
                    log.warn(
                            "Remaining thread sync stopped on empty response: repoName={}, prNumber={}",
                            safeNameWithOwner,
                            pullRequest.getNumber());
                    break;
                }

                for (var graphQlThread : response.getNodes()) {
                    if (graphQlThread != null) {
                        var dto = Objects.requireNonNull(GitHubReviewThreadDTO.fromReviewThread(graphQlThread));
                        var status = completeThreadComments(dto, scopeId);
                        fetched.add(new FetchedThread(dto, status));
                        if (status == SyncResult.Status.ABORTED_RATE_LIMIT) {
                            rateLimited = true;
                            break;
                        }
                    }
                }

                if (rateLimited) break;
                var pageInfo = response.getPageInfo();
                hasNextPage = pageInfo != null && Boolean.TRUE.equals(pageInfo.getHasNextPage());
                cursor = pageInfo != null ? pageInfo.getEndCursor() : null;
            }

            // No overflow check here: this continuation only covers the pages after startCursor, so
            // comparing its partial count against the full reviewThreads.totalCount is meaningless.
            // Early stops are already logged at their break sites above.
            read = SyncResult.ofListRead(hasNextPage, rateLimited, 0);
        } catch (FieldAccessException e) {
            if (isNotFoundError(e.getResponse(), "repository.pullRequest")) {
                log.debug(
                        "Skipped remaining thread sync: reason=prDeletedFromGitHub, repoName={}, prNumber={}",
                        safeNameWithOwner,
                        pullRequest.getNumber());
                read = SyncResult.completedWithWarnings(0);
            } else {
                log.error(
                        "Failed to sync remaining threads: repoName={}, prNumber={}",
                        safeNameWithOwner,
                        pullRequest.getNumber(),
                        e);
                read = SyncResult.completedWithWarnings(0);
            }
        } catch (Exception e) {
            rethrowIfStopped(e);
            ClassificationResult classification = exceptionClassifier.classifyWithDetails(e);
            switch (classification.category()) {
                case RATE_LIMITED ->
                    log.warn(
                            "Rate limited during remaining thread sync: repoName={}, prNumber={}, message={}",
                            safeNameWithOwner,
                            pullRequest.getNumber(),
                            classification.message());
                case NOT_FOUND ->
                    log.warn(
                            "Resource not found during remaining thread sync: repoName={}, prNumber={}, message={}",
                            safeNameWithOwner,
                            pullRequest.getNumber(),
                            classification.message());
                case AUTH_ERROR, FORBIDDEN -> {
                    log.error(
                            "Authentication error during remaining thread sync: repoName={}, prNumber={}, message={}",
                            safeNameWithOwner,
                            pullRequest.getNumber(),
                            classification.message());
                    throw e;
                }
                case RETRYABLE, UNAVAILABLE ->
                    log.warn(
                            "Retryable error during remaining thread sync: repoName={}, prNumber={}, message={}",
                            safeNameWithOwner,
                            pullRequest.getNumber(),
                            classification.message());
                default ->
                    log.error(
                            "Unexpected error during remaining thread sync: repoName={}, prNumber={}, message={}",
                            safeNameWithOwner,
                            pullRequest.getNumber(),
                            classification.message(),
                            e);
            }
            exceptionClassifier.recordFailure(classification.category());
            read = SyncResult.ofListRead(true, classification.category() == Category.RATE_LIMITED, 0);
        }

        // The threads GitHub returned before any stop are stored in one short transaction, outside the handlers
        // above, so that a database error reaches the caller's retry.
        ThreadSync stored = fetched.isEmpty()
                ? ThreadSync.NOTHING
                : sourceWrites.write(grant, () -> writeThreads(fetched, pullRequest, scopeId));
        log.debug(
                "Completed remaining thread sync: repoName={}, prNumber={}, additionalComments={}",
                safeNameWithOwner,
                pullRequest.getNumber(),
                stored.comments());
        return SyncResult.merge(read, new SyncResult(stored.read(), stored.comments()));
    }
}
