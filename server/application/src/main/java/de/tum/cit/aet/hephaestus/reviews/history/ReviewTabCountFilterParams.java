package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.reviews.checks.CheckQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.checks.reviewoutput.ReviewCheckFilterParams;
import de.tum.cit.aet.hephaestus.reviews.findings.reviewoutput.ReviewProblemFilterParams;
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
        @Nullable UUID checkId,

        @Positive @Schema(type = "string", pattern = "^[1-9][0-9]*$") @Nullable
        Long itemId,

        @Nullable String itemKind,
        @Nullable String practiceSlug,
        @Nullable String groupSlug,

        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) @Nullable
        Instant from,

        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) @Nullable
        Instant to) {

    ReviewFilterParams reviews() {
        return new ReviewFilterParams(null, null, reviewId, itemId, practiceSlug, groupSlug, from, to, null, null)
                .validated();
    }

    CheckQueryFilter checks() {
        return new ReviewCheckFilterParams(
                        reviewId, itemId, itemKind, practiceSlug, groupSlug, null, null, null, null, null, from, to)
                .toFilter();
    }

    ReviewProblemFilterParams problems() {
        // The staff tab shows all problems, including closed ones.
        return new ReviewProblemFilterParams(
                reviewId,
                itemId,
                itemKind,
                practiceSlug,
                groupSlug,
                null,
                null,
                null,
                null,
                null,
                from,
                to,
                checkId,
                null,
                false,
                null);
    }

    ReviewFeedbackTabCount.Scope feedback() {
        return new ReviewFeedbackTabCount.Scope(reviewId, itemId, itemKind, practiceSlug, groupSlug, from, to);
    }
}
