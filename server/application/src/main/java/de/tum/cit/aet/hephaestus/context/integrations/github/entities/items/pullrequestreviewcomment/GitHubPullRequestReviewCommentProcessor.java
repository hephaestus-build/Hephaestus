package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.deleteditem.DeletedItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.deleteditem.DeletedItems;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.events.GitHubPayloads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestParents;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.dto.GitHubPullRequestReviewCommentEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewthread.PullRequestReviewThreadRepository;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Processor for GitHub pull request review comments.
 * <p>
 * This service handles the conversion of GitHubReviewCommentDTO to PullRequestReviewComment entities,
 * persists them, and publishes appropriate domain events.
 * <p>
 * <b>Design Principles:</b>
 * <ul>
 * <li>Single processing path for all data sources (sync and webhooks)</li>
 * <li>Idempotent operations via upsert pattern</li>
 * <li>Domain events published for reactive feature development</li>
 * <li>Works exclusively with DTOs for complete field coverage</li>
 * </ul>
 */
@Service
public class GitHubPullRequestReviewCommentProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitHubPullRequestReviewCommentProcessor.class);

    private final PullRequestReviewCommentRepository commentRepository;
    private final PullRequestRepository prRepository;
    private final PullRequestReviewRepository reviewRepository;
    private final PullRequestReviewThreadRepository threadRepository;
    private final GitHubUserProcessor userProcessor;
    private final ApplicationEventPublisher eventPublisher;
    private final GitHubPullRequestParents pullRequestParents;
    private final DeletedItems deletedItems;

    public GitHubPullRequestReviewCommentProcessor(
            PullRequestReviewCommentRepository commentRepository,
            PullRequestRepository prRepository,
            PullRequestReviewRepository reviewRepository,
            PullRequestReviewThreadRepository threadRepository,
            GitHubUserProcessor userProcessor,
            ApplicationEventPublisher eventPublisher,
            GitHubPullRequestParents pullRequestParents,
            DeletedItems deletedItems) {
        this.commentRepository = commentRepository;
        this.prRepository = prRepository;
        this.reviewRepository = reviewRepository;
        this.threadRepository = threadRepository;
        this.userProcessor = userProcessor;
        this.eventPublisher = eventPublisher;
        this.pullRequestParents = pullRequestParents;
        this.deletedItems = deletedItems;
    }

    /**
     * Process a GitHub review comment DTO and persist it as a PullRequestReviewComment entity,
     * creating a minimal parent PR entity if it doesn't exist.
     * <p>
     * This method solves the message ordering problem where review comment webhooks arrive
     * before the parent PR webhook. Instead of failing and retrying, we create
     * a minimal parent entity from the webhook's embedded PR data. The full entity
     * will be updated later when the proper PR webhook arrives or during GraphQL sync.
     * <p>
     * <b>Why this approach?</b>
     * <ul>
     *   <li>GitHub sends pull_request_review_comment events with embedded PR data</li>
     *   <li>The webhook includes PR id, number, title, body, state, etc.</li>
     *   <li>Creating a stub entity is better than losing data or retrying indefinitely</li>
     *   <li>The stub will be hydrated by the PR webhook or scheduled sync</li>
     * </ul>
     *
     * @param dto the GitHub review comment DTO
     * @param prDto the GitHub PR DTO from the webhook (contains parent entity data)
     * @param context processing context with scope information
     * @return the persisted PullRequestReviewComment entity, or null if processing failed
     */
    @Transactional
    public @Nullable PullRequestReviewComment processCreatedWithParentCreation(
            GitHubPullRequestReviewCommentEventDTO.GitHubReviewCommentDTO dto,
            GitHubPullRequestDTO prDto,
            ProcessingContext context) {
        if (dto == null || dto.id() == null) {
            log.warn("Skipped review comment processing: reason=nullOrMissingId");
            return null;
        }

        var existing = commentRepository
                .findForUpdateByNativeIdAndServerId(dto.id(), Objects.requireNonNull(context.serverId()))
                .orElse(null);
        if (existing != null) {
            linkReview(existing, dto.reviewId(), prDto.getDatabaseId());
            return null;
        }

        PullRequest pr = pullRequestParents.store(prDto, context);
        if (pr == null) {
            log.warn(
                    "Skipped review comment processing: reason=noParent, prNumber={}, commentId={}",
                    prDto.number(),
                    dto.id());
            return null;
        }

        return processCreatedInternal(dto, pr, null, context);
    }

    /** GraphQL supplies the thread even when the comment no longer names a parent. */
    @Transactional
    public @Nullable PullRequestReviewComment processCreated(
            GitHubPullRequestReviewCommentEventDTO.GitHubReviewCommentDTO dto,
            PullRequest pr,
            PullRequestReviewThread thread,
            ProcessingContext context) {
        return commentRepository
                .findForUpdateByNativeIdAndServerId(
                        Objects.requireNonNull(dto.id()), Objects.requireNonNull(context.serverId()))
                .map(comment -> {
                    linkReview(comment, dto.reviewId(), pr.getNativeId());
                    return comment;
                })
                .orElseGet(() -> processCreatedInternal(dto, pr, thread, context));
    }

    /**
     * Internal method that processes a review comment given a resolved parent PR.
     */
    private @Nullable PullRequestReviewComment processCreatedInternal(
            GitHubPullRequestReviewCommentEventDTO.GitHubReviewCommentDTO dto,
            PullRequest pr,
            @Nullable PullRequestReviewThread syncedThread,
            @NonNull ProcessingContext context) {
        long repositoryId = Objects.requireNonNull(context.repository()).getId();
        if (deletedItems.contains(repositoryId, DeletedItemKind.REVIEW_COMMENT, Objects.requireNonNull(dto.id()))) {
            log.debug("Skipped review comment: reason=deletedOnGitHub, commentId={}", dto.id());
            return null;
        }
        PullRequestReviewThread thread = syncedThread != null ? syncedThread : resolveThread(dto, pr);
        PullRequestReviewComment comment = createComment(dto, pr, thread);

        // An early webhook has no stored review to link. Backfill reads reviews before it reads the threads.
        if (syncedThread == null && comment.getReview() == null) prRepository.recordDiscussionRead(pr.getId(), false);
        PullRequestReviewComment saved = commentRepository.save(comment);
        eventPublisher.publishEvent(new ScmDomainEvent.ReviewCommentCreated(
                GitHubPayloads.reviewCommentData(saved), pr.getId(), context.event()));
        log.debug("Created review comment: commentId={}, threadId={}", dto.id(), thread.getId());
        return saved;
    }

    @Transactional
    public @Nullable PullRequestReviewComment processEdited(
            GitHubPullRequestReviewCommentEventDTO.GitHubReviewCommentDTO dto,
            Long prId,
            @NonNull ProcessingContext context) {
        return commentRepository
                .findForUpdateByNativeIdAndServerId(dto.id(), Objects.requireNonNull(context.serverId()))
                .map(comment -> {
                    linkReview(comment, dto.reviewId(), prId);
                    // An older edit would restore older words (sync-lifecycle.mdx).
                    if (comment.getUpdatedAt() != null
                            && dto.updatedAt() != null
                            && dto.updatedAt().isBefore(comment.getUpdatedAt())) {
                        log.debug("Skipped stale comment edit: commentId={}", dto.id());
                        return comment;
                    }
                    // A row with no author takes the payload's, before the words, so the item trigger sees an erased
                    // author in the same write and keeps no words (#6208). A marked row takes none: the trigger
                    // discards it, so the event must not name it.
                    if (comment.getAuthor() == null && !comment.isAuthoredTextErased() && dto.author() != null) {
                        ProviderUser author = userProcessor.findOrCreateAuthor(
                                dto.author(), Objects.requireNonNull(context.serverId()));
                        if (author != null) comment.setAuthor(author);
                    }
                    comment.setBody(dto.body());
                    comment.setUpdatedAt(dto.updatedAt());
                    PullRequestReviewComment saved = commentRepository.save(comment);
                    log.debug("Updated review comment: commentId={}", dto.id());
                    return saved;
                })
                .orElseGet(() -> {
                    log.debug("Skipped comment edit: reason=commentNotFound, commentId={}", dto.id());
                    return null;
                });
    }

    /** Deletes the comment and remembers its ID, so no later delivery stores the comment again. */
    @Transactional
    public void processDeleted(
            Long commentId, @Nullable String nodeId, GitHubPullRequestDTO pull, @NonNull ProcessingContext context) {
        long repository = Objects.requireNonNull(context.repository()).getId();
        deletedItems.add(repository, DeletedItemKind.REVIEW_COMMENT, List.of(commentId));
        var parent = prRepository
                .findByRepositoryIdAndNumber(repository, pull.number())
                .orElse(null);
        if (parent == null || !Objects.equals(parent.getNativeId(), pull.getDatabaseId())) return;
        commentRepository.deleteOnPullRequest(commentId, Objects.requireNonNull(context.serverId()), parent.getId());
        eventPublisher.publishEvent(
                new ScmDomainEvent.ReviewCommentDeleted(commentId, parent.getId(), nodeId, context.event()));
    }

    /** A comment can arrive before the review. A later delivery can supply the link without replacing the text. */
    private void linkReview(PullRequestReviewComment comment, @Nullable Long reviewId, @Nullable Long pullId) {
        if (reviewId == null || pullId == null || comment.getReview() != null || comment.isAuthoredTextErased()) return;
        var pull = comment.getPullRequest();
        if (pull == null || pull.getId() == null || !pullId.equals(pull.getNativeId())) return;
        reviewRepository
                .findByNativeIdAndServerId(reviewId, comment.getServerId())
                .filter(review -> review.getPullRequest() != null
                        && Objects.equals(review.getPullRequest().getId(), pull.getId()))
                .ifPresent(comment::setReview);
    }

    private PullRequestReviewComment createComment(
            GitHubPullRequestReviewCommentEventDTO.GitHubReviewCommentDTO dto,
            PullRequest pr,
            PullRequestReviewThread thread) {
        PullRequestReviewComment comment = new PullRequestReviewComment();
        comment.setNativeId(dto.id());
        comment.setServerId(pr.getRepository().getServerId());
        comment.setBody(dto.body());
        comment.setDiffHunk(dto.diffHunk());
        comment.setPath(dto.path());
        // htmlUrl is required - use DTO value or construct from PR htmlUrl and comment ID
        if (dto.htmlUrl() != null) {
            comment.setHtmlUrl(dto.htmlUrl());
        } else if (pr.getHtmlUrl() != null && dto.id() != null) {
            // Construct htmlUrl from PR URL and comment ID as fallback
            comment.setHtmlUrl(pr.getHtmlUrl() + "#discussion_r" + dto.id());
            log.debug("Constructed htmlUrl from PR URL for review comment: commentId={}", dto.id());
        } else {
            // Last resort fallback - should rarely happen
            log.warn("Unable to determine htmlUrl for review comment: commentId={}, prId={}", dto.id(), pr.getId());
            comment.setHtmlUrl("https://github.com");
        }
        comment.setCreatedAt(dto.createdAt());
        comment.setUpdatedAt(dto.updatedAt());
        comment.setPullRequest(pr);
        comment.setThread(thread);

        // The current location can move independently of the original review.
        comment.setCommitId(dto.commitId());
        if (dto.originalCommitId() != null) comment.setOriginalCommitId(dto.originalCommitId());
        comment.setLine(dto.line() != null ? dto.line() : 0);
        if (dto.originalLine() != null) comment.setOriginalLine(dto.originalLine());

        // Optional multi-line fields
        if (dto.startLine() != null) {
            comment.setStartLine(dto.startLine());
        }
        if (dto.originalStartLine() != null) {
            comment.setOriginalStartLine(dto.originalStartLine());
        }

        // Outdated flag (whether the comment's code context has changed)
        comment.setOutdated(dto.outdated());

        // The webhook supplies the diff side; sync uses the containing thread's side.
        if (dto.side() != null) {
            comment.setSide(mapSide(dto.side()));
        }
        if (dto.startSide() != null) {
            comment.setStartSide(mapSide(dto.startSide()));
        }

        linkReview(comment, dto.reviewId(), pr.getNativeId());

        // Link author if present - ensure user exists (create if needed)
        if (dto.author() != null) {
            ProviderUser author = userProcessor.findOrCreateAuthor(
                    dto.author(), pr.getRepository().getServerId());
            if (author != null) {
                comment.setAuthor(author);
            }
        }

        // Link to parent comment if this is a reply
        if (dto.inReplyToId() != null) {
            commentRepository
                    .findByNativeIdAndServerId(
                            dto.inReplyToId(), pr.getRepository().getServerId())
                    .ifPresent(comment::setInReplyTo);
        }

        return comment;
    }

    /**
     * Resolves or creates a thread for a comment.
     * <p>
     * If the comment is a reply (has inReplyToId), use the parent comment's thread.
     * Otherwise, create a new thread using the comment ID as the thread ID (synthetic thread).
     * <p>
     * <b>CRITICAL for reply ordering:</b> When a reply arrives before its parent comment,
     * we use the PARENT's ID as the thread ID (not this comment's ID). This ensures that
     * when the parent comment eventually arrives, it will be added to the same thread,
     * preserving the threading relationship.
     */
    private PullRequestReviewThread resolveThread(
            GitHubPullRequestReviewCommentEventDTO.GitHubReviewCommentDTO dto, PullRequest pr) {
        // If this is a reply, use the parent comment's thread
        if (dto.inReplyToId() != null) {
            // First try to get the thread from the existing parent comment
            Long serverId = pr.getRepository().getServerId();
            var parentThread = commentRepository
                    .findByNativeIdAndServerId(dto.inReplyToId(), serverId)
                    .map(PullRequestReviewComment::getThread)
                    .orElse(null);

            if (parentThread != null) {
                return parentThread;
            }

            // Parent comment doesn't exist yet (out-of-order message delivery).
            // Create/find a thread using the PARENT's ID so that when the parent
            // arrives later, it will find the same thread. This preserves threading.
            log.debug(
                    "Reply arrived before parent: commentId={}, inReplyToId={}, using parent's ID for thread",
                    dto.id(),
                    dto.inReplyToId());
            return findOrCreateThreadForParent(dto.inReplyToId(), dto, pr);
        }

        // Root comment - create a new thread using the comment ID as thread ID
        return createSyntheticThread(dto, pr);
    }

    /**
     * Finds or creates a thread for a parent comment that hasn't been synced yet.
     * Uses the PARENT's ID as the thread ID to ensure proper thread association
     * when the parent comment arrives later.
     */
    private PullRequestReviewThread findOrCreateThreadForParent(
            Long parentCommentId, GitHubPullRequestReviewCommentEventDTO.GitHubReviewCommentDTO dto, PullRequest pr) {
        Long serverId = pr.getRepository().getServerId();
        return threadRepository
                .findByNativeIdAndServerId(parentCommentId, serverId)
                .orElseGet(() -> {
                    PullRequestReviewThread thread = new PullRequestReviewThread();
                    thread.setNativeId(parentCommentId); // Use parent's ID, not this comment's ID
                    thread.setServerId(pr.getRepository().getServerId());
                    thread.setPullRequest(pr);
                    thread.setPath(dto.path()); // Use reply's path as best guess
                    thread.setLine(dto.line());
                    thread.setStartLine(dto.startLine());
                    thread.setSide(mapSide(Objects.requireNonNullElse(dto.side(), "RIGHT")));
                    thread.setState(PullRequestReviewThread.State.UNRESOLVED);
                    thread.setCreatedAt(dto.createdAt());
                    thread.setUpdatedAt(dto.updatedAt());
                    return threadRepository.save(thread);
                });
    }

    /**
     * Creates a synthetic thread for a root comment.
     * Uses the comment ID as the thread ID since GitHub doesn't provide explicit thread IDs in webhooks.
     */
    private PullRequestReviewThread createSyntheticThread(
            GitHubPullRequestReviewCommentEventDTO.GitHubReviewCommentDTO dto, PullRequest pr) {
        Long serverId = pr.getRepository().getServerId();
        return threadRepository.findByNativeIdAndServerId(dto.id(), serverId).orElseGet(() -> {
            PullRequestReviewThread thread = new PullRequestReviewThread();
            thread.setNativeId(dto.id());
            thread.setServerId(pr.getRepository().getServerId());
            thread.setPullRequest(pr);
            thread.setPath(dto.path());
            thread.setLine(dto.line());
            thread.setStartLine(dto.startLine());
            thread.setSide(mapSide(Objects.requireNonNullElse(dto.side(), "RIGHT")));
            thread.setState(PullRequestReviewThread.State.UNRESOLVED);
            thread.setCreatedAt(dto.createdAt());
            thread.setUpdatedAt(dto.updatedAt());
            return threadRepository.save(thread);
        });
    }

    /**
     * Maps string side value to enum.
     */
    private PullRequestReviewComment.Side mapSide(String value) {
        if (value == null) {
            log.debug("Comment side is null, using RIGHT as default");
            return PullRequestReviewComment.Side.RIGHT;
        }
        return switch (value.toUpperCase(Locale.ROOT)) {
            case "LEFT" -> PullRequestReviewComment.Side.LEFT;
            case "RIGHT" -> PullRequestReviewComment.Side.RIGHT;
            default -> {
                log.debug("Unknown comment side '{}', using UNKNOWN", value);
                yield PullRequestReviewComment.Side.UNKNOWN;
            }
        };
    }
}
