package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.UUID;

/**
 * Records how the feedback of a board review ended (ADR 0165), once, in the caller's transaction. The record never
 * changes: the same call again changes nothing, and another outcome is refused.
 *
 * <p>The database admits only a board review that the {@code BOARD} producer took, and a withheld record of one that
 * the {@code OBSERVATIONS} producer took. A refusal throws, and the caller's transaction cannot commit: call this only
 * for a review that it admits. A refusal is a defect, never an outcome.
 *
 * <p>The write locks the review row for its key. A caller that orders its locks takes it first, through
 * {@link ReviewKeyLock}.
 */
public interface BoardFeedbackPort {
    void delivered(long workspaceId, UUID reviewId);

    /** @param reason why the board got no feedback; its name is stored */
    void withheld(long workspaceId, UUID reviewId, Enum<?> reason);
}
