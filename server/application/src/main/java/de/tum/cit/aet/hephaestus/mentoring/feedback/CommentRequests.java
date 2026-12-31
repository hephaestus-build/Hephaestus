package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentoring.together.Answer;
import de.tum.cit.aet.hephaestus.mentoring.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.together.OnWork;
import de.tum.cit.aet.hephaestus.mentoring.together.Sessions;
import de.tum.cit.aet.hephaestus.mentoring.together.Touch;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewEnded.NotStarted;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest.CommentAnswer;
import de.tum.cit.aet.hephaestus.work.contract.ItemOrigins;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keeps what became of a comment that asked for a review, as news of its work. The work session answers the comment, or
 * decides that it says nothing.
 *
 * <p>When no review started, the answer is a fixed text and needs no model. It goes the same way: a send of the work
 * session, with its key, its check and its receipt in the plan. Everybody who can read the work can read it, so it names
 * no private cause.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CommentRequests {
    private final FeedbackReviews reviews;
    private final ItemPlans plans;
    private final ItemSends sends;
    private final OnWork work;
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

    /** The review ended. When a comment requested it and has no answer yet, the work session learns that one is due. */
    private void ended(long workspaceId, UUID reviewId) {
        var ended = reviews.endedForComment(workspaceId, reviewId).orElse(null);
        if (ended == null) return;
        owners.keepWorkspaceJob(workspaceId);
        String comment = Long.toString(ended.command().commentId());
        if (!sends.unanswered(workspaceId, ended.itemId(), comment)) return;
        plans.asked(
                workspaceId,
                ended.itemId(),
                WorkDoor.asked(ended.command().kind().name(), comment),
                comment,
                switch (ended.did()) {
                    case REVIEWED ->
                        "the review that a person asked for in a comment ended, and the comment has no answer";
                    case NOT_REVIEWED ->
                        "the review that a person asked for in a comment ended without a result, and the comment has no"
                                + " answer";
                },
                false);
    }

    /** The comment started no review. A comment that is delivered twice gets one answer, because its id is the key. */
    private void notStarted(long workspaceId, long itemId, CommentAnswer command, NotStarted reason) {
        owners.keepWorkspaceJob(workspaceId);
        String tool = command.kind().name();
        String comment = Long.toString(command.commentId());
        String kind =
                Objects.requireNonNull(origins.origin(workspaceId, itemId)).kind();
        String why = text(reason, words.name(tool, kind).one(), command.kind().displayName());
        String key = WorkDoor.asked(tool, comment);
        long seen = plans.asked(
                workspaceId,
                itemId,
                key,
                comment,
                "a person asked for a review in a comment, and none started: " + why,
                true);
        String text = "Hephaestus did not start a review: " + why;
        var answer = work.say(
                workspaceId,
                itemId,
                new ItemSends.Send(
                        key,
                        Sessions.work(itemId),
                        Intent.Kind.TELL,
                        List.of(),
                        List.of(Touch.thread(comment)),
                        seen,
                        text,
                        List.of(),
                        Map.of()),
                WorkDoor.COMMENT,
                Map.of("text", text));
        if (answer instanceof Answer.Refused<Intent> refused)
            plans.unanswered(
                    workspaceId,
                    itemId,
                    key,
                    comment,
                    Objects.requireNonNullElseGet(
                            refused.why(), () -> refused.reason().name()));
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
