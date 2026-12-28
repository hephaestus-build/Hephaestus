package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.Optional;
import java.util.UUID;

/**
 * Whose mentor attempt a model call bills, for the proxy's checks before it reads credentials. Database only. It
 * answers only while the attempt is leased at {@code leaseEpoch}, so a holder that lost its lease learns nothing.
 */
public interface MentorCallSources {
    Optional<Source> source(UUID attemptId, long leaseEpoch);

    /**
     * Holds what a board call's ledger row needs before it is written, in the caller's transaction: the person-data copy
     * fence shared, then the attempt's workspace shared. So a purge of the workspace waits for the caller. False when the
     * lease no longer holds the attempt or the workspace is not active: the caller writes no row.
     */
    boolean holdForCall(UUID attemptId, long leaseEpoch);

    record Source(long workspaceId, long boardId, UUID reviewId) {}
}
