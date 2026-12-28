package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueueState;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewQueueDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant asOf,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long running,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long waiting,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "When the longest wait started. A delayed job in the queue profile waits from its request. Only jobs of reviews with"
                                + " timestamps visible to the reader contribute.")
        @Nullable
        Instant oldestWaitingSince,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long heldForBudget,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "The jobs that have waited longest, among the reviews with timestamps visible to the reader.")
        List<ReviewQueueItemDTO> head,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long finishedLastHour,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long finishedLastDay,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) double finishedPerHourLastDay,
        @Nullable Profile profile) {
    @Schema(
            name = "ReviewQueueProfileDTO",
            description =
                    "Live reviews requested and closed in the last hour, queue groups and the next eligible jobs. Excludes reviews with hidden timestamps.")
    public record Profile(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long arrived,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long finished,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            List<Group> groups,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            List<ReviewQueueItemDTO> next,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            ReviewFlowDTO flow) {}

    @Schema(
            name = "ReviewQueueGroupDTO",
            description =
                    "Reviews of one operation and state. Wait intervals are under one minute, one to under five minutes and at least five minutes.")
    public record Group(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            ReviewQueueState state,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            ReviewQueueItemDTO.Operation operation,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long amount,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long underMinute,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long oneToFive,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long fiveOrMore) {}

    public ReviewQueueDTO {
        head = List.copyOf(head);
    }
}
