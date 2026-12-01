package de.tum.cit.aet.hephaestus.practices.spi;

import java.util.UUID;

/**
 * Records how the team feedback of a team review ended (ADR 0165), once, in the caller's transaction. The record never
 * changes: the same call again changes nothing, and another outcome is refused.
 *
 * <p>The database admits only a review for a team that the {@code TEAM} producer took, and a withheld record of one that
 * the {@code OBSERVATIONS} producer took. A refusal throws, and the caller's transaction cannot commit: call this only
 * for a review that it admits. A refusal is a defect, never an outcome.
 *
 * <p>The write locks the review row for its key. A caller that orders its locks takes it as the review's.
 */
public interface TeamFeedbackPort {
    /**
     * Takes the review row's key lock that a write takes, until the caller's transaction ends, without waiting. False
     * when the review is not of this workspace, or while another transaction holds it against the lock, such as a
     * retention or a purge that deletes it. Requires a transaction.
     */
    boolean tryHoldReview(long workspaceId, UUID reviewId);

    void delivered(long workspaceId, UUID reviewId);

    /** @param reason why the team got no feedback; its name is stored, and no member sees it */
    void withheld(long workspaceId, UUID reviewId, Enum<?> reason);
}
