package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;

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
}
