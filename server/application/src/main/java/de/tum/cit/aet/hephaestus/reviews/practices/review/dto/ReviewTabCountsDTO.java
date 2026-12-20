package de.tum.cit.aet.hephaestus.reviews.practices.review.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The totals of the four staff Practice reviews lists in the selected scope")
public record ReviewTabCountsDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long reviews,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long results,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long problems,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long feedback) {}
