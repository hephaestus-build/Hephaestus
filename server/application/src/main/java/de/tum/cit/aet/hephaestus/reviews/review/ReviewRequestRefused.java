package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;

/**
 * An item review request that the workspace or {@link ReviewRequestPolicy} refuses. The request answers with the reason, not
 * with an error, and no review rows were written.
 */
final class ReviewRequestRefused extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final ReviewRequestReason reason;

    ReviewRequestRefused(ReviewRequestReason reason) {
        super(reason.name(), null, false, false);
        this.reason = reason;
    }

    ReviewRequestReason reason() {
        return reason;
    }
}
