package de.tum.cit.aet.hephaestus.reviews.history;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** The count of the staff feedback tab on the review pages. Mentoring owns feedback, so it counts the rows. */
@NamedInterface(name = "review", propagate = false)
public interface ReviewFeedbackTabCount {
    /** The rows of the staff feedback tab in {@code scope} on work that the reader can open now. */
    long count(long workspaceId, long reader, Scope scope);

    /** The part of a review page's scope that the feedback tab applies. */
    @NamedInterface(name = "review", propagate = false)
    record Scope(
            @Nullable UUID reviewId,
            @Nullable Long itemId,
            @Nullable String itemKind,
            @Nullable String practiceSlug,
            @Nullable Instant from,
            @Nullable Instant to) {}
}
