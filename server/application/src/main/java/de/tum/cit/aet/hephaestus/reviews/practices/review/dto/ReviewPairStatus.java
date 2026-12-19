package de.tum.cit.aet.hephaestus.reviews.practices.review.dto;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewItemState;

/**
 * What became of one planned pair of a review, in the scan report's vocabulary. A pair still planned is {@code LISTED}
 * while the review is open and {@code NOT_REVIEWED} once it closed. {@code WITHHELD} is never {@code NOT_REVIEWED}: a
 * withheld pair was reviewed, and its feedback was held back for a recorded reason.
 */
public enum ReviewPairStatus {
    LISTED,
    JUDGED,
    REUSED,
    WITHHELD,
    NOT_REVIEWED;

    /** The status of a pair in {@code state}; a trial's {@code TRIED} pair has none. */
    public static ReviewPairStatus of(ReviewItemState state, boolean reviewClosed) {
        return switch (state) {
            case LISTED, STAGED -> reviewClosed ? NOT_REVIEWED : LISTED;
            case JUDGED -> JUDGED;
            case REUSED -> REUSED;
            case WITHHELD -> WITHHELD;
            case TRIED -> throw new IllegalArgumentException("A trial's pair has no review status");
        };
    }
}
