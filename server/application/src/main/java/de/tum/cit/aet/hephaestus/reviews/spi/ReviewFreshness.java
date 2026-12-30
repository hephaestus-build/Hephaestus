package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.UUID;

/** Whether what a review captured is still current. */
public interface ReviewFreshness {
    Currentness capturedCurrentness(long workspaceId, UUID reviewId);
}
