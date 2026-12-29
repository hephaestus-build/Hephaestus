package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.contract.Message;
import de.tum.cit.aet.hephaestus.delivery.contract.Messages;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.review.dto.FeedbackAfterReviewDTO.Outcome;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewEnded.NotStarted;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Answers a comment that asked for a review, when no feedback on the work answers it. Everybody who can read the work
 * can read the answer, so it names no private cause and no feedback that a person gets elsewhere.
 */
@Component
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CommandAnswers {
    /**
     * The withholdings that do not last. The removal of an incorrect mark posts the feedback after all, and
     * {@link FeedbackMarkListener} keeps such a removal as work that is not visible until it can read the work again.
     */
    private static final Set<FeedbackStopReason> LIFTED_LATER =
            EnumSet.of(FeedbackStopReason.RESULT_MARKED_INCORRECT, FeedbackStopReason.ITEM_NOT_VISIBLE);

    private final FeedbackReviews reviews;
    private final ReviewFeedbackRepository records;
    private final FeedbackRepository feedback;
    private final Messages messages;
    private final OwnerScope owners;
    private final ApplicationEventPublisher events;

    /**
     * Something about the work was decided: its review ended, its record got a reason, or feedback was withheld. When a
     * comment requested the review, the answer is checked after the commit. So the last such change sees the others.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void decidedOnWork(long workspaceId, UUID reviewId) {
        if (reviews.target(workspaceId, reviewId)
                .filter(target -> !target.commentAnswer().isMissingNode())
                .isPresent()) events.publishEvent(new CommentedReviewDecided(reviewId, workspaceId));
    }

    @ApplicationModuleListener
    public void on(CommentedReviewDecided decided) {
        long workspace = decided.workspaceId();
        var ended = reviews.endedForComment(workspace, decided.reviewId()).orElse(null);
        if (ended == null) return;
        owners.ofWorkspaceJob(workspace);
        var record = records.findByWorkspaceIdAndReviewIdAndAudience(
                workspace, decided.reviewId(), ReviewFeedbackAudience.WORK);
        if (record.map(ReviewFeedback::getState)
                .filter(ReviewFeedbackState.OPEN::equals)
                .isPresent()) return;
        var onWork =
                feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(workspace, decided.reviewId()).stream()
                        .filter(row -> row.getDestination() == FeedbackDestination.ON_WORK)
                        .toList();
        if (canFollow(onWork)) return;
        boolean failed =
                ReviewFeedbackRead.reason(record.map(ReviewFeedback::getReason).orElse(null), false)
                        == Outcome.NOT_WRITTEN;
        reply(workspace, ended.itemId(), ended.command(), text(ended, failed));
    }

    /** Whether feedback is posted, can still be posted, or gave its place to newer feedback on the same work. */
    private static boolean canFollow(List<Feedback> onWork) {
        return onWork.stream()
                .anyMatch(
                        row -> row.getState() != FeedbackState.WITHHELD || LIFTED_LATER.contains(row.getStopReason()));
    }

    private static String text(FeedbackReviews.CommentedReview ended, boolean failed) {
        String work = work(ended.command().kind());
        return switch (ended.did()) {
            case REVIEWED, WRITING_UNCONFIRMED ->
                failed && ended.did() == FeedbackReviews.CommentedReview.Did.REVIEWED
                        ? "Hephaestus reviewed this " + work + " but could not write its comment."
                        : "Hephaestus reviewed this " + work + " and has no comment to post here.";
            case KEPT_EVERY_RESULT ->
                "Nothing that the practices read has changed since the last review, so Hephaestus did not review this "
                        + work + " again. Its observations still stand.";
            case NOT_REVIEWED ->
                "Hephaestus could not review this " + work + " this time, so it has no new feedback."
                        + " The review in Hephaestus says why.";
        };
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void notStarted(long workspaceId, long itemId, ReviewRequest.CommentAnswer command, NotStarted reason) {
        reply(workspaceId, itemId, command, "Hephaestus did not start a review: " + text(reason, command.kind()));
    }

    private static String text(NotStarted reason, IntegrationKind kind) {
        String work = work(kind);
        String provider = kind == IntegrationKind.GITHUB ? "GitHub" : "GitLab";
        return switch (reason) {
            case NOT_ALLOWED ->
                "only the author or an assignee of this " + work
                        + ", or a workspace admin, can ask for a review, and only from a " + provider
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
                "it cannot match an email address in the commits of this " + work + " to a " + provider
                        + " account. The person can add the address to their account, or the commit can use an address of"
                        + " that account. Ask again after the next sync.";
            case COMMITS_UNREADABLE -> "it could not read the commits of this " + work + ". Ask again later.";
            case PRACTICES_CHANGED -> "the practices changed while it was being requested. Ask again.";
            case WORK_CHANGED -> "the " + work + " changed while it was being requested. Ask again.";
            case OTHER -> "it could not be started.";
        };
    }

    /** The key keeps it to one answer for each comment. */
    private void reply(long workspaceId, long itemId, ReviewRequest.CommentAnswer command, String text) {
        String address = command.address();
        if (address == null) return;
        String tool = command.kind().name();
        String comment = Long.toString(command.commentId());
        messages.want(new Message(
                DeliveryKeys.reviewCommandKey(workspaceId, tool, comment),
                workspaceId,
                new Message.Place(tool, itemId, address, comment),
                text));
    }

    /** The provider's own word for the work that a command comment is on. */
    private static String work(IntegrationKind kind) {
        return kind == IntegrationKind.GITHUB ? "pull request" : "merge request";
    }
}
