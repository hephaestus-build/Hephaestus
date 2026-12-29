package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.UUID;

/**
 * Ends the feedback record of a review for which the mentor writes nothing more, in the transaction that ends its
 * request or records its event. A reason closes an open record, or creates the record when the review has not ended yet.
 * It never replaces a text or an earlier reason, so the same call again changes nothing. A caller that ends both the
 * person's record and the work's ends the person's first.
 *
 * <p>The write checks the review's key. A pass that must not wait takes that key first, through {@link
 * de.tum.cit.aet.hephaestus.reviews.spi.ReviewKeyLock}.
 */
public interface ReviewSilences {
    /** Nothing more is written on the work. The record holds the reason as {@link SilenceReason#onWork} gives it. */
    void onWork(long workspaceId, UUID reviewId, SilenceReason reason);

    /** Nothing more is written to one person. An account whose writes the fence refuses gets no new record. */
    void toPerson(long workspaceId, UUID reviewId, long accountId, SilenceReason reason);

    /** Nothing is written on the board that the review is about. The code is for operators; no reader sees it. */
    void toBoard(long workspaceId, UUID reviewId, Enum<?> reason);
}
