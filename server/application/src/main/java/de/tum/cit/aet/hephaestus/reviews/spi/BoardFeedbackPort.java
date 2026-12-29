package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.UUID;

/**
 * Records how the feedback of a board review ended (ADR 0165), once, in the caller's transaction. The record never
 * changes: the same call again changes nothing, and another outcome is refused.
 *
 * <p>The database admits feedback for a board pinned to the board writer. It also admits a reason for a board with
 * no feedback. A refusal throws and rolls back the caller's transaction.
 *
 * <p>The write locks the review row for its key. A caller that orders its locks takes it first, through
 * {@link ReviewKeyLock}.
 */
public interface BoardFeedbackPort {
    /** A recorded refusal is final for this review. */
    boolean wasWithheld(long workspaceId, UUID reviewId);

    void delivered(long workspaceId, UUID reviewId);

    /** @param reason why the board got no feedback; its name is stored */
    void withheld(long workspaceId, UUID reviewId, Enum<?> reason);
}
