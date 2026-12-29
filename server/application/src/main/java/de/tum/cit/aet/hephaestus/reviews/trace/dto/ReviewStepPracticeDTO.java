package de.tum.cit.aet.hephaestus.reviews.trace.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** The practice that a step checks, with the name that its definition had in the review. */
public record ReviewStepPracticeDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String slug,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name) {}
