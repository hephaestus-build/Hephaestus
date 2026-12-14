package de.tum.cit.aet.hephaestus.practices.spi;

import java.util.Optional;
import java.util.UUID;

/**
 * Holds a review against its deletion while another module writes a row that references it, so that row's key check
 * does not wait. A workspace purge deletes the review first and then, by cascade, the rows that reference it; a writer
 * that held such a row and then waited for the review would deadlock with it. Database only, in the caller's
 * transaction, and it never waits.
 */
public interface ReviewKeyLock {
    /**
     * The review's status while it is held now; empty when it is gone or a delete holds it. A terminal status does not
     * change, and the hold keeps the review until the caller's transaction ends.
     */
    Optional<ReviewStatus> tryHoldKey(long workspaceId, UUID reviewId);
}
