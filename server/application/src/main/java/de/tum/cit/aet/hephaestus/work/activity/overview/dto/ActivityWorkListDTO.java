package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "All activity in a time range, or none of it when the range holds too much to list at once")
public record ActivityWorkListDTO(
        @NonNull @Schema(description = "First instant of the range")
        Instant from,

        @NonNull @Schema(description = "End of the range, not included")
        Instant to,

        @NonNull @Schema(description = "How complete the history of the listed repositories is")
        ActivityCoverageDTO coverage,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description = "True when the range holds more than " + ActivityWorkListDTO.LIMIT
                        + " pull requests and issues; the content is then empty")
        boolean tooLong,

        @NonNull
        @Schema(description = "Each pull request or issue once, by its latest activity in the range, newest first")
        List<ActivityWorkDTO> content) {

    public static final int LIMIT = 1000;
}
