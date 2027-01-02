package de.tum.cit.aet.hephaestus.reviews.runs.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.reviews.findings.dto.CheckListDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.springframework.modulith.NamedInterface;

@JsonInclude(JsonInclude.Include.ALWAYS)
@NamedInterface(name = "run-records", propagate = false)
public record OwnItemReviewDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItemRefDTO item,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewRefDTO review,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OwnItemEventDTO> events,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<CheckListDTO> checks) {
    public OwnItemReviewDTO {
        events = List.copyOf(events);
        checks = List.copyOf(checks);
    }
}
