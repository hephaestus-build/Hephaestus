package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface("items")
@Schema(name = "WorkCount", description = "A number of work items with the query that lists exactly those items")
public record WorkCountDTO(
        @NonNull Integer count,

        @NonNull
        @Schema(
                description =
                        "Pass unchanged to the list that belongs to these numbers: the list of work items, or the tool's own list for the numbers of one tool. Its keys are sorted, so one question has one text")
        String query,

        @Nullable
        @Schema(
                description =
                        "The same question for the period of equal length before. Absent without a period, and for activity if the history of that period is not known, which is not zero")
        WorkCountBeforeDTO before) {

    @Schema(name = "WorkCountBefore")
    public record WorkCountBeforeDTO(
            @NonNull Integer count, @NonNull String query) {}
}
