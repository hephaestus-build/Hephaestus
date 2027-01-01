package de.tum.cit.aet.hephaestus.learning.version.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.spi.ApplicabilityClauseKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record PracticeItemTypeOptionDTO(
        String kind,
        String label,
        List<ItemEventOptionDTO> events,
        List<AboutRole> aboutRoles,
        List<ReadSourceOptionDTO> readSources,
        List<StateDimensionDTO> reviewOnStateDimensions,
        List<ApplicabilityClauseKind> applicabilityClauses,
        List<ReadSourceOptionDTO> applicabilitySources,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description = "Whether feedback can appear on the reviewed work itself, for a practice about the"
                        + " author of the work. Otherwise its feedback goes only to the developer's practice page and"
                        + " conversation.")
        boolean feedbackOnWork) {
    public PracticeItemTypeOptionDTO {
        events = List.copyOf(events);
        aboutRoles = List.copyOf(aboutRoles);
        readSources = List.copyOf(readSources);
        reviewOnStateDimensions = List.copyOf(reviewOnStateDimensions);
        applicabilityClauses = List.copyOf(applicabilityClauses);
        applicabilitySources = List.copyOf(applicabilitySources);
    }
}
