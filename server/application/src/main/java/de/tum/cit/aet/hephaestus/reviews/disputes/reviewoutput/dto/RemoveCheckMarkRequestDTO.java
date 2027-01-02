package de.tum.cit.aet.hephaestus.reviews.disputes.reviewoutput.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record RemoveCheckMarkRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String reason) {}
