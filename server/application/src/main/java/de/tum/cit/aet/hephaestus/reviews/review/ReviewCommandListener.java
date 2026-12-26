package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRequestOutcomeDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewEnded.NotStarted;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequestStatus;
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
import org.springframework.transaction.support.TransactionTemplate;

/** Turns {@code /hephaestus review} on a pull or merge request into the review request the work page makes. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewCommandListener {
    private static final Logger log = LoggerFactory.getLogger(ReviewCommandListener.class);

    private final ReviewRequestService requests;
    private final ReviewEnded ended;
    private final ReviewRepository reviews;
    private final TransactionTemplate transactions;

    // Not joined: a review request runs only outside a transaction.
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(BotCommandReceivedEvent command) {
        var key = UUID.nameUUIDFromBytes((command.kind() + ":" + command.providerId() + ":" + command.commentId())
                .getBytes(StandardCharsets.UTF_8));
        var answer = new ReviewRequest.CommentAnswer(command.kind(), command.commentId(), command.replyAddress());
        var refusal = request(command, key, answer);
        // A comment can be delivered twice at once. The review that the other delivery started refuses this one, for
        // whatever reason is checked first, and that review answers.
        if (refusal == null
                || reviews.findByWorkspaceIdAndRequestKey(command.workspaceId(), key)
                        .isPresent()) return;
        // Its own transaction: a refusal by exception has already rolled back the one of the request.
        transactions.executeWithoutResult(
                status -> ended.notStarted(command.workspaceId(), command.itemId(), answer, refusal));
    }

    /** @return why no review started, or null when one did */
    private @Nullable NotStarted request(
            BotCommandReceivedEvent command, UUID key, ReviewRequest.CommentAnswer answer) {
        try {
            var outcome = ask(command, key, answer);
            log.info(
                    "Review command: status={}, reason={}, reviewId={}, workspaceId={}, itemId={}",
                    outcome.status(),
                    outcome.reason(),
                    outcome.reviewId(),
                    command.workspaceId(),
                    command.itemId());
            return outcome.status() == ReviewRequestStatus.REFUSED ? notStarted(outcome.reason()) : null;
        } catch (AccessForbiddenException forbidden) {
            refused(command, forbidden);
            return NotStarted.NOT_ALLOWED;
        } catch (EntityNotFoundException | ItemCaptureException unreadable) {
            refused(command, unreadable);
            return NotStarted.WORK_UNREADABLE;
        } catch (InvalidInputException invalid) {
            refused(command, invalid);
            return NotStarted.OTHER;
        } catch (ReviewRequestRejected rejected) {
            refused(command, rejected);
            return notStarted(rejected);
        }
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

    private static NotStarted notStarted(@Nullable ReviewRequestReason reason) {
        if (reason == null) return NotStarted.OTHER;
        return switch (reason) {
            case REQUEST_COOLDOWN_ACTIVE -> NotStarted.REQUESTED_RECENTLY;
            case REQUESTER_QUOTA_EXHAUSTED -> NotStarted.REQUESTER_LIMIT;
            case CONCURRENT_DUPLICATE -> NotStarted.ALREADY_RUNNING;
            // A person's AI choice is private, the choice of the person who asked too.
            case MODEL_UNAVAILABLE, MEMBER_AI_DECLINED -> NotStarted.AI_UNAVAILABLE;
            case WORKSPACE_INACTIVE -> NotStarted.WORKSPACE_INACTIVE;
            case BOT_AUTHOR, BOT_REVIEWER -> NotStarted.BOT_WORK;
            case OUT_OF_REVIEW_SCOPE -> NotStarted.OUT_OF_SCOPE;
            case PRACTICES_DISABLED -> NotStarted.REVIEWS_OFF;
            case GATE_WITHHELD -> NotStarted.REQUESTS_OFF;
            case COMMIT_AUTHOR_UNKNOWN -> NotStarted.COMMIT_AUTHOR_UNKNOWN;
            case COMMITS_UNREADABLE -> NotStarted.COMMITS_UNREADABLE;
            default -> NotStarted.OTHER;
        };
    }

    private static NotStarted notStarted(ReviewRequestRejected rejected) {
        return switch (rejected.reason()) {
            case WORKSPACE_INACTIVE -> NotStarted.WORKSPACE_INACTIVE;
            case BUDGET_UNAVAILABLE -> NotStarted.BUDGET_USED;
            case MODEL_UNAVAILABLE, MEMBER_AI_DECLINED -> NotStarted.AI_UNAVAILABLE;
            case ITEM_INELIGIBLE ->
                rejected.eventReason() == null ? NotStarted.NO_PRACTICE : notStarted(rejected.eventReason());
            case REQUEST_CONFLICT -> NotStarted.ALREADY_RUNNING;
            case PRACTICES_CHANGED -> NotStarted.PRACTICES_CHANGED;
            case ERASURE_RUNNING -> NotStarted.WORKSPACE_BUSY;
            case VERSION_CHANGED -> NotStarted.WORK_CHANGED;
            default -> NotStarted.OTHER;
        };
    }
}
