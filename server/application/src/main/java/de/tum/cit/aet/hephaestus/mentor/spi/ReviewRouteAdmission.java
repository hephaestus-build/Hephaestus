package de.tum.cit.aet.hephaestus.mentor.spi;

/**
 * Admits the model route for a sealed review's mentor work, from the workspace's review assignment. Database only, in
 * the caller's transaction. While no module implements it, every review attempt ends {@code NOT_ADMITTED}.
 */
public interface ReviewRouteAdmission {
    RouteAdmission admitReview(ReviewScope scope, SealedReviewRef review);

    /**
     * Whether the review still routes, now, to the model that the attempt froze: the scope's AI choice and the board AI
     * rule still permit it, and the model and its connection are still the workspace's and enabled. Database only, in
     * the caller's transaction.
     */
    boolean routes(ReviewScope scope, SealedReviewRef review, FrozenRoute frozen);
}
