package de.tum.cit.aet.hephaestus.reviews.trace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.check.dto.CheckListDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRefDTO;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record OwnItemTraceDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItemRefDTO item,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewRefDTO review,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OwnItemEventDTO> events,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<CheckListDTO> checks) {
    public OwnItemTraceDTO {
        events = List.copyOf(events);
        checks = List.copyOf(checks);
    }
}
