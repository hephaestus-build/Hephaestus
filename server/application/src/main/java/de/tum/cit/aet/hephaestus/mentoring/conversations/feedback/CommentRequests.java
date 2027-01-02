package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.OnWork;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.RefusedRequests;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewEnded.NotStarted;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewRequest.CommentAnswer;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keeps what became of a comment that asked for a review, as news of its work. The shared session answers the comment, or
 * decides that it says nothing.
 *
 * <p>When no review started, this keeps only the fact and its reason, and sends nothing. The shared session decides about
 * it by a fixed rule and needs no model ({@link OnWork#answer}). Everybody who can read the work can read the answer, so
 * the reason names no private cause.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CommentRequests {
    private final FeedbackReviews reviews;
    private final ItemPlans plans;
    private final RefusedRequests refused;
    private final ItemSends sends;
    private final ItemOrigins origins;
    private final ItemOrigins.References words;
    private final OwnerScope owners;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void on(CommentRequest request) {
        switch (request) {
            case CommentRequest.Ended ended -> ended(ended.workspaceId(), ended.reviewId());
            case CommentRequest.NotReviewed none ->
                notStarted(none.workspaceId(), none.itemId(), none.command(), none.reason());
        }
    }

    /** The review ended. When a comment requested it and has no answer yet, the shared session learns that one is due. */
    private void ended(long workspaceId, UUID reviewId) {
        var ended = reviews.endedForComment(workspaceId, reviewId).orElse(null);
        if (ended == null) return;
        owners.keepWorkspaceJob(workspaceId);
        String comment = Long.toString(ended.command().commentId());
        if (!sends.unanswered(workspaceId, ended.itemId(), thread(ended.command()))) return;
        plans.asked(
                workspaceId,
                ended.itemId(),
                WorkDoor.asked(ended.command().kind().name(), comment),
                thread(ended.command()),
                switch (ended.did()) {
                    case REVIEWED ->
                        "the review that a person asked for in a comment ended, and the comment has no answer";
                    case NOT_REVIEWED ->
                        "the review that a person asked for in a comment ended without a check, and the comment has no"
                                + " answer";
                });
    }

    /** The comment started no review. A comment that is delivered twice is one fact, because its id is the key. */
    private void notStarted(long workspaceId, long itemId, CommentAnswer command, NotStarted reason) {
        owners.keepWorkspaceJob(workspaceId);
        String tool = command.kind().name();
        String comment = Long.toString(command.commentId());
        String kind =
                Objects.requireNonNull(origins.origin(workspaceId, itemId)).kind();
        refused.refused(
                workspaceId,
                itemId,
                WorkDoor.asked(tool, comment),
                thread(command),
                text(reason, words.name(tool, kind).one(), command.kind().displayName()));
    }

    /** A tool that named no thread still gives the comment a place in the plan. */
    private static String thread(CommentAnswer command) {
        return Objects.requireNonNullElseGet(command.thread(), () -> Long.toString(command.commentId()));
    }

    private static String text(NotStarted reason, String work, String tool) {
        return switch (reason) {
            case NOT_ALLOWED ->
                "only the author or an assignee of this " + work
                        + ", or a workspace admin, can ask for a review, and only from a " + tool
                        + " account that is linked to their Hephaestus account.";
            case WORK_UNREADABLE -> "it could not read this " + work + ".";
            case REQUESTED_RECENTLY -> "a review of this " + work + " was requested a short time ago. Ask again later.";
            case REQUESTER_LIMIT -> "you have asked for the most reviews allowed in one hour. Ask again later.";
            case ALREADY_RUNNING -> "a review of this " + work + " is already running.";
            case AI_UNAVAILABLE -> "an AI review is not available for this " + work + " now.";
            case BUDGET_USED -> "the workspace's review budget is used up.";
            case WORKSPACE_INACTIVE -> "the workspace is not active.";
            case WORKSPACE_BUSY -> "the workspace is being updated. Ask again in a minute.";
            case BOT_WORK -> "it does not review work by bots.";
            case OUT_OF_SCOPE -> "this " + work + " or its author is outside the workspace’s review scope.";
            case NO_PRACTICE -> "no practice reviews this " + work + ".";
            case REVIEWS_OFF -> "practice review is turned off for this workspace.";
            case REQUESTS_OFF -> "requested reviews are turned off for this workspace.";
            case COMMIT_AUTHOR_UNKNOWN ->
                "it cannot match an email address in the commits of this " + work + " to a " + tool
                        + " account. The person can add the address to their account, or the commit can use an address of"
                        + " that account. Ask again after the next sync.";
            case COMMITS_UNREADABLE -> "it could not read the commits of this " + work + ". Ask again later.";
            case PRACTICES_CHANGED -> "the practices changed while it was being requested. Ask again.";
            case WORK_CHANGED -> "the " + work + " changed while it was being requested. Ask again.";
            case OTHER -> "it could not be started.";
        };
    }
}
