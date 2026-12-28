package de.tum.cit.aet.hephaestus.work.scm.events;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

public final class ScmDomainEvent {

    private ScmDomainEvent() {}

    /** Synchronous maintenance event. A failed derived correction must roll back the provider answer. */
    public record CommitIdentityCorrected(long resolutionId) {}

    /** Synchronous maintenance event. An erasure removed the author of these commits, or found none on them. */
    public record CommitAuthorsErased(List<Long> commitIds) {}

    public sealed interface Event
            permits IssueEvent,
                    PullRequestEvent,
                    PullRequestDeleted,
                    LabelEvent,
                    MilestoneEvent,
                    CommentEvent,
                    CommentAuthorCorrected,
                    ReviewEvent,
                    ReviewDeleted,
                    ReviewCommentEvent,
                    ReviewCommentAuthorCorrected,
                    ReviewThreadEvent,
                    TeamEvent,
                    CommitEvent {}

    public interface ContextualEvent {
        EventContext context();
    }

    public sealed interface IssueEvent extends Event, ContextualEvent
            permits IssueCreated,
                    IssueUpdated,
                    IssueClosed,
                    IssueReopened,
                    IssueDeleted,
                    IssueLabeled,
                    IssueUnlabeled,
                    IssueTyped,
                    IssueUntyped {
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

    public record IssueLabeled(ScmEventPayload.IssueData issue, ScmEventPayload.LabelData label, EventContext context)
            implements IssueEvent {}

    public record IssueUnlabeled(ScmEventPayload.IssueData issue, ScmEventPayload.LabelData label, EventContext context)
            implements IssueEvent {}

    public record IssueTyped(
            ScmEventPayload.IssueData issue, ScmEventPayload.IssueTypeData issueType, EventContext context)
            implements IssueEvent {}

    public record IssueUntyped(
            ScmEventPayload.IssueData issue, ScmEventPayload.@Nullable IssueTypeData previousType, EventContext context)
            implements IssueEvent {}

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

    public sealed interface LabelEvent extends Event, ContextualEvent
            permits LabelCreated, LabelUpdated, LabelDeleted {}

    public record LabelCreated(ScmEventPayload.LabelData label, EventContext context) implements LabelEvent {}

    public record LabelUpdated(ScmEventPayload.LabelData label, EventContext context) implements LabelEvent {}

    public record LabelDeleted(Long labelId, String labelName, EventContext context) implements LabelEvent {}

    public sealed interface MilestoneEvent extends Event, ContextualEvent
            permits MilestoneCreated, MilestoneUpdated, MilestoneDeleted {}

    public record MilestoneCreated(ScmEventPayload.MilestoneData milestone, EventContext context)
            implements MilestoneEvent {}

    public record MilestoneUpdated(ScmEventPayload.MilestoneData milestone, EventContext context)
            implements MilestoneEvent {}

    public record MilestoneDeleted(Long milestoneId, String title, EventContext context) implements MilestoneEvent {}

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

    public sealed interface ReviewCommentEvent extends Event, ContextualEvent
            permits ReviewCommentCreated, ReviewCommentEdited, ReviewCommentDeleted {
        Long pullRequestId();
    }

    public record ReviewCommentCreated(
            ScmEventPayload.ReviewCommentData comment, Long pullRequestId, EventContext context)
            implements ReviewCommentEvent {}

    public record ReviewCommentEdited(
            ScmEventPayload.ReviewCommentData comment,
            Long pullRequestId,
            Set<String> changedFields,
            EventContext context)
            implements ReviewCommentEvent {}

    /** providerCommentId is GitHub's node_id or GitLab's decimal note ID, or null if the event did not record it. */
    public record ReviewCommentDeleted(
            Long commentId, Long pullRequestId, @Nullable String providerCommentId, EventContext context)
            implements ReviewCommentEvent {}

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

    public sealed interface TeamEvent extends Event, ContextualEvent permits TeamCreated, TeamUpdated, TeamDeleted {
        Long teamId();
    }

    public record TeamCreated(ScmEventPayload.TeamData team, EventContext context) implements TeamEvent {
        @Override
        public Long teamId() {
            return team.id();
        }
    }

    public record TeamUpdated(ScmEventPayload.TeamData team, Set<String> changedFields, EventContext context)
            implements TeamEvent {
        @Override
        public Long teamId() {
            return team.id();
        }
    }

    public record TeamDeleted(Long teamId, String teamName, EventContext context) implements TeamEvent {
        @Override
        public Long teamId() {
            return teamId;
        }
    }

    public sealed interface CommitEvent extends Event, ContextualEvent permits CommitCreated, CommitAuthorsReconciled {
        ScmEventPayload.@Nullable CommitData commit();
    }

    public record CommitCreated(ScmEventPayload.CommitData commit, EventContext context) implements CommitEvent {}

    /** Repository-wide author resolution permits ledger attribution to be checked again without per-commit events. */
    public record CommitAuthorsReconciled(@Nullable Long repositoryId, EventContext context) implements CommitEvent {
        @Override
        public ScmEventPayload.@Nullable CommitData commit() {
            return null;
        }
    }
}
