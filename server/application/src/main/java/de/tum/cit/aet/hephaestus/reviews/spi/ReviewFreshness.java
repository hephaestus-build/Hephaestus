package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.UUID;

/** Source currentness at practice start and at a review's claim or seal. */
public interface ReviewFreshness {
    Currentness capturedCurrentness(long workspaceId, UUID reviewId);

    /**
     * Brings this server's copy of what {@link #startCurrentness} reads up to date with the provider. It may call the
     * provider, so it runs with no transaction, before the check.
     */
    void syncSources(long workspaceId, ReviewAssignmentId assignment);
}
