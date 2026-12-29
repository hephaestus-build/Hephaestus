package de.tum.cit.aet.hephaestus.reviews.review.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Only live work. Weeks count results, runs count assignments, answers count pieces of feedback. */
public record PracticeActivityDTO(
        @NonNull Instant from, @NonNull Instant to, @NonNull List<Practice> practices) {

    @Schema(name = "PracticeActivityRowDTO")
    public record Practice(
            @NonNull String practiceId,
            @NonNull List<Week> weeks,
            @NonNull List<Runs> runs,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int answered,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int disagree,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int doesNotFit) {}

    @Schema(name = "PracticeWeekDTO", description = "Monday in UTC. Only results inside the requested period count.")
    public record Week(
            @NonNull Instant start,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int met,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int notMet,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int doesNotApply,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int couldNotDetermine) {}

    @Schema(
            name = "PracticeRunsDTO",
            description = "Whole reviews grouped by the number of practices they checked."
                    + " Time includes the wait. Cost is absent if a review has no usage or a call has no final price.")
    public record Runs(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int practices,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int total,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int failed,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int withheld,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int timed,

            @Nullable Long medianSeconds,
            @Nullable String costUsd) {}
}
