package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import java.util.UUID;

public interface ReviewWriteGuard {
    void lock(long workspaceId, UUID reviewId);

    /**
     * Whether the review reads team work that can no longer be written from: its submitted version ended, or it names no
     * version that a writer may record (ADR 0165). A version that stands is share-locked until the transaction ends, so
     * it cannot end while the caller writes. Call it before {@link #lock}. False for other work, which it does not read.
     */
    boolean holdsEndedVersion(long workspaceId, UUID reviewId);
}
