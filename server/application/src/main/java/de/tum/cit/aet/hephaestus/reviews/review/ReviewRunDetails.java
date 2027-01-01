package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * What staff read of how one review ran: its jobs, its model calls and its steps.
 * A personal review has none, for an operator too: a second attempt, a second call or a step can show that the review
 * found something, and that stays with the person (ADR 0125).
 */
public final class ReviewRunDetails {
    /** Null for a personal review. Then {@code read} does not run, so neither its time nor its failure says anything. */
    public static <T> @Nullable T of(Review review, Supplier<? extends @Nullable T> read) {
        return review.getAudience() == ReviewAudience.PERSONAL ? null : read.get();
    }

    private ReviewRunDetails() {}
}
