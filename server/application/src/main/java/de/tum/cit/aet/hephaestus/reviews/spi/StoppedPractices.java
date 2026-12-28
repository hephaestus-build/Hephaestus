package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The practices of a review that an admin stopped after it was asked for, also when they were resumed since. The review
 * starts none of them, and what waits of them stays unsent. None for a trial: an admin asks for it, and it may try a
 * stopped practice. A board review also starts no practice whose feedback Hephaestus may no longer post on the work without
 * a request, because everybody who opens the board reads the observations.
 */
public interface StoppedPractices {
    Set<Long> ofReview(long workspaceId, UUID reviewId);

    /** {@link #ofReview} for each review of the workspace, read in a fixed number of queries. */
    Map<UUID, Set<Long>> ofReviews(long workspaceId, Collection<UUID> reviewIds);
}
