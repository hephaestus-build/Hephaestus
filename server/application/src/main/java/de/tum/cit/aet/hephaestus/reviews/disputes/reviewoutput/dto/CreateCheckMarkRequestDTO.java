package de.tum.cit.aet.hephaestus.reviews.disputes.reviewoutput.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import io.swagger.v3.oas.annotations.media.Schema;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record CreateCheckMarkRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) CheckMarkKind kind,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String reason) {}
