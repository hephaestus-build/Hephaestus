package de.tum.cit.aet.hephaestus.work.activity;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.spi.ActivityScmFacts;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Writes each act that Activity shows in the transaction of its change, so both stay or neither does. An SCM event
 * whose act Activity does not show has no handler here, and nothing stores it as activity.
 */
@Slf4j
@RequiredArgsConstructor
@Component
@ConditionalOnServerRole
public class ActivityEventListener {

    private final ActivityEventService activityEventService;
    private final ActivityScmFacts scm;

    @Nullable
    private Long validScopeId(String eventName, Long entityId, @Nullable Long scopeId) {
        if (scopeId == null) {
            log.warn("Skipped event due to null scopeId: eventType={}, entityId={}", eventName, entityId);
        }
        return scopeId;
    }

    /**
     * Gets the actor id for an activity event, or null if the actor is unknown or doesn't exist.
     *
     * <p>When an author ID is null (e.g., GitHub user deleted, organization bot, etc.),
     * we return null rather than skipping the event. This preserves the activity record
     * for the audit trail and repository metrics.
     *
     * <p>Reads the mirrored user to verify it exists before returning its id.
     * This prevents FK constraint violations when webhook events reference users
     * that haven't been synced to the local database (e.g., external collaborators,
     * deleted users, or users outside the monitored scope).
     *
     * <p>The ActivityEvent schema explicitly supports null actors for system events
     * and events where the original actor is no longer known.
     *
     * @param authorId the author ID from the event payload (nullable)
     * @return the author id if it is present and the user exists, null otherwise
     */
    @Nullable
    private Long actorIdOrNull(@Nullable Long authorId) {
        if (authorId == null) {
            return null;
        }
        return scm.user(authorId).map(User::getId).orElse(null);
    }

