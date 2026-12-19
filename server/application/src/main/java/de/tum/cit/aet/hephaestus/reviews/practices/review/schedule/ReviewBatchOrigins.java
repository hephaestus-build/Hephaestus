package de.tum.cit.aet.hephaestus.reviews.practices.review.schedule;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewBatchOrigin;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewOrigin;

final class ReviewBatchOrigins {
    private ReviewBatchOrigins() {}

    static ReviewOrigin origin(ReviewBatch batch) {
        return batch.getOrigin() == ReviewBatchOrigin.SCHEDULE ? ReviewOrigin.SCHEDULE : ReviewOrigin.BACKFILL;
    }
}
