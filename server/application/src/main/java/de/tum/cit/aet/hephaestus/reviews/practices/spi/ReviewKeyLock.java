package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import java.util.UUID;

/**
 * Holds a review against its deletion while another module writes a row that references it, so that row's key check
 * does not wait. A workspace purge deletes the review first and then, by cascade, the rows that reference it; a writer
 * that held such a row and then waited for the review would deadlock with it. Database only, in the caller's
 * transaction, and it never waits.
 */
public interface ReviewKeyLock {
    /** Whether the review is held now; false when it is gone or a delete holds it. */
    boolean tryHoldKey(long workspaceId, UUID reviewId);
}
