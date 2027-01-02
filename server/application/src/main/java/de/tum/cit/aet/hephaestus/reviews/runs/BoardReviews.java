package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import org.jspecify.annotations.Nullable;

/**
 * A review of a board that a member sent from an editor (ADR 0165). Its results name no person, so they count nowhere.
 * Only a member of the workspace who opens the board reads them, through the routes of the editor host.
 */
public final class BoardReviews {
    /** Native SQL on review alias {@code v}. */
    public static final String REVIEW_V = "v.audience = 'BOARD'";

    private BoardReviews() {}

    /** For a reader that holds the review: whether today's routes show its content. */
    public static boolean shown(Review review) {
        return !BoardReviews.is(review);
    }

    public static boolean is(Review review) {
        return review.getAudience() == ReviewAudience.BOARD;
    }

    /**
     * Whether a board review runs a practice with these feedback places. Everybody who opens the board reads the
     * check, so a practice that gives feedback only on request or in private is not one of them.
     */
    static boolean takes(@Nullable FeedbackPlaces places) {
        return places != null && places.allowsUnasked(FeedbackDestination.ON_WORK);
    }
}
