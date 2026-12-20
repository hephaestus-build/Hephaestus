package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.platform.counts.SmallCounts;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewTimingDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant from,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant to,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewTimingStageDTO asked,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewTimingStageDTO queue,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewTimingStageDTO preparation,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewTimingStageDTO model,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewTimingStageDTO posted,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewTimingStageDTO total,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewTimeSharesDTO totalShares,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Null when totalShares is shown") @Nullable
        ReviewTimeSharesUnavailable totalSharesUnavailable,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewTimingStageDTO finished,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        ReviewTimeSharesDTO finishedShares,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Null when finishedShares is shown")
        @Nullable
        ReviewTimeSharesUnavailable finishedSharesUnavailable,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewTimingStageDTO read,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long waitingLong,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "Null when the total or a part counts 1 to " + (SmallCounts.MINIMUM - 1)
                        + " reviews, or when a merge count contains a timing cohort with a withheld remainder")
        @Nullable
        Long finishedAfterMerge,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "Null when the total or a part counts 1 to " + (SmallCounts.MINIMUM - 1)
                        + " reviews, or when a merge count contains a timing cohort with a withheld remainder")
        @Nullable
        Long finishedAfterMergeStartedByMerge,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "Null when the feedback comes from 1 to " + (SmallCounts.MINIMUM - 1) + " reviews")
        @Nullable
        Long feedbackWithheldAsMerged) {}
