package de.tum.cit.aet.hephaestus.reviews.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * When the public composition of each review was accepted. The Mentor owns this fact and implements the port; Reviews
 * reads it for its timing facts.
 */
public interface PublicReviewTimes {
    /** The acceptance time of each of these reviews that has one; a review without a public acceptance is absent. */
    Map<UUID, Instant> acceptedAt(long workspaceId, Collection<UUID> reviewIds);
}
