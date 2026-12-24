package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import org.springframework.modulith.NamedInterface;

/**
 * A review of work that one member captured for a private review (ADR 0165). It is the only personal review of a
 * submitted version, so these two marks name it. Its results name no person: they count nowhere, and only the member who
 * asked reads them.
 */
@NamedInterface(name = "review", propagate = false)
public final class PrivateReviews {
    /** Native SQL on review alias {@code v}. */
    public static final String REVIEW_V = "(v.audience = 'PERSONAL' AND v.version_kind = 'SUBMITTED_VERSION')";

    private PrivateReviews() {}

    public static boolean is(Review review) {
        return review.getAudience() == ReviewAudience.PERSONAL
                && review.getVersionKind() == ReviewVersionKind.SUBMITTED_VERSION;
    }
}
