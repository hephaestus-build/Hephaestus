package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.reviews.runs.ReviewFilterParams;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Positive;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;

/** The scope carried between tabs. Each list applies the parts of it that it supports. */
public record ReviewTabCountFilterParams(
        @Nullable UUID reviewId,

        @Positive @Schema(type = "string", pattern = "^[1-9][0-9]*$") @Nullable
        Long itemId,

        @Nullable String itemKind,
        @Nullable String practiceSlug,

        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) @Nullable
        Instant from,

        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) @Nullable
        Instant to) {

    ReviewFilterParams reviews() {
        return new ReviewFilterParams(null, null, reviewId, itemId, practiceSlug, from, to, null, null).validated();
    }

    ReviewFeedbackTabCount.Scope feedback() {
        return new ReviewFeedbackTabCount.Scope(reviewId, itemId, itemKind, practiceSlug, from, to);
    }
}
