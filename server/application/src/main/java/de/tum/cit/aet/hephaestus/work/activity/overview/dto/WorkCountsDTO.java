package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(name = "WorkCounts", description = "The work that a query selects, counted as a whole and by the asked keys")
public record WorkCountsDTO(
        @NonNull @Schema(description = "When the stored work was read")
        Instant asOf,

        @Nullable @Schema(description = "First UTC day of the period; absent if the query has none")
        LocalDate from,

        @Nullable @Schema(description = "The UTC day after the last day of the period")
        LocalDate to,

        @Nullable
        @Schema(description = "Absent if you can read no project with this kind of work, which is not the same as zero")
        WorkCountDTO total,

        @NonNull @Schema(description = "One entry for each value of the keys in `by`; empty without `by`")
        List<WorkCountGroupDTO> groups) {

    @Schema(name = "WorkCountGroup")
    public record WorkCountGroupDTO(
            @NonNull
            @Schema(description = "The value of each key in `by`. A key is absent where the item has no value for it")
            Map<String, String> by,

            @NonNull WorkCountDTO count,

            @Nullable @Schema(description = "When the oldest item of the group was opened")
            Instant oldest,

            @Nullable @Schema(description = "When the latest item of the group was opened")
            Instant latest) {}
}
