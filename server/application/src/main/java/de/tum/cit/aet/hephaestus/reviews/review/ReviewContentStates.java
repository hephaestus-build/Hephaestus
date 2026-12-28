package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.jspecify.annotations.Nullable;

/**
 * What the shared review pages show of a review (ADR 0167 decision 3). The content of a board review is
 * {@code HIDDEN} there from everyone, an administrator too: only who opens that board reads it, in the editor.
 */
public final class ReviewContentStates {
    /** The label of a board on every shared page. */
    public static final String CAPTURED_LABEL = "Captured board";

    private ReviewContentStates() {}

    public static ReviewContentState of(Review review) {
        return BoardAudience.shown(review) ? ReviewContentState.SHOWN : ReviewContentState.HIDDEN;
    }

    /** The board of a hidden review, as a shared page names it: its id and kind, and the UTC day of its removal. */
    public static ItemRefDTO withheld(ItemRefDTO item) {
        return new ItemRefDTO(
                item.id(),
                item.kind(),
                null,
                item.provider(),
                CAPTURED_LABEL,
                null,
                null,
                null,
                null,
                dayOrNull(item.removedAt()));
    }

    /**
     * The UTC day of a time that a {@code HIDDEN} read carries (ADR 0125 decision 14: exact timings are coarsened).
     * {@link BoardAudience#REVIEW_LISTED_AT} sorts and filters a hidden review by the same value.
     */
    public static Instant day(Instant at) {
        return at.truncatedTo(ChronoUnit.DAYS);
    }

    /** As {@link #day}, for a time that may be absent. */
    public static @Nullable Instant dayOrNull(@Nullable Instant at) {
        return at == null ? null : day(at);
    }
}
