package de.tum.cit.aet.hephaestus.mentor.spi;

/**
 * Admits the model route for a sealed review's mentor work, from the workspace's review assignment. Database only, in
 * the caller's transaction. While no module implements it, every review attempt ends {@code NOT_ADMITTED}.
 */
public interface ReviewRouteAdmission {
    RouteAdmission admitReview(ReviewScope scope, SealedReviewRef review);
}
