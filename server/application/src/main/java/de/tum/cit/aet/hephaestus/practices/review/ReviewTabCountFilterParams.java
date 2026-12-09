package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackQueryFilter;
import de.tum.cit.aet.hephaestus.practices.result.ResultQueryFilter;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.ReviewProblemFilterParams;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.ReviewResultFilterParams;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Positive;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;

/** The scope carried between tabs. Each list applies the parts of it that it supports. */
public record ReviewTabCountFilterParams(
        @Nullable UUID reviewId,
        @Nullable UUID resultId,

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

    ResultQueryFilter results(long readerAccountId) {
        return new ReviewResultFilterParams(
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
                        null,
                        from,
                        to)
                .toFilter(readerAccountId);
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
                null,
                from,
                to,
                resultId,
                null,
                false,
                null);
    }

    FeedbackQueryFilter feedback() {
        return new FeedbackQueryFilter(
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
                null,
                null,
                from,
                to);
    }
}
