package de.tum.cit.aet.hephaestus.work.scm.events;

import java.time.Instant;
import java.util.Set;
import org.jspecify.annotations.Nullable;

public final class ScmDomainEvent {

    private ScmDomainEvent() {}

    public sealed interface Event
            permits IssueEvent,
                    PullRequestEvent,
                    PullRequestDeleted,
                    CommentEvent,
                    CommentAuthorCorrected,
                    ReviewEvent,
                    ReviewDeleted,
                    ReviewCommentCreated,
                    ReviewCommentDeleted,
                    ReviewCommentAuthorCorrected,
                    ReviewThreadEvent,
                    CommitCreated {}

    public interface ContextualEvent {
        EventContext context();
    }

    public sealed interface IssueEvent extends Event, ContextualEvent
            permits IssueCreated, IssueUpdated, IssueClosed, IssueReopened, IssueDeleted {
        ScmEventPayload.@Nullable IssueData issue();
    }

    public record IssueCreated(ScmEventPayload.IssueData issue, EventContext context) implements IssueEvent {}

    /**
     * @param actedAt when the change happened, as far as the provider dates it, or null if it gives no time
     */
    public record IssueUpdated(
            ScmEventPayload.IssueData issue,
            Set<String> changedFields,
            @Nullable Instant actedAt,
            EventContext context) implements IssueEvent {

        /** An edit has no date of its own, so it takes the last update of the issue. */
        public IssueUpdated(ScmEventPayload.IssueData issue, Set<String> changedFields, EventContext context) {
            this(issue, changedFields, issue.updatedAt(), context);
        }
    }

    public record IssueClosed(
            ScmEventPayload.IssueData issue, @Nullable String stateReason, EventContext context)
            implements IssueEvent {}

    public record IssueReopened(ScmEventPayload.IssueData issue, EventContext context) implements IssueEvent {}

    public record IssueDeleted(Long issueId, EventContext context) implements IssueEvent {
        @Override
        public ScmEventPayload.@Nullable IssueData issue() {
            return null;
        }
    }

    public sealed interface PullRequestEvent extends Event, ContextualEvent
            permits PullRequestCreated,
                    PullRequestUpdated,
                    PullRequestClosed,
                    PullRequestMerged,
                    PullRequestReopened,
                    PullRequestLabeled,
                    PullRequestUnlabeled,
                    PullRequestReady,
                    PullRequestDrafted,
                    PullRequestSynchronized,
                    PullRequestChecksCompleted {
        ScmEventPayload.PullRequestData pullRequest();
    }

    /** The row still exists, and goes in the same transaction. */
    public record PullRequestDeleted(long pullRequestId, EventContext context) implements Event, ContextualEvent {}

    public record PullRequestCreated(ScmEventPayload.PullRequestData pullRequest, EventContext context)
            implements PullRequestEvent {}

    public record PullRequestUpdated(
            ScmEventPayload.PullRequestData pullRequest, Set<String> changedFields, EventContext context)
            implements PullRequestEvent {}

    public record PullRequestClosed(
            ScmEventPayload.PullRequestData pullRequest, boolean wasMerged, EventContext context)
            implements PullRequestEvent {}

    public record PullRequestMerged(ScmEventPayload.PullRequestData pullRequest, EventContext context)
            implements PullRequestEvent {}

    public record PullRequestReopened(ScmEventPayload.PullRequestData pullRequest, EventContext context)
            implements PullRequestEvent {}

    public record PullRequestLabeled(
            ScmEventPayload.PullRequestData pullRequest, ScmEventPayload.LabelData label, EventContext context)
            implements PullRequestEvent {}

    public record PullRequestUnlabeled(
            ScmEventPayload.PullRequestData pullRequest, ScmEventPayload.LabelData label, EventContext context)
            implements PullRequestEvent {}

    public record PullRequestReady(ScmEventPayload.PullRequestData pullRequest, EventContext context)
            implements PullRequestEvent {}

    public record PullRequestDrafted(ScmEventPayload.PullRequestData pullRequest, EventContext context)
            implements PullRequestEvent {}

