package de.tum.cit.aet.hephaestus.reviews.practices.review;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The count of the staff feedback tab on the review pages. The mentor owns feedback, so it counts the rows. */
public interface ReviewFeedbackTabCount {
    /** The rows of the staff feedback tab in {@code scope}. */
    long count(long workspaceId, Scope scope);

    /** The part of a review page's scope that the feedback tab applies. */
    record Scope(
            @Nullable UUID reviewId,
            @Nullable Long itemId,
            @Nullable String itemKind,
            @Nullable String practiceSlug,
            @Nullable String groupSlug,
            @Nullable Instant from,
            @Nullable Instant to) {}
}
