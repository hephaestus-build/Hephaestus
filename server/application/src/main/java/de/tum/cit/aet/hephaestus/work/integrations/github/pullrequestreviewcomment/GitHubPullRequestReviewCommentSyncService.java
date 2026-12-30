package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.DEFAULT_PAGE_SIZE;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.LARGE_PAGE_SIZE;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Timeout;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads.ListQuery;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHCommentAuthorAssociation;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestReviewCommentConnection;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestReviewCommentState;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.GitHubReviewThreadDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment.dto.GitHubPullRequestReviewCommentEventDTO.GitHubReviewCommentDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ListRead.Incomplete;
import de.tum.cit.aet.hephaestus.work.spi.ListRead.Stop;
import de.tum.cit.aet.hephaestus.work.spi.ListRead.Whole;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
    private static final ListQuery<GHPullRequestReviewThread> THREADS = ListQuery.nodes(
            "GetPullRequestReviewComments", "repository.pullRequest.reviewThreads", GHPullRequestReviewThread.class);
    private static final ListQuery<GHPullRequestReviewComment> COMMENTS =
            ListQuery.nodes("GetThreadComments", "node.comments", GHPullRequestReviewComment.class);

    private final PullRequestReviewThreadRepository threadRepository;
    private final GitHubPullRequestReviewCommentProcessor commentProcessor;
    private final GitHubUserProcessor userProcessor;
    private final SourceWrites sourceWrites;
    private final GitHubReads reads;

    public GitHubPullRequestReviewCommentSyncService(
            PullRequestReviewThreadRepository threadRepository,
            GitHubPullRequestReviewCommentProcessor commentProcessor,
            GitHubUserProcessor userProcessor,
            SourceWrites sourceWrites,
            GitHubReads reads) {
        this.reads = reads;
        this.threadRepository = threadRepository;
        this.commentProcessor = commentProcessor;
        this.userProcessor = userProcessor;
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
        return completeThreadComments(() -> reads.begin(scopeId), threadDto);
    }

    private SyncResult.Status completeThreadComments(Supplier<Grant> source, GitHubReviewThreadDTO threadDto) {
        var comments = threadDto.commentsConnection();
        if (comments == null
                || comments.getNodes() == null
                || comments.getPageInfo() == null
                || !comments.getPageInfo().getHasNextPage()) return SyncResult.Status.COMPLETED;
        var args = new Arguments(Map.of("threadId", threadDto.nodeId()), Map.of(), new Page(LARGE_PAGE_SIZE, true));
        return switch (reads.rest(source.get(), COMMENTS, args, comments.getNodes(), true, comments.getPageInfo())) {
            case Whole<GHPullRequestReviewComment>(var all) -> {
                comments.setNodes(all);
                yield SyncResult.Status.COMPLETED;
            }
            case Incomplete<GHPullRequestReviewComment>(var some, var stop) -> {
                comments.setNodes(some);
                yield SyncResult.ofListRead(stop, 0).status();
            }
        };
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
        var text = new HashMap<>(Map.of(
                "owner", parsedName.get().owner(),
                "name", parsedName.get().name()));
        if (startCursor != null) text.put("after", startCursor);
        var args = new Arguments(
                Map.copyOf(text),
                Map.of("number", pullRequest.getNumber()),
                new Page(DEFAULT_PAGE_SIZE, true),
                Timeout.EXTENDED);
        var stored = new AtomicReference<>(new SyncResult(SyncResult.Status.COMPLETED, 0));
        var stop = reads.pages(reads.begin(scopeId), THREADS, args, page -> {
            List<FetchedThread> fetched = new ArrayList<>();
            boolean throttled = false;
            for (var answered : page.items()) {
                var thread = Objects.requireNonNull(GitHubReviewThreadDTO.fromReviewThread(answered));
                var status = completeThreadComments(page::grant, thread);
                fetched.add(new FetchedThread(thread, status));
                throttled = status == SyncResult.Status.ABORTED_RATE_LIMIT;
                if (throttled) break;
            }
            ThreadSync written = sourceWrites.write(
                    GitHubReads.writeGrant(page.grant()), () -> writeThreads(fetched, pullRequest, scopeId));
            stored.updateAndGet(before -> SyncResult.merge(before, new SyncResult(written.read(), written.comments())));
            return throttled ? Stop.RATE_LIMITED : null;
        });
        if (stop == Stop.NOT_VISIBLE && startCursor == null) return SyncResult.abortedError(0);
        log.debug(
                "Completed remaining thread sync: repoName={}, prNumber={}, additionalComments={}",
                safeNameWithOwner,
                pullRequest.getNumber(),
                stored.get().count());
        return SyncResult.merge(SyncResult.ofListRead(stop, 0), stored.get());
    }
}
