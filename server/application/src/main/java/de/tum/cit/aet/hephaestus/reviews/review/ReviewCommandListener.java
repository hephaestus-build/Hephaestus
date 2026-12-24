package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.delivery.spi.ReviewCommandReplies;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRequestOutcomeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequestStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

/** Turns {@code /hephaestus review} on a pull or merge request into the review request the work page makes. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewCommandListener {
    private static final Logger log = LoggerFactory.getLogger(ReviewCommandListener.class);
    private static final String COULD_NOT_START = "it could not be started.";

    private final ReviewRequestService requests;
    private final ReviewCommandReplies replies;
    private final ReviewRepository reviews;
    private final ReviewItemRepository memberships;
    private final ReviewFeedbackCounts feedback;

    // Not joined: a review request runs only outside a transaction.
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(BotCommandReceivedEvent command) {
        var key = UUID.nameUUIDFromBytes((command.kind() + ":" + command.providerId() + ":" + command.commentId())
                .getBytes(StandardCharsets.UTF_8));
        var answer = new ReviewRequest.CommentAnswer(command.kind(), command.commentId(), command.replyAddress());
        String refusal;
        try {
            var outcome = ask(command, key, answer);
            log.info(
                    "Review command: status={}, reason={}, reviewId={}, workspaceId={}, itemId={}",
                    outcome.status(),
                    outcome.reason(),
                    outcome.reviewId(),
                    command.workspaceId(),
                    command.itemId());
            if (outcome.status() != ReviewRequestStatus.REFUSED) return;
            // A comment delivered again replays its review before the policy. Its review can still commit between the
            // replay check and the policy check of the admission before the workspace lock: then the policy finds it,
            // and that review answers.
            if (reviews.findByWorkspaceIdAndRequestKey(command.workspaceId(), key)
                    .isPresent()) return;
            refusal = refused(outcome.reason(), command.kind());
        } catch (AccessForbiddenException forbidden) {
            refused(command, forbidden);
            refusal = "only the author or an assignee of this " + work(command.kind())
                    + ", or a workspace admin, can ask for a review, and only from a " + provider(command.kind())
                    + " account that is linked to their Hephaestus account.";
        } catch (EntityNotFoundException | ItemCaptureException unreadable) {
            refused(command, unreadable);
            refusal = "it could not read this " + work(command.kind()) + ".";
        } catch (InvalidInputException invalid) {
            refused(command, invalid);
            refusal = COULD_NOT_START;
        } catch (ReviewRequestRejected rejected) {
            refused(command, rejected);
            refusal = refused(rejected, command.kind());
        }
        if (command.replyAddress() != null)
            replies.reply(
                    command.kind(),
                    Long.toString(command.commentId()),
                    command.workspaceId(),
                    command.itemId(),
                    command.replyAddress(),
                    "Hephaestus did not start a review: " + refusal);
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(CommentRequestedReviewEnded ended) {
        answer(ended.workspaceId(), ended.reviewId(), false);
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(CommentedReviewWorkSettled settled) {
        answer(settled.workspaceId(), settled.reviewId(), true);
    }

    /**
     * Answers the comment once its review has ended and nothing of the review follows on the work. The feedback itself
     * is the answer of a review that posts some. The end of the review, each withholding and the mentor's decision call
     * this after their commit, so the last of them sees the others. The reply's key keeps it to one answer.
     *
     * @param settled whether feedback for the work was withheld or the mentor decided about the work
     */
    private void answer(long workspaceId, UUID reviewId, boolean settled) {
        var review = reviews.findByIdAndWorkspaceId(reviewId, workspaceId).orElse(null);
        if (review == null
                || review.getKind() != ReviewKind.ITEM
                || !review.getStatus().isTerminal()) return;
        var command = review.command().orElse(null);
        if (command == null || command.address() == null) return;
        var counts = memberships.stateCounts(workspaceId, reviewId);
        if (counts.getJudged() > 0 && feedbackCanFollow(review, settled)) return;
        replies.reply(
                command.kind(),
                Long.toString(command.commentId()),
                workspaceId,
                review.getItemId(),
                command.address(),
                answer(review, counts, work(command.kind())));
    }

    /**
     * The reply is public on the work. So a review whose feedback was withheld gets the reply of one that found nothing
     * to say, whatever withheld it.
     */
    private static String answer(Review review, ReviewItemRepository.StateCounts counts, String work) {
        boolean complete = review.getStatus() == ReviewStatus.COMPLETE;
        if (counts.getJudged() > 0 && (complete || review.getStatus() == ReviewStatus.PARTIAL))
            return "Hephaestus reviewed this " + work + " and has no comment to post here.";
        if (complete && counts.getReused() > 0 && counts.getReused() == counts.getListed())
            return "Nothing that the practices read has changed since the last review, so Hephaestus did not"
                    + " review this " + work + " again. Its observations and feedback still stand.";
        return "Hephaestus could not review this " + work + " this time, so it has no new feedback."
                + " The review in Hephaestus says why.";
    }

    /** The mentor decides about the work only after its review has ended, so no feedback yet does not mean none. */
    private boolean feedbackCanFollow(Review review, boolean settled) {
        return switch (feedback.onWork(review.getWorkspaceId(), review.getId())) {
            case POSSIBLE -> true;
            case WITHHELD -> false;
            case NONE ->
                !settled
                        && (review.getFeedbackProducer() == FeedbackProducer.MENTOR
                                || review.getFeedbackProducer() == FeedbackProducer.WORK_PLACE);
        };
    }

    /**
     * The reply is public on the work, and a log line names the work. A person's AI choice is private, the choice of the
     * person who asked too. So here each choice becomes a missing model.
     */
    private ReviewRequestOutcomeDTO ask(BotCommandReceivedEvent command, UUID key, ReviewRequest.CommentAnswer answer) {
        try {
            var outcome = requests.requestByComment(
                    command.workspaceId(),
                    command.itemId(),
                    new PersonIdentity(command.providerId(), Long.toString(command.authorNativeId()), null),
                    key,
                    answer);
            return outcome.reason() == ReviewRequestReason.MEMBER_AI_DECLINED ? modelUnavailable() : outcome;
        } catch (ReviewRequestRejected rejected) {
            return switch (rejected.reason()) {
                case MEMBER_AI_DECLINED, MODEL_UNAVAILABLE -> modelUnavailable();
                default -> throw rejected;
            };
        }
    }

    private static ReviewRequestOutcomeDTO modelUnavailable() {
        return new ReviewRequestOutcomeDTO(ReviewRequestStatus.REFUSED, null, ReviewRequestReason.MODEL_UNAVAILABLE);
    }

    private static void refused(BotCommandReceivedEvent command, RuntimeException reason) {
        log.warn(
                "Review command refused: workspaceId={}, itemId={}, reasonType={}",
                command.workspaceId(),
                command.itemId(),
                reason.getClass().getName());
    }

    /** The provider's own word for the work a command comment is on. */
    private static String work(IntegrationKind kind) {
        return kind == IntegrationKind.GITHUB ? "pull request" : "merge request";
    }

    private static String provider(IntegrationKind kind) {
        return kind == IntegrationKind.GITHUB ? "GitHub" : "GitLab";
    }

    private static String refused(@Nullable ReviewRequestReason reason, IntegrationKind kind) {
        if (reason == null) return COULD_NOT_START;
        return switch (reason) {
            case REQUEST_COOLDOWN_ACTIVE ->
                "a review of this " + work(kind) + " was requested a short time ago. Ask again later.";
            case REQUESTER_QUOTA_EXHAUSTED ->
                "you have asked for the most reviews allowed in one hour. Ask again later.";
            case CONCURRENT_DUPLICATE -> "a review of this " + work(kind) + " is already running.";
            case MODEL_UNAVAILABLE -> "an AI review is not available for this " + work(kind) + " now.";
            case WORKSPACE_INACTIVE -> "the workspace is not active.";
            case BOT_AUTHOR, BOT_REVIEWER -> "it does not review work by bots.";
            case OUT_OF_REVIEW_SCOPE ->
                "this " + work(kind) + " or its author is outside the workspace’s review scope.";
            case PRACTICES_DISABLED -> "practice review is turned off for this workspace.";
            case GATE_WITHHELD -> "requested reviews are turned off for this workspace.";
            case COMMIT_AUTHOR_UNKNOWN ->
                "it cannot match an email address in the commits of this " + work(kind) + " to a " + provider(kind)
                        + " account. The person can add the address to their account, or the commit can use an address of"
                        + " that account. Ask again after the next sync.";
            case COMMITS_UNREADABLE -> "it could not read the commits of this " + work(kind) + ". Ask again later.";
            default -> COULD_NOT_START;
        };
    }

    private static String refused(ReviewRequestRejected rejected, IntegrationKind kind) {
        return switch (rejected.reason()) {
            case WORKSPACE_INACTIVE -> "the workspace is not active.";
            case BUDGET_UNAVAILABLE -> "the workspace's review budget is used up.";
            case ITEM_INELIGIBLE ->
                rejected.eventReason() == null
                        ? "no practice reviews this " + work(kind) + "."
                        : refused(rejected.eventReason(), kind);
            case REQUEST_CONFLICT -> "a review of this " + work(kind) + " is already running.";
            case PRACTICES_CHANGED -> "the practices changed while it was being requested. Ask again.";
            case ERASURE_RUNNING -> "the workspace is being updated. Ask again in a minute.";
            case VERSION_CHANGED -> "the " + work(kind) + " changed while it was being requested. Ask again.";
            default -> COULD_NOT_START;
        };
    }
}