    private void record(
            Long workspaceId,
            ActivityEventType type,
            Instant occurredAt,
            @Nullable Long actorId,
            @Nullable Long repositoryId,
            ActivityTargetType targetType,
            Long targetId) {
        activityEventService.record(workspaceId, type, occurredAt, actorId, repositoryId, targetType, targetId);
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onPullRequestCreated(ScmDomainEvent.PullRequestCreated event) {
        var pr = event.pullRequest();
        Long scopeId = validScopeId("PR created", pr.id(), event.context().scopeId());
        if (scopeId == null) {
            return;
        }
        Long authorId = pr.authorId();
        Instant createdAt = pr.createdAt();
        if (authorId == null || createdAt == null) {
            log.debug(
                    "Skipping PR created event (author may be deleted): prId={}, authorId={}, createdAt={}",
                    pr.id(),
                    pr.authorId(),
                    pr.createdAt());
            return;
        }
        record(
                scopeId,
                ActivityEventType.PULL_REQUEST_OPENED,
                createdAt,
                authorId,
                pr.repository().id(),
                ActivityTargetType.PULL_REQUEST,
                pr.id());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onPullRequestMerged(ScmDomainEvent.PullRequestMerged event) {
        var pr = event.pullRequest();
        Long scopeId = validScopeId("PR merged", pr.id(), event.context().scopeId());
        if (scopeId == null) {
            return;
        }
        // Merging is the outcome of the author's work, so the author is the actor, as for opened and closed.
        Long authorId = pr.authorId();
        if (authorId == null) {
            log.debug("Skipping PR merged event (author may be deleted): prId={}", pr.id());
            return;
        }
        Instant occurredAt = pr.mergedAt() != null ? pr.mergedAt() : pr.updatedAt();
        if (occurredAt == null) {
            occurredAt = event.context().occurredAt();
        }
        final Instant finalOccurredAt = occurredAt;
        // A close or a merge is its stored moment, so every path derives the same event key for it.
        record(
                scopeId,
                ActivityEventType.PULL_REQUEST_MERGED,
                finalOccurredAt,
                authorId,
                pr.repository().id(),
                ActivityTargetType.PULL_REQUEST,
                pr.id());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onPullRequestClosed(ScmDomainEvent.PullRequestClosed event) {
        if (event.wasMerged()) {
            return;
        }
        var pr = event.pullRequest();
        Long scopeId = validScopeId("PR closed", pr.id(), event.context().scopeId());
        if (scopeId == null) {
            return;
        }
        Long authorId = pr.authorId();
        if (authorId == null) {
            log.debug("Skipping PR closed event (author may be deleted): prId={}", pr.id());
            return;
        }
        Instant occurredAt = pr.closedAt() != null ? pr.closedAt() : pr.updatedAt();
        if (occurredAt == null) {
            occurredAt = event.context().occurredAt();
        }
        final Instant finalOccurredAt = occurredAt;
        // A close or a merge is its stored moment, so every path derives the same event key for it.
        record(
                scopeId,
                ActivityEventType.PULL_REQUEST_CLOSED,
                finalOccurredAt,
                authorId,
                pr.repository().id(),
                ActivityTargetType.PULL_REQUEST,
                pr.id());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onReviewSubmitted(ScmDomainEvent.ReviewSubmitted event) {
        var reviewData = event.review();
        ActivityEventType type = submittedType(reviewData.state());
        if (type == null) return;
        Long scopeId = validScopeId(
                "Review submitted", reviewData.id(), event.context().scopeId());
        log.debug(
                "Received ReviewSubmitted event: reviewId={}, state={}, scopeId={}, authorId={}, repositoryId={}",
                reviewData.id(),
                reviewData.state(),
                scopeId,
                reviewData.authorId(),
                reviewData.repositoryId());
        if (scopeId == null) {
            return;
        }
        Long authorId = reviewData.authorId();
        Long repositoryId = reviewData.repositoryId();
        if (authorId == null || repositoryId == null) {
            log.warn(
                    "Skipping review submitted event (author or repository may be deleted): reviewId={}, authorId={}, repositoryId={}",
                    reviewData.id(),
                    reviewData.authorId(),
                    reviewData.repositoryId());
            return;
        }
        Instant occurredAt = reviewData.submittedAt();
        if (occurredAt == null) {
            return;
        }
        record(scopeId, type, occurredAt, authorId, repositoryId, ActivityTargetType.REVIEW, reviewData.id());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onCommentCreated(ScmDomainEvent.CommentCreated event) {
        var commentData = event.comment();
        Long scopeId = validScopeId(
                "Comment created", commentData.id(), event.context().scopeId());
        if (scopeId == null) {
            return;
        }
        Long authorId = commentData.authorId();
        Long repositoryId = commentData.repositoryId();
        if (authorId == null || repositoryId == null) {
            log.debug(
                    "Skipping comment created event (author may be deleted): commentId={}, authorId={}, repositoryId={}",
                    commentData.id(),
                    commentData.authorId(),
                    commentData.repositoryId());
            return;
        }
        Instant occurredAt = commentData.createdAt() != null
                ? commentData.createdAt()
                : event.context().occurredAt();
        record(
                scopeId,
                ActivityEventType.COMMENT_CREATED,
                occurredAt,
                authorId,
                repositoryId,
                ActivityTargetType.ISSUE_COMMENT,
                commentData.id());
    }

    /**
     * Handle review comment (inline code comment) created events.
     *
     * <p>Recorded for comments linked to a review (GitHub) and for standalone diff notes (GitLab) alike.
     */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onReviewCommentCreated(ScmDomainEvent.ReviewCommentCreated event) {
        var commentData = event.comment();
        Long scopeId = validScopeId(
                "Review comment created", commentData.id(), event.context().scopeId());
        if (scopeId == null) {
            return;
        }
        Long authorId = commentData.authorId();
        Long repositoryId = commentData.repositoryId();
        if (authorId == null || repositoryId == null) {
            log.debug(
                    "Skipping review comment created event (author may be deleted): commentId={}, authorId={}, repositoryId={}",
                    commentData.id(),
                    commentData.authorId(),
                    commentData.repositoryId());
            return;
        }
        Instant occurredAt = commentData.createdAt() != null
                ? commentData.createdAt()
                : event.context().occurredAt();
        record(
                scopeId,
                ActivityEventType.REVIEW_COMMENT_CREATED,
                occurredAt,
                authorId,
                repositoryId,
                ActivityTargetType.REVIEW_COMMENT,
                commentData.id());
    }

    /**
     * A review that the mirror removed takes its facts with it in every workspace, so nobody keeps credit for a review
     * that is gone, such as an editor's synthetic review after its note took its real author (#6206).
     */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onReviewDeleted(ScmDomainEvent.ReviewDeleted event) {
        activityEventService.withdrawReview(event.reviewId());
    }

    /** A comment's facts follow its corrected author in every workspace, so whom the mirror named before keeps none. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onCommentAuthorCorrected(ScmDomainEvent.CommentAuthorCorrected event) {
        activityEventService.reattributeComment(ActivityTargetType.ISSUE_COMMENT, event.commentId(), event.authorId());
    }

    /** {@link #onCommentAuthorCorrected} for a review comment. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onReviewCommentAuthorCorrected(ScmDomainEvent.ReviewCommentAuthorCorrected event) {
        activityEventService.reattributeComment(ActivityTargetType.REVIEW_COMMENT, event.commentId(), event.authorId());
    }

    /**
     * Handle issue created events.
     *
     * <p>Records ISSUE_CREATED activity event. If the author is unknown (null),
     * the event is still recorded for audit purposes. This handles
     * cases where the GitHub user was deleted or the issue was created by a bot.
     */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onIssueCreated(ScmDomainEvent.IssueCreated event) {
        var issueData = event.issue();
        // Skip pull requests - they have their own event (PULL_REQUEST_OPENED)
        if (issueData.isPullRequest()) {
            return;
        }
        Long scopeId =
                validScopeId("Issue created", issueData.id(), event.context().scopeId());
        if (scopeId == null) {
            return;
        }
        Long actor = actorIdOrNull(issueData.authorId());
        // Log unknown authors for observability, but don't skip the event
        if (actor == null) {
            log.info(
                    "Recording issue created event with unknown author (user deleted or bot): issueId={}",
                    issueData.id());
        }
        Instant occurredAt = issueData.createdAt() != null
                ? issueData.createdAt()
                : event.context().occurredAt();
        record(
                scopeId,
                ActivityEventType.ISSUE_CREATED,
                occurredAt,
                actor,
                issueData.repository().id(),
                ActivityTargetType.ISSUE,
                issueData.id());
    }

    /**
     * Handle issue closed events.
     *
     * <p>Events are recorded even when author is unknown (null actor).
     */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onIssueClosed(ScmDomainEvent.IssueClosed event) {
        var issueData = event.issue();
        // Skip pull requests - they have their own events
        if (issueData.isPullRequest()) {
            return;
        }
        Long scopeId =
                validScopeId("Issue closed", issueData.id(), event.context().scopeId());
        if (scopeId == null) {
            return;
        }
        Instant occurredAt = issueData.closedAt() != null ? issueData.closedAt() : issueData.updatedAt();
        if (occurredAt == null) {
            occurredAt = event.context().occurredAt();
        }
        final Instant finalOccurredAt = occurredAt;
        // A close or a merge is its stored moment, so every path derives the same event key for it.
        record(
                scopeId,
                ActivityEventType.ISSUE_CLOSED,
                finalOccurredAt,
                actorIdOrNull(issueData.authorId()),
                issueData.repository().id(),
                ActivityTargetType.ISSUE,
                issueData.id());
    }

    /** The act of a submitted review; {@code null} for a review that is not submitted or whose state is unknown. */
    private static @Nullable ActivityEventType submittedType(PullRequestReview.State state) {
        return switch (state) {
            case APPROVED -> ActivityEventType.REVIEW_APPROVED;
            case CHANGES_REQUESTED -> ActivityEventType.REVIEW_CHANGES_REQUESTED;
            case COMMENTED, DISMISSED -> ActivityEventType.REVIEW_COMMENTED;
            case PENDING, UNKNOWN -> null;
        };
    }

    /**
     * Handle commit author reconciliation events emitted by the work.scm module
     * after commit author identities have been resolved (via email lookup, provider
     * user API, or server-side author harvest) for a repository.
     *
     * <p>Commit events are no longer recorded. The stored COMMIT_CREATED events that were
     * ingested before author resolution have {@code actor_id=NULL}. This handler rewrites those ledger rows so the
     * work is attributed to the resolved contributor. Scoped per-repository to keep the UPDATE bounded.
     *
     * <p>Uses {@link EventListener} (not {@code @TransactionalEventListener}) because
     * the publishers ({@code CommitAuthorEnrichmentService}, {@code GitLabCommitAuthors})
     * run bulk UPDATEs that auto-commit per statement outside a surrounding transaction.
     * {@code AFTER_COMMIT} would silently drop the event when no transaction is active.
     * The underlying {@code backfillCommitActors} UPDATE is idempotent (guarded by
     * {@code actor_id IS NULL}), so replay safety is preserved.
     */
    @Async("activityExecutor")
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @EventListener
    public void onCommitAuthorsReconciled(ScmDomainEvent.CommitAuthorsReconciled event) {
        Long repositoryId = event.repositoryId();
        if (repositoryId == null) {
            return;
        }
        String correlationId = event.context() != null ? event.context().correlationId() : null;
        try {
            int updated = activityEventService.backfillCommitActors(repositoryId);
            log.info(
                    "Backfilled {} COMMIT_CREATED activity events: repoId={}, correlationId={}",
                    updated,
                    repositoryId,
                    correlationId);
        } catch (Exception e) {
            log.error("Failed to backfill commit actors: repoId={}, correlationId={}", repositoryId, correlationId, e);
        }
    }
}
