package de.tum.cit.aet.hephaestus.reviews.runs.trace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewTraceChecksDTO(
        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The checks that the review recorded, those that ask for a change first. At most 200.")
        List<ReviewTraceCheckDTO> shown,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "How many checks the review recorded. A trial records none.")
        long total) {
    public ReviewTraceChecksDTO {
        shown = List.copyOf(shown);
    }
}
