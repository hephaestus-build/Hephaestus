package de.tum.cit.aet.hephaestus.reviews.review.spi;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import org.jspecify.annotations.Nullable;

public enum ReviewKind {
    ITEM,
    TRIAL;

    /** An operational item review reads for its destination, even when a person asked for it. */
    public long evidenceReader(ReviewAudience audience, @Nullable Long requester) {
        return requester == null || (this == ITEM && audience == ReviewAudience.OPERATIONAL) ? 0 : requester;
    }
}
