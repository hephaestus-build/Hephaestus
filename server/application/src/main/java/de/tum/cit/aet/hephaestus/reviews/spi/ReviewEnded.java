package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Set;
import java.util.SortedSet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Learns that a review of one item ended, or that a comment asked for one and started none. Both are told in a
 * transaction of this module, may be told late or twice, and call no provider. A failure rolls that transaction back.
 */
public interface ReviewEnded {
    /**
     * The transaction ends the review and holds it. This is its last call: an implementation may take a person's write
     * fence after the item's lock. No scan and no trial is told, because neither gives anybody feedback.
     */
    void reviewEnded(End end);

    /** A change of engine stopped any remaining composition. The caller bound its workspace. */
    void stopOpenFeedback(long workspaceId, UUID reviewId);

    /** No review exists for this comment. The answer to a comment whose review ran follows from {@link #reviewEnded}. */
    void notStarted(long workspaceId, long itemId, ReviewRequest.CommentAnswer command, NotStarted reason);

    /**
     * How the review ended.
     *
     * @param forBoard whether the review is of a board, whose results name no person
     * @param itemKind the kind of the reviewed item, or null when the item cannot be read any more
     * @param completedAndSealed the job completed normally and sealed its results, even if some practices had none
     * @param people the accounts that its practices are about, without the practices that name nobody or several people
     *     and those that selection left out
     * @param notMet the accounts whose results in this review say that a practice was not met
     * @param notWritten the accounts whose feedback could not be written
     * @param workNotWritten whether writing feedback on the work failed
     * @param feedbackUnavailable why this review did not try to write feedback, if known
     */
    record End(
            long workspaceId,
            UUID reviewId,
            boolean forBoard,
            @Nullable ItemKind itemKind,
            ReviewStatus status,
            @Nullable ReviewStopReason stopReason,
            boolean completedAndSealed,
            SortedSet<Long> people,
            Set<Long> notMet,
            Set<Long> notWritten,
            boolean workNotWritten,
            @Nullable FeedbackUnavailable feedbackUnavailable) {}

    enum FeedbackUnavailable {
        OBSERVATIONS_ONLY,
        MODEL_UNAVAILABLE
    }

    /**
     * Why no review started, as everybody who can read the work may learn it. The choice of a person is private, so it
     * reads as {@link #AI_UNAVAILABLE}, and an unexpected cause as {@link #OTHER}.
     */
    enum NotStarted {
        NOT_ALLOWED,
        WORK_UNREADABLE,
        REQUESTED_RECENTLY,
        REQUESTER_LIMIT,
        ALREADY_RUNNING,
        AI_UNAVAILABLE,
        BUDGET_USED,
        WORKSPACE_INACTIVE,
        WORKSPACE_BUSY,
        BOT_WORK,
        OUT_OF_SCOPE,
        NO_PRACTICE,
        REVIEWS_OFF,
        REQUESTS_OFF,
        COMMIT_AUTHOR_UNKNOWN,
        COMMITS_UNREADABLE,
        PRACTICES_CHANGED,
        WORK_CHANGED,
        OTHER
    }
}
