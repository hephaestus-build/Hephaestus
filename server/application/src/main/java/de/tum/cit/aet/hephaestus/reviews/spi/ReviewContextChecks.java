package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import java.util.List;
import java.util.UUID;

/** Which earlier checks a review may read as context: those since the start of the workspace's review history. */
public interface ReviewContextChecks {
    /** Those of the checks that the review {@code readerId} may read as context, in their order. */
    List<ReviewCheck> readAsContext(long workspaceId, UUID readerId, List<ReviewCheck> checks);
}
