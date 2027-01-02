package de.tum.cit.aet.hephaestus.reviews.evidence.spi;

import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import java.util.UUID;

/** Whether what a review captured is still current. */
public interface ReviewFreshness {
    Currentness capturedCurrentness(long workspaceId, UUID reviewId);
}
