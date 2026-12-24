package de.tum.cit.aet.hephaestus.reviews.trace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewTraceResultsDTO(
        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The results that the review recorded, those that ask for a change first. At most 200.")
        List<ReviewTraceResultDTO> shown,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "How many results the review recorded. A trial records none.")
        long total) {
    public ReviewTraceResultsDTO {
        shown = List.copyOf(shown);
    }
}
