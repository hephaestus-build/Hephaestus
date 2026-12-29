package de.tum.cit.aet.hephaestus.mentor.spi;

import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import java.util.Optional;
import java.util.UUID;

/** Whether the review ended before the board call can start. */
public interface OnWorkFeedback {
    Optional<ReviewStatus> status(long workspaceId, UUID reviewId);
}
