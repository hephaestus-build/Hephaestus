package de.tum.cit.aet.hephaestus.practices.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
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
                description = "When the job that has waited longest became available. A waiting job of a team"
                        + " review that the reader may not read counts in waiting, but not here.")
        @Nullable
        Instant oldestWaitingSince,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long heldForBudget,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The jobs that have waited longest, among the reviews that the reader may read. A job of"
                        + " a team review that the reader may not read counts in running, waiting and heldForBudget,"
                        + " but is not here.")
        List<ReviewQueueItemDTO> head,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Reviews finished in the last hour. Null for 1 to 4: two reads around one review would"
                        + " tell when it finished.")
        @Nullable
        Integer finishedLastHour,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Reviews finished in the last 24 hours. Null for 1 to 4, as finishedLastHour.")
        @Nullable
        Integer finishedLastDay,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The average of reviews finished per hour over the last 24 hours. Null while"
                        + " finishedLastDay is null.")
        @Nullable
        Double finishedPerHourLastDay) {
    public ReviewQueueDTO {
        head = List.copyOf(head);
    }
}
