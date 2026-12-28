package de.tum.cit.aet.hephaestus.reviews.review.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A snapshot of work the reader can time. An open review can have several jobs. */
public record ReviewFlowDTO(
        @NonNull Verdict verdict,
        @NonNull List<Hour> pace,
        @NonNull List<Stage> stages,
        @NonNull List<Hold> holds,
        @NonNull List<Active> active,
        @Nullable Instant growingSince,
        @Nullable Long drainSeconds) {
    @Schema(name = "ReviewPaceVerdict")
    public enum Verdict {
        IDLE,
        ACTIVE,
        KEEPING_UP,
        RECOVERING,
        FALLING_BEHIND,
        STALLED,
        BLOCKED
    }

    @Schema(
            name = "ReviewFlowHourDTO",
            description =
                    "One hour. Open counts reviews at the end of the hour. Finished counts complete and partial reviews.")
    public record Hour(
            @NonNull Instant start,
            @NonNull Long arrived,
            @NonNull Long finished,
            @NonNull Long failed,
            @NonNull Long other,
            @NonNull Long open,
            @NonNull Long timeouts,

            @Schema(description = "Failures in this hour caused by a time limit.") @NonNull
            Long failedTimeouts) {}

    @Schema(
            name = "ReviewFlowStageDTO",
            description =
                    "Duration in seconds at the 50th and 90th percentiles of successful first attempts over 30 days.")
    public record Stage(
            @NonNull String name,
            @NonNull Long amount,
            @Nullable Instant oldest,
            @Nullable Double median,
            @Nullable Double p90,

            @Schema(description = "Current count above the stage's usual 90th percentile. Absent without a baseline.")
            @Nullable
            Long aboveUsual,

            @Schema(
                    description =
                            "The longest duration is at least twice the 90th percentile and at least ten minutes above it.",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            boolean delayed) {}

    @Schema(
            name = "ReviewFlowHoldDTO",
            description =
                    "Changes still on hold, grouped by the hour they occurred. The six counts follow the pace timeline.")
    public record Hold(
            @NonNull String reason,
            @NonNull Long amount,
            @NonNull Instant oldest,
            @NonNull List<Long> hourly) {}

    @Schema(name = "ReviewFlowRunDTO")
    public record Active(
            @NonNull String stage,
            @NonNull Instant since,
            @NonNull ReviewQueueItemDTO item) {}
}
