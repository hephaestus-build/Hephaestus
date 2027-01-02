package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.triggers.spi.ReviewBatchOrigin;

final class ReviewBatchOrigins {
    private ReviewBatchOrigins() {}

    static ReviewOrigin origin(ReviewBatch batch) {
        return batch.getOrigin() == ReviewBatchOrigin.SCHEDULE ? ReviewOrigin.SCHEDULE : ReviewOrigin.BACKFILL;
    }
}
