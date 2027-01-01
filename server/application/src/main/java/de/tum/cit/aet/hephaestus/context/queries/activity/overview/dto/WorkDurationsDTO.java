package de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto;

import de.tum.cit.aet.hephaestus.context.queries.WorkCountDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(name = "WorkDurations", description = "How long a step of the work took, for the work that a query selects")
public record WorkDurationsDTO(
        @NonNull @Schema(description = "When the stored work was read")
        Instant asOf,

        @NonNull @Schema(description = "The measured step") String measure,

        @NonNull @Schema(description = "One entry for each value of the keys in `by`; one entry for all without `by`")
        List<WorkDurationGroupDTO> groups) {

    @Schema(name = "WorkDurationGroup")
    public record WorkDurationGroupDTO(
            @NonNull Map<String, String> by,

            @Nullable @Schema(description = "Seconds; absent if no item of the group has the step")
            Long median,

            @Nullable WorkQuartilesDTO quartiles,

            @NonNull @Schema(description = "The items that have the step, with the query that lists them")
            WorkCountDTO n) {}

    @Schema(name = "WorkQuartiles", description = "The lower and upper quartile in seconds")
    public record WorkQuartilesDTO(
            @NonNull Long lower, @NonNull Long upper) {}
}
