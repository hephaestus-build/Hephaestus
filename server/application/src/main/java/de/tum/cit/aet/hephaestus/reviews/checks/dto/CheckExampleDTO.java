package de.tum.cit.aet.hephaestus.reviews.checks.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.evidence.dto.EvidenceCitationDTO;
import io.swagger.v3.oas.annotations.media.Schema;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record CheckExampleDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) EvidenceCitationDTO citation,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String note) {}
