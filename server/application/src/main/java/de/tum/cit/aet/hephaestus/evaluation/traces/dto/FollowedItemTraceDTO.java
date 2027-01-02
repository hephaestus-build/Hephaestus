package de.tum.cit.aet.hephaestus.evaluation.traces.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.reviews.findings.dto.CheckListDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.RunOutcomeDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.RunSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.OwnItemEventDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "The trace of a review of your work and its progress")
@JsonInclude(JsonInclude.Include.ALWAYS)
public record FollowedItemTraceDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItemRefDTO item,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewRefDTO review,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OwnItemEventDTO> events,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<CheckListDTO> checks,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewLiveDTO live,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<RunSummaryDTO> runs,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<RunOutcomeDTO> outcomes) {
    public FollowedItemTraceDTO {
        events = List.copyOf(events);
        checks = List.copyOf(checks);
        runs = List.copyOf(runs);
        outcomes = List.copyOf(outcomes);
    }
}
