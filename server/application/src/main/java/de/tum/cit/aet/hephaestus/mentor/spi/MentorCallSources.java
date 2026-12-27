package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Whose mentor attempt a model call bills, for the proxy's checks before it reads credentials. Database only. It
 * answers only while the attempt is leased at {@code leaseEpoch}, so a holder that lost its lease learns nothing.
 */
public interface MentorCallSources {
    Optional<Source> source(UUID attemptId, long leaseEpoch);

    /**
     * Holds what a call's ledger row needs before it is written, in the caller's transaction: the person-data copy
     * fence shared, the attempt's workspace shared, then for a person's attempt the owner's account write fence. So an
     * erasure either sees the row or refuses it, and a purge of the workspace waits for the caller. False when the lease
     * no longer holds the attempt, the workspace is not active, or the owner's writes are refused: the caller writes no
     * row.
     */
    boolean holdForCall(UUID attemptId, long leaseEpoch);

    /** The owner of the attempt, and the review it answers when it is a review's. */
    sealed interface Source {
        record Personal(
                long accountId,
                @Nullable Long workspaceId,
                @Nullable UUID reviewId) implements Source {}

        record Team(long workspaceId, UUID teamId, UUID reviewId) implements Source {}

        /** A work place's attempt: it names no person, only the workspace and the review it answers. */
        record WorkPlace(long workspaceId, UUID reviewId) implements Source {}
    }
}
