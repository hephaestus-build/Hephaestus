package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import org.jspecify.annotations.Nullable;

/**
 * A review of a board that a member sent from an editor (ADR 0165). Its results name no person, so they count nowhere.
 * Only a member of the workspace who opens the board reads them, through the routes of the editor host.
 */
public final class BoardReviews {
    /** Native SQL on review alias {@code v}. */
    public static final String REVIEW_V = "v.audience = 'BOARD'";

    private BoardReviews() {}

    public static boolean is(Review review) {
        return review.getAudience() == ReviewAudience.BOARD;
    }

    /**
     * Whether a board review runs a practice with these feedback places. Everybody who opens the board reads the
     * observation, so a practice that gives feedback only on request or in private is not one of them.
     */
    static boolean takes(@Nullable FeedbackPlaces places) {
        return places != null && places.allowsUnasked(FeedbackDestination.ON_WORK);
    }
}
