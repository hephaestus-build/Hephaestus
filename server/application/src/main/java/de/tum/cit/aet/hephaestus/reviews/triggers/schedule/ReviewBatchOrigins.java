package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBatchOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;

final class ReviewBatchOrigins {
    private ReviewBatchOrigins() {}

    static ReviewOrigin origin(ReviewBatch batch) {
        return batch.getOrigin() == ReviewBatchOrigin.SCHEDULE ? ReviewOrigin.SCHEDULE : ReviewOrigin.BACKFILL;
    }
}