    public record PullRequestSynchronized(ScmEventPayload.PullRequestData pullRequest, EventContext context)
            implements PullRequestEvent {}

    /**
     * Every check run of the pull request's head has ended, as a read of the provider listed them.
     *
     * @param finishedAt when the last run ended, or null if the provider dates none
     */
    public record PullRequestChecksCompleted(
            ScmEventPayload.PullRequestData pullRequest,
            @Nullable Instant finishedAt,
            EventContext context) implements PullRequestEvent {}

    public sealed interface CommentEvent extends Event, ContextualEvent
            permits CommentCreated, CommentUpdated, CommentDeleted {
        Long issueId();
    }

    public record CommentCreated(ScmEventPayload.CommentData comment, Long issueId, EventContext context)
            implements CommentEvent {}

    public record CommentUpdated(
            ScmEventPayload.CommentData comment, Long issueId, Set<String> changedFields, EventContext context)
            implements CommentEvent {}

    /** providerCommentId is GitHub's node_id or GitLab's decimal note ID, or null if the event did not record it. */
    public record CommentDeleted(
            Long commentId,
            @Nullable Long issueId,
            @Nullable String providerCommentId,
            EventContext context) implements CommentEvent {}

    /**
     * A stored comment's author changed to the person who wrote it, or to nobody when that person's data was erased.
     * Whom the mirror named before keeps no credit for it.
     */
    public record CommentAuthorCorrected(
            Long commentId, @Nullable Long authorId, EventContext context) implements Event, ContextualEvent {}

    public sealed interface ReviewEvent extends Event, ContextualEvent
            permits ReviewSubmitted, ReviewEdited, ReviewDismissed {
        ScmEventPayload.ReviewData review();
    }

    /**
     * @param repeated whether an earlier report of this submission stored the review. This one can come long after the
     *     submission, so an item event that it records has no version.
     */
    public record ReviewSubmitted(ScmEventPayload.ReviewData review, EventContext context, boolean repeated)
            implements ReviewEvent {
        public ReviewSubmitted(ScmEventPayload.ReviewData review, EventContext context) {
            this(review, context, false);
        }
    }

    public record ReviewEdited(ScmEventPayload.ReviewData review, Set<String> changedFields, EventContext context)
            implements ReviewEvent {}

    public record ReviewDismissed(ScmEventPayload.ReviewData review, EventContext context) implements ReviewEvent {}

    /** A review that the mirror removed, such as an editor's synthetic review that no note names any more. */
    public record ReviewDeleted(Long reviewId, Long pullRequestId, EventContext context)
            implements Event, ContextualEvent {}

    public record ReviewCommentCreated(
            ScmEventPayload.ReviewCommentData comment, Long pullRequestId, EventContext context)
            implements Event, ContextualEvent {}

    /**
     * @param pullRequestId our row of the pull request
     * @param providerCommentId GitHub's node_id or GitLab's decimal note ID, or null if the event did not record it
     */
    public record ReviewCommentDeleted(
            Long commentId, Long pullRequestId, @Nullable String providerCommentId, EventContext context)
            implements Event, ContextualEvent {}

    /** {@link CommentAuthorCorrected} for a review comment. */
    public record ReviewCommentAuthorCorrected(
            Long commentId, @Nullable Long authorId, EventContext context) implements Event, ContextualEvent {}

    public sealed interface ReviewThreadEvent extends Event, ContextualEvent
            permits ReviewThreadResolved, ReviewThreadUnresolved {
        ScmEventPayload.ReviewThreadData thread();
    }

    public record ReviewThreadResolved(ScmEventPayload.ReviewThreadData thread, EventContext context)
            implements ReviewThreadEvent {}

    public record ReviewThreadUnresolved(ScmEventPayload.ReviewThreadData thread, EventContext context)
            implements ReviewThreadEvent {}

    public record CommitCreated(ScmEventPayload.CommitData commit, EventContext context)
            implements Event, ContextualEvent {}
}
